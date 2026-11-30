# IMPLEMENTATION_PLAN

## Conversation 1 of 4 — DONE (see PROJECT_STATUS.md for caveats)
Phase 1 (foundation), Phase 2 (MongoDB foundation), Phase 3 (auth & user
management).

## Conversation 2 — DONE (see PROJECT_STATUS.md for caveats; tests written
but not executed)
Phase 4 (shipment management), Phase 5 (warehouse management), Phase 6
(delivery operations). `Warehouse` was given its own collection (decision
resolved: real requirements — manager assignment, arrival/departure
tracking, per-warehouse stats — needed it modeled separately rather than
as a shipment field). Optimistic-concurrency (`version` field +
version-checked atomic replace) used in place of multi-document
transactions; see PROJECT_STATUS.md "Concurrency approach" for the
rationale.

## Conversation 3 — DONE (see PROJECT_STATUS.md for full detail and
caveats; tests written but not executed)
Phase 7 (real-time tracking: `LocationUpdate`, public/authenticated
tracking endpoints, agent location updates). Phase 8A (Kafka: transactional
outbox + `OutboxPublisherWorker` + idempotent `ShipmentEventConsumer`, one
topic, six event types). Phase 8B (Redis shipment cache, read-through,
fail-open). Phase 8C (Redis rate limiting on login/password-reset-request/
public-tracking/shipment-creation, fail-open, documented). Phase 8D
(in-app notifications fanned out from Kafka events, dedupe via unique
`dedupeKey`, optional no-credentials-needed email abstraction). Phase 8E
(role-scoped analytics via MongoDB aggregation pipelines over indexed
fields). JWT default-secret fix: `validateJwtSecret` now runs at startup
and refuses to boot outside development with a missing/default/too-short
secret. `org.apache.kafka:kafka-clients` and `io.lettuce:lettuce-core`
added to `build.gradle.kts`/`gradle.properties` only now, as planned below
— not introduced in Conversations 1–2. Every new cross-cutting dependency
(`EventPublisher`, `ShipmentCache?`, `RateLimiter?`, and the three new
optional services on `configureApp`/`configureRouting`) was added as a
trailing parameter with a safe default specifically so none of the five
Conversation-1/2 test files needed to change to keep compiling — see
PROJECT_STATUS.md "Backward compatibility" for exactly how.

## Conversation 4 — DONE (see PROJECT_STATUS.md for full detail, caveats,
and a disclosed mid-session recovery incident; tests written but not
executed)
Phase 9 (administration/platform dashboard): `AdminService` + `/admin/*`
routes (unscoped shipment search, platform-wide failed-delivery view,
per-agent performance, audit-log search, platform dashboard aggregation),
all `ADMINISTRATOR`-only. Append-only `AuditLog`/`audit_logs` written from
service-layer mutations only (`UserService.setActive/assignRole`,
`WarehouseService.setActive`), never from route handlers, and never
containing secrets. Last-active-administrator lockout guard
(`UserService.assertNotLastActiveAdministrator`) blocks deactivating or
demoting the only remaining active `ADMINISTRATOR`.

Phase 10 (final security review): the flagged Redis rate-limiter
fail-open behavior from Conversation 3 is now **configurable per bucket**
(`RateLimitBucketSettings.failClosed`) rather than a single hardcoded
policy — `login`/`passwordResetRequest` default to fail-**closed**
(credential-stuffing/enumeration protection matters more than availability
for these two), `publicTracking`/`shipmentCreate`/`sensitive` stay
fail-**open** (an outage shouldn't take down public tracking or ordinary
writes). This is the one deliberate behavioral security change made in
this phase — see `docs/security.md` §5 for the full rationale and
PROJECT_STATUS.md for test coverage. Everything else in the Phase 10
review (auth, authorization/IDOR, shipment concurrency, Kafka) turned up
no uncorrected defect worth a behavior change; see `docs/security.md` for
what was checked and `docs/security.md`'s "Known limitations" for what
was found but deliberately left open rather than silently patched.

