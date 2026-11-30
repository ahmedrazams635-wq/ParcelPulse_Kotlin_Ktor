# ParcelPulse

Logistics, shipment tracking and delivery-management REST API — Kotlin + Ktor + MongoDB, with
Kafka event streaming, Redis caching/rate limiting, and a role-based administration surface.

**Status: feature-complete through Phase 10 (final security review) + Docker/CI/docs delivery.**
All ten phases described in IMPLEMENTATION_PLAN.md and PROJECT_STATUS.md are implemented.
**Nothing in this repository has been compiled, tested, or run in a real environment** — every
conversation that built this project ran in a sandbox with no outbound network access to Maven
Central and no reachable Docker daemon. Treat this as a complete, carefully hand-written draft,
not verified working software, until you run the commands in [docs/testing.md](docs/testing.md)
and [docs/setup-guide.md](docs/setup-guide.md) yourself.

## Features

- **Auth & users** — registration, login, JWT access + rotating refresh tokens, password
  change/reset, profile management.
- **Shipments** — full lifecycle (`CREATED` → … → `DELIVERED`/`CANCELLED`) with optimistic
  concurrency, warehouse routing, delivery-agent assignment, status history.
- **Warehouses & delivery** — warehouse CRUD/activation, manager assignment, delivery assignment,
  delivery-attempt tracking (pickup/delivered/failed), per-agent statistics.
- **Public tracking** — tracking-number lookup with no auth, deliberately minimal (status/location
  only — see [docs/security.md](docs/security.md)).
- **Notifications** — event-driven, fed by the Kafka consumer below.
- **Kafka event streaming** — a transactional outbox (Mongo) + a publisher worker + a consumer
  with idempotent, at-least-once processing. See [docs/kafka-events.md](docs/kafka-events.md).
- **Redis caching & rate limiting** — read-through shipment cache; fixed-window rate limiting with
  a **per-bucket configurable fail-open/fail-closed policy** on Redis outage (the Phase 10
  finding — see [docs/redis-caching.md](docs/redis-caching.md) and
  [docs/security.md](docs/security.md)).
- **Administration (Phase 9)** — user/shipment/warehouse/delivery administration, a platform
  dashboard, and an append-only audit log, all under `/admin/*`, `ADMINISTRATOR`-only. See
  [docs/api-documentation.md](docs/api-documentation.md).
- **Analytics** — platform-wide and per-agent aggregation (`/analytics/*`).

## Tech stack and versions

| Component | Version | Notes |
|---|---|---|
| Kotlin | 2.0.21 | |
| Gradle | 8.14.3 (wrapper) | Kotlin DSL; wrapper is checked in and real — `./gradlew` works |
| JVM toolchain | 21 | |
| Ktor | 3.0.3 | Netty engine |
| kotlinx.serialization | 1.7.3 | JSON |
| kotlinx.coroutines | 1.9.0 | |
| MongoDB Kotlin coroutine driver | 5.2.1 | `mongodb-driver-kotlin-coroutine` + `bson-kotlinx` |
| kafka-clients | 3.8.0 | plain Java client, no Streams/Connect |
| lettuce-core | 6.4.0.RELEASE | Redis, coroutine/async-friendly |
| java-jwt (Auth0) | 4.4.0 | |
| jBCrypt | 0.4 | |
| Logback | 1.5.12 | |
| Kotest | 5.9.1 | |
| Testcontainers | 1.20.4 | |

None of these version numbers were re-verified against Maven Central in this sandbox (no network
access). Run `./gradlew dependencies` and check for newer patch releases before relying on this
in anything real.

## Architecture

See [docs/architecture.md](docs/architecture.md) for the full breakdown. Summary: plain layered
architecture, no DI framework — dependencies wired by hand in `Application.kt`.

```
api/          Ktor routes + request/response DTOs. Thin — no business logic.
service/      Business logic. Talks to repositories.
repository/   Interfaces + MongoDB implementations. One collection each.
domain/model/ Plain data classes stored in MongoDB.
security/     Password hashing, JWT issuing, refresh-token hashing.
cache/        Redis-backed shipment read-through cache.
ratelimit/    Redis-backed fixed-window rate limiter.
kafka/        Outbox publisher worker + event consumer.
database/     Mongo client/codec setup, index bootstrap, health check.
plugins/      Ktor feature installation (one file per concern).
config/       Typed view over application.conf.
common/       Shared response envelope + exception hierarchy.
```

## Running locally

See [docs/setup-guide.md](docs/setup-guide.md) for the full walkthrough (prerequisites, env vars,
running Mongo/Redis/Kafka, running without them). Short version:

```bash
cp .env.example .env   # fill in real values, especially JWT_SECRET
export $(grep -v '^#' .env | xargs)
./gradlew run
```

Kafka and Redis are optional at runtime (`KAFKA_ENABLED`/`REDIS_ENABLED=false` by default) — every
other feature works with just MongoDB.

## Docker

```bash
cp .env.example .env   # fill in JWT_SECRET at minimum
docker compose up --build
```

See [docs/deployment.md](docs/deployment.md) for details, and the note at the top of this README
— this has not actually been run in this sandbox.

## API overview

Full endpoint list in [docs/api-documentation.md](docs/api-documentation.md). All responses use
the envelope `{ "success": bool, "data": ..., "error": {...} }`. Roles: `ADMINISTRATOR`,
`WAREHOUSE_MANAGER`, `DELIVERY_AGENT`, `CUSTOMER`.

## Testing

```bash
./gradlew test
```

See [docs/testing.md](docs/testing.md) for what's written vs. what has actually been executed
(short answer: written only — see the disclosure at the top of this README).

## Security

See [docs/security.md](docs/security.md) for the full Phase 10 review, including the one
behavioral security change made in this phase (configurable fail-open/fail-closed Redis
rate-limiting per bucket) and the known limitations left open rather than silently patched.
