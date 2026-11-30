# Testing

**Nothing in this test suite has been executed in any conversation that built this project** —
every sandbox used had no outbound network access to Maven Central (so Gradle can't even resolve
dependencies, let alone compile) and no reachable Docker daemon (so every Testcontainers-gated
case self-skips even if compilation somehow succeeded). Every file below is written to this
project's Kotest conventions and believed correct by careful reading, not by a green run. Treat
this document as "what exists and what it's supposed to prove," not "what passed."

## Running tests for real

```powershell
.\gradlew.bat test     # all non-Docker-gated specs
.\gradlew.bat check    # test + any other configured verification tasks
```

Docker-gated specs (see below) only actually run on a machine with Docker reachable — elsewhere
they report as skipped, not failed, via `DockerClientFactory.instance().isDockerAvailable`.

## What's written, by area

| File | Covers | Needs Docker? |
|---|---|---|
| `security/PasswordHasherTest.kt` | bcrypt hash/verify round-trip | no |
| `security/JwtServiceTest.kt` | token issue/parse, claims, expiry | no |
| `security/JwtSecretValidationTest.kt` | dev vs. non-dev secret validation (7 cases) | no |
| `auth/AuthServiceTest.kt` | register/login/refresh-rotation/replay-rejection/logout/password change+reset, in-memory fakes | no |
| `auth/AuthRoutesTest.kt` | same flows through the real Ktor pipeline (`testApplication`) | no |
| `user/UserServiceTest.kt` | profile updates, search/pagination, activation/deactivation, role assignment, self-service guards, **new this phase:** last-active-administrator guard (4 cases) + audit-log recording (2 cases) | no |
| `warehouse/WarehouseServiceTest.kt` | warehouse CRUD, manager assignment, arrival/departure, inventory/stats | no |
| `shipment/ShipmentServiceTest.kt` | lifecycle transitions, optimistic-concurrency conflict handling | no |
| `shipment/ShipmentRoutesTest.kt` | same, through the real HTTP pipeline | no |
| `delivery/DeliveryServiceTest.kt` | assignment, pickup, delivery attempts, agent statistics | no |
| `tracking/TrackingServiceTest.kt` | public lookup, assigned-agent-only writes, lat/long validation, history + role-based denial | no |
| `notification/NotificationServiceTest.kt` | event→notification fan-out, redelivery dedupe, unread count, mark-read | no |
| `kafka/EventPublisherTest.kt` | outbox write-on-transition, zero-write-on-rejected-transition, consumer-dedupe-id plumbing | no |
| `analytics/AnalyticsServiceTest.kt` | authorization-before-aggregation (unreachable-Mongo trick) | mixed — one aggregation case is Docker-gated (`mongo:7`) |
| `ratelimit/RateLimiterTest.kt` | per-identifier limits, independent bucket budgets; **new this phase:** `failClosed` denies after a live Redis connection is killed mid-test | yes (whole file, Testcontainers Redis) |
| `ratelimit/TooManyRequestsExceptionTest.kt` | 429 status/error-code contract | no |
| `cache/ShipmentCacheTest.kt` | put/get/invalidate round-trip, TTL expiry, miss-not-throw on killed connection | yes (Testcontainers Redis) |
| `repository/MongoUserRepositoryIntegrationTest.kt` | unique-email index, case-insensitive search against real BSON | yes (Testcontainers Mongo) |
| `admin/AdminServiceTest.kt` | **new this phase:** platform-wide shipment search/filtering, failed-delivery listing, audit-log filtering, all via in-memory fakes | no (one deliberately-unexecuted `AnalyticsService` dependency — see file's doc comment; `getDashboard` itself is not covered here, since it needs a real `AnalyticsService` aggregation) |
| `testutil/*` | in-memory fakes for every repository interface, plus `TestAppFactory`/`TestFixtures` shared setup | n/a (test infrastructure, not itself a spec) |

## Known gaps

1. **Nothing has been compiled or run, in any phase** — see the top of this file and of
   `README.md`. The very first thing to do with real Gradle/network/Docker access is
   `.\gradlew.bat build` then `.\gradlew.bat test`, and fix whatever that surfaces; expect at least minor
   issues on the first real run of hand-written code this size.
2. **No `AdminService.getDashboard` test.** It calls `AnalyticsService.platformOverview`, which
   needs a real `MongoDatabase` for its aggregation pipeline — `AdminServiceTest.kt`'s other
   cases deliberately avoid calling it (see the file's doc comment for the "construct against an
   unreachable address, never call it" pattern this reuses from `AnalyticsServiceTest.kt`). A
   genuine dashboard test would need a Docker-gated Testcontainers Mongo case, seeded consistently
   through both the repository layer and the raw collections `AnalyticsService` queries directly —
   not written this phase; a reasonable next addition.
3. **No lint/format tool is configured** (no ktlint/detekt plugin in `build.gradle.kts`) — the CI
   workflow's lint step is a documented no-op (`continue-on-error: true`) rather than a real check.
4. **No dependency-vulnerability scan has been run** — see `docs/deployment.md`.