Docker: multi-stage `Dockerfile` (real `gradle:8.14.3-jdk21` build stage
using the project's own already-committed Gradle wrapper, `eclipse-
temurin:21-jre-alpine` runtime stage), `.dockerignore`, `docker-
compose.yml` (app + MongoDB + Redis + Kafka, health checks, restart
policies, every secret from env vars with no hardcoded default for
`JWT_SECRET`). **Not actually built or run** — see PROJECT_STATUS.md.

CI/CD: `.github/workflows/ci.yml` (lint → compile → test → check → build,
all via the committed `./gradlew`, wrapper-checksum-validated by
`gradle/actions/wrapper-validation`). **Not actually executed on a real
runner** — see PROJECT_STATUS.md.

Nine documentation files under `docs/` plus a rewritten `README.md`.
Final ZIP at
`Software_Engineering_Portfolio/Backend_Projects/06_ParcelPulse_Kotlin_Ktor.zip`.
Master tracker (`Software_Engineering_Portfolio_Tracker.xlsx`) update —
see PROJECT_STATUS.md for whether this could be completed from this
sandbox.

## Design decisions carried forward (don't redo these without reason)
- String IDs (hex, app-generated), epoch-millis timestamps — see README.
- Access + rotating refresh tokens stayed in MongoDB even after Redis
  landed in Conversation 3 — Redis is used for caching/rate-limiting only;
  moving refresh tokens there was never actually necessary, so it wasn't
  done (no forced migration, as previously anticipated here).
- No DI framework; manual wiring in `Application.kt` — now noticeably
  larger (tracking/notification/analytics services, Kafka producer/consumer/
  outbox-worker, Redis cache/limiter, all with try/catch startup guards).
  Still manageable by hand as of Conversation 3; revisit if a Conversation 5+
  adds enough more to make the wiring genuinely hard to follow.
- Embed-vs-reference: default to embedding for 1:1/owned data (like
  `UserProfile`); use a reference (foreign-key-style string id) only for
  genuinely independent entities that are queried on their own. Phase 7/8
  followed the same rule: `LocationUpdate`, `OutboxEvent`,
  `ProcessedKafkaEvent`, and `Notification` are all their own collections,
  referenced by `shipmentId`/id, never embedded in `Shipment` — each is
  queried and paginated independently of it.
- Event publishing goes through a transactional outbox (`OutboxEvent` in
  Mongo, drained by a polling worker), never a direct Mongo→Kafka call from
  inside a service method — see PROJECT_STATUS.md "Phase 8A" for why.
- Every Kafka/Redis dependency is optional at runtime
  (`KafkaSettings.enabled`/`RedisSettings.enabled`, both `false` by
  default) — the app must boot and serve Phases 1–7 with neither running.
  Keep this property when adding anything further on top of them.

## Before Conversation 4 started
Run `./gradlew build && ./gradlew test` for real, with a local MongoDB and
ideally Redis + Kafka too (e.g. via `docker compose`), on a machine with
actual network access to Maven Central. This had been attempted and
confirmed blocked in all three prior conversations' sandboxes (see
PROJECT_STATUS.md "Environment this was built in" for Conversation 3's
specific findings: Gradle/JDK are present and runnable, but dependency
resolution and Docker are both unreachable there). Conversation 4 built
containerization/CI on top of a codebase that still has never actually
been compiled — this was a known, accepted risk going in, not an
oversight; see PROJECT_STATUS.md for how much of Conversation 4 could
actually be verified versus had to stay a documented draft.

## This project is now feature-complete through Phase 10
All ten phases in this plan are implemented. **Nothing has been compiled,
tested, built as a Docker image, or run through CI in a real environment
across any of the four conversations that built this project** — see
PROJECT_STATUS.md's final section for the complete, itemized disclosure.
The first task for any future session (or for the human reviewing this
on their own machine) is exactly what's always been recommended here:
`./gradlew build && ./gradlew test`, then `docker compose up --build`,
then push to a branch and watch GitHub Actions actually run. Nothing in
this plan or in PROJECT_STATUS.md should be read as a claim that any of
that has already happened.
