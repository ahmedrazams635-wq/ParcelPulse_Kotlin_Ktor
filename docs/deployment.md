# Deployment

**Honesty disclosure:** the Dockerfile, docker-compose.yml, and CI workflow referenced below have
never actually been built/run/executed — no Docker daemon and no CI runner were reachable in the
sandbox that authored them. They are believed correct against this project's real Gradle/Ktor
setup, not verified. Run them yourself and treat the first real result as the first real result.

## Building the image

```powershell
docker build -t parcelpulse-api .
```

The build stage (`gradle:8.14.3-jdk21`) copies in the project's own committed Gradle wrapper and
runs `./gradlew buildFatJar`. The runtime stage is `eclipse-temurin:21-jre-alpine`, running as a
non-root user, with a `HEALTHCHECK` against `/health/ready`.

## Running the full stack

```powershell
copy .env.example .env
# edit .env: set JWT_SECRET at minimum
docker compose up --build
```

Brings up Mongo, Redis, single-node Kafka (KRaft mode, no separate Zookeeper), and the API, wired
together entirely through environment variables (`docker-compose.yml`) — no connection string or
secret is hardcoded in any compose file or the Dockerfile. `depends_on: condition: service_healthy`
means the API container won't start until Mongo/Redis/Kafka all report healthy.

```powershell
curl http://localhost:8080/health/ready
```

To run only the infra services (and the API via `.\gradlew.bat run` instead, for faster local
iteration):

```powershell
docker compose up mongo redis kafka
```

## Running just the API against external infra

Set `MONGO_CONNECTION_STRING`/`REDIS_URL`/`KAFKA_BOOTSTRAP_SERVERS` (in `.env`, or directly as
container env vars) to point at infrastructure you run elsewhere (Atlas, a managed Redis/Kafka,
another host), then:

```powershell
docker run --env-file .env -p 8080:8080 parcelpulse-api
```

## CI

`.github/workflows/ci.yml` runs on push/PR to `main`: checkout → JDK 21 → Gradle setup (via
`gradle/actions/setup-gradle`, which provisions a Gradle install and validates the project's own
`./gradlew` wrapper checksum) → lint (documented no-op, see `docs/testing.md`) → compile → unit
tests → `check` → build → upload the
jar as an artifact → a separate job builds (but does not push) the Docker image. Like everything
else here, **never actually executed by a real runner** — push this and check the Actions tab for
the first real result, and if it fails, the failure is informative (this is genuinely unverified
code), not a sign something was corrupted in transit.

## Before a real production deployment — manual follow-ups

1. **Run a dependency-vulnerability scan.** No network access in any authoring sandbox meant this
   was never done — run `./gradlew dependencies` plus a CVE check (OWASP Dependency-Check, or
   GitHub's own Dependabot once this is pushed) before trusting the pinned versions in
   `gradle.properties`.
2. **Add the `audit_logs` indexes** listed in `docs/database-design.md` before this collection
   sees real volume — it currently has none beyond the implicit `_id` index.
3. **Generate a real `JWT_SECRET`** (`openssl rand -base64 48`) and every other production
   secret — `.env.example`'s values are local-dev placeholders only, and `validateJwtSecret`
   will refuse to boot with a known-insecure one outside `KTOR_DEVELOPMENT=true` (see
   `docs/security.md` §1).
4. **Decide on TLS termination** — this project has no TLS of its own (plain HTTP via Netty);
   production deployment needs a reverse proxy/load balancer terminating TLS in front of it, not
   covered by anything in this repository.
5. **Revisit the Known Limitations list in `docs/security.md`** (no multi-document transaction
   around the shipment-write + outbox-insert pair; no Kafka payload schema validation beyond
   basic deserialization; no startup-time validation for Mongo/Redis/Kafka settings analogous to
   `validateJwtSecret`) and decide which, if any, are blocking for your actual deployment target.
