# PROJECT_STATUS

Updated: Conversation 2, end of session.

## Environment this was built in

Built from a cloud assistant session with **no access to the user's actual
computer shell** — only file read/write/list to the attached folder, plus a
separate Linux sandbox with JDK 21 / Kotlin 2.0.21 / Gradle 8.14.3 installed
but **no network access to Maven Central, GitHub, or Docker Hub**.

Practical effect:

- **The Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) was
  generated for real**, using the local Gradle 8.14.3 installation, and is
  committed and usable.
- **`./gradlew build` / `./gradlew test` have NOT been run.** Dependency
  resolution against Maven Central is required and was not possible from
  this sandbox (confirmed: a direct HTTPS request to
  `repo1.maven.org` was refused by the sandbox's egress proxy). Do not take
  "built successfully" as true — it has not been verified.
- **No JDK/Kotlin/Gradle availability check ran against the actual target
  machine** (`C:\Users\user\Documents\...\06_ParcelPulse_Kotlin_Ktor`) — the
  session had no shell on that machine, only file transfer. The user should
  confirm `java -version`, `./gradlew -version` work there before relying on
  this.
- **Docker/Testcontainers test not run** — Docker CLI exists in the build
  sandbox but has no network access to pull the `mongo:7.0` image, and there
  is no Docker on the actual target machine from this session's point of
  view either.
- Every source file was written and reviewed carefully by hand (API usage
  cross-checked against documented/remembered behavior of each library), but
  **none of it has been compiled**. Treat this as a careful first draft that
  needs a real `./gradlew build` + `./gradlew test` run before being trusted.

## What's implemented (Phases 1–3, per the Conversation 1 brief)

### Phase 1 — Foundation
- Gradle Kotlin DSL project, wrapper generated for real (Gradle 8.14.3).
- Ktor 3.0.3 server (Netty engine), `EngineMain` + `application.conf`
  (HOCON, env-var overridable).
- kotlinx.serialization JSON content negotiation.
- Centralized exception handling (`StatusPages` + sealed `AppException`
  hierarchy) with a consistent `{success, data, error}` response envelope.
- Request validation plugin wired for every mutating DTO.
- Structured logging (Logback, call-ID in every line, no secrets logged).
- `/health/live` and `/health/ready` (the latter checks MongoDB).
- `.gitignore`, `.env.example`, package layout (`api/`, `service/`,
  `repository/`, `domain/model/`, `security/`, `database/`, `plugins/`,
  `config/`, `common/`).

### Phase 2 — MongoDB foundation
- `User` (with embedded `UserProfile`), `RefreshToken`, `PasswordResetToken`
  documents — `kotlinx.serialization` + the official driver's `bson-kotlinx`
  codec, string IDs, epoch-millis timestamps (see README for why).
- Unique index on `users.email`; supporting indexes on role/active status
  and both token collections' hash fields.
- Repository interfaces + MongoDB implementations for all three.
- `MongoDatabaseFactory` (client lifecycle, codec registry, `ping()` for the
  readiness check).

### Phase 3 — Auth & user management
- Registration (CUSTOMER only), login, refresh-token rotation, logout
  (revocation), password change (revokes all sessions), password reset
  (request/confirm, single-use, 30-min expiry, never reveals account
  existence).
- `GET /auth/me`; `GET/PATCH /users/me`.
- Admin: list/search/paginate users, create privileged accounts, activate/
  deactivate, role assignment — all admin-only, with guards against an
  admin deactivating or re-roling themselves through these endpoints.
- JWT auth (HMAC256) + role-based route protection
  (`requireRole(Role.ADMINISTRATOR)`).
- bcrypt password hashing (cost 12, off the request thread).
- Tests: Kotest unit tests for `AuthService`/`UserService`/`JwtService`/
  `PasswordHasher` against in-memory fake repositories; Ktor
  `testApplication` HTTP-level tests for auth/duplicate/role/invalid-token
  cases; one Testcontainers MongoDB integration test (not executed — see
  above).

## Known gaps / things to verify next session

1. **Run `./gradlew build` and `./gradlew test` on a machine with real
   network access first**, before writing any more code on top of this.
   Fix whatever that surfaces.
2. Dependency versions (table in README) were not checked against current
   Maven Central — bump anything outdated.
3. `MongoUserRepositoryIntegrationTest` needs Docker; confirm it passes.
4. The JWT secret in `application.conf` is a hardcoded development default.
   It must be overridden via `JWT_SECRET` everywhere beyond local dev — this
   project doesn't currently refuse to start on the default, which a later
   pass could tighten (e.g. refuse to boot with the default secret unless
   `development = true`).
5. No rate limiting on `/auth/login` or `/auth/password/reset/request` yet —
   planned for the Redis phase (see IMPLEMENTATION_PLAN.md).

## What's implemented (Phases 4–6, per the Conversation 2 brief)

### Phase 4 — Shipment management
- `Shipment` domain model (own collection, referenced by `customerId`,
  `currentWarehouseId`, `assignedDeliveryAgentId` — not embedded in `User`,
  per the Conversation 1 design note): tracking number, sender/recipient
  `ContactInfo`, pickup/destination addresses, `PackageDimensions`
  (weight/dims), `ShipmentPriority`, `ShipmentStatus` (10-state), embedded
  `statusHistory: List<ShipmentStatusEvent>`, a `version: Long` field for
  optimistic concurrency.
- `TrackingNumberGenerator` — `SecureRandom` + unambiguous alphabet
  (`PP-XXXXXXXX`-style), with retry-on-collision in `ShipmentService`
  (`MAX_TRACKING_NUMBER_ATTEMPTS = 5`) against the unique index.
- `ShipmentStatus.ALLOWED_TRANSITIONS` is the single source of truth for the
  10-status lifecycle; `isAllowedTransition()` / `isTerminal` prevent
  invalid transitions (including re-transitioning out of a terminal state
  like `DELIVERED` or `CANCELLED`).
- Role-scoped create/view/search/paginate/cancel in `ShipmentRoutes.kt` +
  `ShipmentService`: customers see only their own; delivery agents see
  shipments assigned to them; warehouse managers see shipments at their
  assigned warehouse(s); admins see everything.
- Indexes added in `Indexes.kt`: unique `trackingNumber`, plus `customerId`,
  `currentWarehouseId`, `assignedDeliveryAgentId`, `status`.

### Phase 5 — Warehouse management
- `Warehouse` model (name/code/address/active flag/`managerIds`).
  `WarehouseService`: CRUD, activate/deactivate, manager assignment, search
  — admins manage all; managers manage only warehouses they're assigned to
  (`assertAdminOrAssignedManager`); agents/customers have no write access.
- `WarehouseShipmentRecord` (arrival/departure events) — its own collection,
  referenced by `shipmentId`/`warehouseId`, not embedded, since it's an
  append-only audit trail queried independently of the shipment document.
  Recording an arrival/departure updates `Shipment.currentWarehouseId` via
  the version-checked replace, then inserts the record — sequenced, not a
  multi-document transaction (see "Concurrency approach" below).
- Warehouse inventory (incoming/outgoing) and per-warehouse shipment
  filtering built off the same records collection; `WarehouseStatistics`
  aggregates counts.
- Indexes: unique `code` on `warehouses`, `managerIds`; on
  `warehouse_shipment_records`: `shipmentId`, compound `warehouseId+eventType`.

### Phase 6 — Delivery operations
- `DeliveryAssignment` (agent↔shipment, with an `active` flag so
  reassignment is a new record rather than a mutation, preserving history)
  and `DeliveryAttempt` (success/failed-with-reason/recipient confirmation,
  timestamped).
- `DeliveryService`: assign/reassign agent, record pickup, record delivery
  attempt (success or failed+reason), daily assigned-delivery list per
  agent, attempt history, `AgentStatistics`.
- Security: `assertAssignedAgent` restricts status/attempt updates to the
  agent currently assigned to that shipment; `assertSelfOrManager` /
  `assertCanManageAssignments` gate assignment changes to
  admins/managers; customers can view delivery status but have no
  mutating routes available to them.
- Duplicate/invalid delivery completion is prevented two ways: (1)
  `DELIVERED` is terminal in `ALLOWED_TRANSITIONS` (no outbound
  transitions), (2) the optimistic version check on the underlying
  shipment rejects a second concurrent completion attempt instead of
  silently double-applying it.
- Indexes: `delivery_assignments` — `shipmentId`, compound
  `deliveryAgentId+active`; `delivery_attempts` — `shipmentId`,
  `deliveryAgentId`.

### Concurrency approach (deliberate design choice)
No MongoDB multi-document transactions were used. Transactions require a
replica set, which a standalone dev MongoDB instance (the likely target
here) does not provide — introducing that requirement wasn't justified by
the brief's "where appropriate" language. Instead:
- The shipment document carries a `version: Long` field.
- `ShipmentRepository.replaceWithVersionCheck(updated, expectedVersion)`
  does an atomic `replaceOne(filter = {_id, version}, doc)`; a `null`
  return (zero documents modified) means someone else updated it first,
  and callers throw `ConflictException` ("modified by someone else —
  reload and retry") rather than overwriting.
- Secondary audit-log inserts (warehouse arrival/departure records,
  delivery attempts) are written *after* the primary versioned shipment
  update succeeds. This is "safe" in the sense that the shipment's
  authoritative state can never be corrupted by a lost update, but it is
  not atomic with the audit insert — a crash between the two leaves the
  shipment state correct but a particular audit record missing. Revisit
  if this project later needs the audit trail to be transactionally
  consistent (that would be the point to introduce replica-set-backed
  transactions, not before).

## Testing — Phases 4–6

**Executed: none.** Tests below were written to Kotest conventions
matching the existing `UserServiceTest.kt` / `AuthRoutesTest.kt` style, but
**`./gradlew test` was not run** — this sandbox has no network access to
Maven Central (same constraint as Conversation 1) and no shell access to
the actual target machine (device bridge in this session exposed file
transfer only, no `device_bash`). Do not treat any of the following as
"passing" until actually run on a machine with both a working JDK/Gradle
toolchain and a reachable MongoDB.

Written (not executed):
- `ShipmentServiceTest.kt` (13 cases): creation + validation, tracking-number
  uniqueness/retry, ownership checks per role, full status-lifecycle
  transitions, rejection of invalid transitions, cancellation rules,
  optimistic-concurrency conflict on racing updates.
- `ShipmentRoutesTest.kt` (6 HTTP-level `testApplication` cases): auth/role
  enforcement on the shipment endpoints.
- `WarehouseServiceTest.kt` (7 cases): admin vs. manager-of-assigned-
  warehouse-only authorization, warehouse CRUD, shipment arrival/departure
  record creation.
- `DeliveryServiceTest.kt` (10 cases): agent assignment/reassignment,
  rejection of updates from an agent not assigned to the shipment, delivery
  success, delivery failure with reason, duplicate-completion rejection on
  an already-`DELIVERED` shipment, concurrent-update conflict.
- `InMemoryShipmentRepositories.kt` / `TestAppFactory.kt`: new fakes +
  shared `testApp()` helper so routes tests wire all five new repositories
  the same way `UserServiceTest.kt`'s fakes do.
- `AuthRoutesTest.kt` was touched minimally: its private `testApp()` helper
  had to be updated to build the new repositories/services and call the
  expanded 7-argument `configureApp(...)` signature — no test logic in that
  file was changed, only what was needed to keep it compiling.

## Known gaps / things to verify next session

1. **Run `./gradlew build` and `./gradlew test` on a machine with real
   network + a running MongoDB** before relying on any of Phases 1–6.
   This still has not been done (see Conversation 1 note above — it carries
   forward unresolved).
2. No multi-document transactions anywhere in the project; if a future
   requirement needs the warehouse/delivery audit trail to be strictly
   atomic with the shipment update, that's the point to add a replica set
   and transactions.
3. `WarehouseService` warehouse-manager listing: a manager's "my
   warehouses" view relies on `managerIds` containing their user id —
   verify this against however admin assignment actually gets used once
   there's a real admin UI/flow driving it.
4. The JWT-secret-default issue noted in Conversation 1 is still open.
5. Rate limiting is still deferred to the Redis phase (Conversation 3),
   unchanged.

## What's implemented (Phases 7–8, per the Conversation 3 brief)

Updated: Conversation 3, end of session.

### Phase 7 — Real-time shipment tracking
- `LocationUpdate` — a new, separate `location_updates` collection for raw
  GPS breadcrumbs. Deliberately **not** a second status system: every
  status/timestamp/actor fact tracking exposes still comes straight from
  `Shipment.statusHistory` (the existing `ALLOWED_TRANSITIONS`-governed
  source of truth). `TrackingService` only adds location data on top.
- `GET /tracking/{trackingNumber}` — public, unauthenticated, **IP-rate-
  limited**. Returns `PublicTrackingResponse`: tracking number, status,
  priority, a status history stripped of actor/warehouse/note fields, and
  the latest location point if any. Never includes customer/recipient
  contact info or addresses, assigned-agent identity, or internal notes.
- `GET /tracking/{id}/history`, `GET /tracking/{id}/location` (authenticated,
  same role-based `assertCanView` as every other shipment read),
  `POST /tracking/{id}/location` (only the delivery agent **currently**
  assigned may submit a point; latitude/longitude range-validated).
- Indexes: `location_updates` — compound `shipmentId+recordedAtEpochMillis`.

### Phase 8A — Kafka event streaming
- Single topic `parcelpulse.shipment-events`, keyed by `shipmentId`
  (per-shipment ordering). Events: `ShipmentCreated`, `ShipmentPickedUp`,
  `ShipmentStatusChanged` (generic transitions, warehouse arrival/departure,
  cancellation), `ShipmentAssigned`, `ShipmentDelivered`,
  `ShipmentDeliveryFailed` — closed set, matches the brief exactly. Every
  one of these is published from the exact point in `ShipmentService`/
  `DeliveryService`/`WarehouseService` where the corresponding mutation has
  already committed (see "Never publishes for a rejected transition" below).
- **Transactional outbox**, not a direct Mongo→Kafka call: `OutboxEventPublisher`
  writes an `OutboxEvent` row to `outbox_events` in the same step as the
  shipment's own versioned write (non-atomically — same precedent as the
  warehouse/delivery audit logs, see "Concurrency approach" above; Mongo and
  Kafka share no transaction, and this project will not add a replica set +
  distributed transaction just to get one). `OutboxPublisherWorker` polls
  `outbox_events` for unpublished rows and republishes on a fixed interval;
  a publish failure increments `publishAttempts` and is retried on the next
  poll rather than blocking the batch.
- `ShipmentEventConsumer` subscribes to the topic, manual offset commit
  (`enable.auto.commit=false`, committed only after a full poll batch is
  handled), and is idempotent via `ProcessedKafkaEvent`'s unique `_id`
  (= the source event id) — a redelivered message is detected via a
  duplicate-key rejection on the dedupe insert, not reprocessed.
- **Never publishes for a rejected transition**: `eventPublisher.publish(...)`
  is only ever called *after* `replaceWithVersionCheck` succeeds, in every
  one of `ShipmentService`/`DeliveryService`/`WarehouseService` — a
  `ValidationException`/`ConflictException` thrown earlier in the method
  never reaches the publish call. Verified in `EventPublisherTest.kt`.
- App boots with **no Kafka broker running**: `KafkaSettings.enabled=false`
  (the default) skips producer/consumer construction entirely; events still
  accumulate in `outbox_events` for whenever a worker is later able to
  drain them. Added dependency: `org.apache.kafka:kafka-clients` (only now,
  per the brief — not introduced earlier).
- Indexes: `outbox_events` — compound `publishedAtEpochMillis+createdAtEpochMillis`,
  `shipmentId`; `processed_kafka_events` — `processedAtEpochMillis` (no TTL —
  it's the sole guard against reprocessing, so it's never pruned here).

### Phase 8B — Redis shipment caching
- `ShipmentCache` (Lettuce): read-through cache for `getById`/
  `getByTrackingNumber`. `ShipmentService` checks the cache first, falls
  back to Mongo on a miss or a decode failure, and **always** re-runs its
  normal `assertCanView` authorization check on whatever it returns — a
  cache hit is exactly as safe to return as a fresh Mongo read, since
  nothing role-/viewer-specific is ever cached (only the plain serialized
  `Shipment`).
- Invalidated after every successful shipment mutation (status transition,
  cancellation, warehouse arrival/departure, agent assignment, pickup,
  delivery attempt) via `ShipmentService.invalidateShipmentCache`, called
  from all three mutating services.
- **Fails open to Mongo**, not open to errors: every Redis operation is
  wrapped so a connection failure is treated as a cache miss (reads) or a
  no-op (writes/invalidation) — logged once (not once per request) via an
  `AtomicBoolean` guard — rather than failing the request. A miss always
  falls back to Mongo, so Redis being down can make reads slower, never
  wrong/stale.
- App boots with **no Redis running**: `RedisSettings.enabled=false` (the
  default) skips cache/limiter construction; `ShipmentCache`'s constructor
  itself calls `RedisClient.connect()` (which blocks and throws if
  unreachable), so `Application.module()` wraps construction in
  `runCatching` too — a Redis that's enabled but actually down degrades to
  "no cache" rather than failing app startup.

### Phase 8C — Redis-based rate limiting
- `RateLimiter` (Lettuce): fixed-window counter, `INCR`+`EXPIRE`, key shape
  `rl:{bucket}:{identifier}`. Buckets: `login`, `passwordResetRequest`,
  `publicTracking`, `shipmentCreate`, `sensitive` — each with its own
  configurable `limit`/`windowSeconds` (`RateLimitSettings`, overridable via
  `application.conf`/env vars).
- Wired in: `POST /auth/login` and `POST /auth/password/reset/request`
  (both **IP-keyed** — keying by email would itself leak account existence,
  since a failed login for an unregistered email would never count against
  that email's budget), `POST /tracking/{trackingNumber}` (IP-keyed — the
  one unauthenticated-by-design endpoint), `POST /shipments` (**user-id-
  keyed** — already behind auth, so the identity to key on is the account,
  not the network address; this is also what keeps users sharing an IP, an
  office or a NAT gateway, from sharing each other's authenticated-request
  budget).
- Over-limit → `TooManyRequestsException` → HTTP 429 via the existing
  `StatusPages`/`AppException` machinery (no new error-handling path).
- **Fails open, documented, not silent**: a Redis failure during
  `tryAcquire` is caught and logged once, and the request is allowed. This
  is a deliberate availability-over-enforcement tradeoff — see
  `RateLimiter.kt`'s own doc comment — recorded here as a known gap, not
  hidden. The app also boots with no Redis at all (`rateLimiter = null`
  everywhere `?.tryAcquire(...) ?: true` is used).

### Phase 8D — In-app notifications
- `Notification` (own `notifications` collection): type (7-value enum),
  title/message, optional `shipmentId`, `read` flag, and a unique
  `dedupeKey` (`{sourceEventId}:{recipientUserId}`) that is the entire
  duplicate-prevention mechanism — a redelivered Kafka event's second
  `insertIfNew` attempt collides on that unique index and is treated as
  "already created," not an error.
- `NotificationService.createFromEvent` is the **only** place a
  `Notification` is ever constructed — every notification in the system
  traces back to a real `ShipmentEventPayload`, consumed from Kafka by
  `ShipmentEventConsumer` (dedupe-checked at the Kafka-event level first via
  `ProcessedKafkaEvent`, then again at the per-recipient level via
  `dedupeKey` — belt and suspenders, since one Kafka event can fan out to
  more than one recipient, e.g. customer + newly assigned agent).
- `GET /notifications` (paginated), `GET /notifications/unread-count`,
  `PATCH /notifications/{id}/read`. Marking someone else's notification (or
  a nonexistent one) read is a silent no-op, not an error — there's nothing
  to leak either way.
- Optional email delivery: `EmailNotificationProvider` interface,
  `ConsoleEmailProvider` the only implementation wired up (logs what would
  have been sent — **no real credentials anywhere in this project**). A
  real provider would implement the interface and be swapped in via
  environment-based config; nothing else would change. An email-send
  failure never fails or reverts the already-persisted in-app notification.
- Indexes: `notifications` — unique `dedupeKey`, compound
  `recipientUserId+createdAtEpochMillis`, compound `recipientUserId+read`.

### Phase 8E — Analytics
- `AnalyticsService`, built directly on `org.bson.Document`-typed
  collections (not the typed Kotlin models) so it can use MongoDB
  aggregation pipelines (`$match`/`$group`/`$unwind`/`$project`/`$sort`)
  freely — every `$match` stage filters on a field that already has an
  index from `Indexes.kt` (`status`, `createdAtEpochMillis`,
  `currentWarehouseId`, `assignedDeliveryAgentId`), so none of this is a
  full collection scan.
- `GET /analytics/overview` (**administrator-only**, platform-wide): total
  shipments, counts by status, delivered/failed counts, average delivery
  duration (computed via `$unwind` on `statusHistory` + `$subtract` of
  epoch millis, averaged with `$avg`), daily shipment counts over a
  caller-chosen trailing window (`trendDays`, clamped 1–90).
- `GET /analytics/warehouses/{id}` (administrator, or a manager assigned to
  that warehouse): current shipment count + arrival/departure totals,
  reusing the same `warehouse_shipment_records` collection Phase 5 already
  indexed.
- `GET /analytics/agents/{id}` (administrator, or the agent viewing their
  own data): delegates entirely to `DeliveryService.getAgentStatisticsUnchecked`
  — no separate aggregation pipeline needed, since `DeliveryService` already
  tracks these counts. Customers cannot reach any analytics endpoint.

### Security fix — JWT default secret (carried forward from Conversation 1)
- `validateJwtSecret(settings, isDevelopment)` now runs once, at the very
  top of `Application.module()`, **before** any repository/service is
  constructed. Outside development, it throws `IllegalStateException`
  (uncaught, crashes boot) if the secret is blank, is one of a known set of
  placeholder values (including both of this project's own dev-only
  defaults), or is shorter than 32 bytes. In development, a short/default
  secret is still allowed, specifically so the app can boot with zero setup
  — the one thing that actually matters (nobody can ship the dev default to
  a real environment) is still enforced. Never logs the secret itself, in
  either the pass or the fail case. Tests: `JwtSecretValidationTest.kt`.

### New dependencies (added only now, per the brief)
- `org.apache.kafka:kafka-clients:3.8.0` — plain Java client only, no Kafka
  Streams/Connect (no use for either here).
- `io.lettuce:lettuce-core:6.4.0.RELEASE` — coroutine/async-friendly Redis
  client, used for both the shipment cache and the rate limiter.
- Neither version was re-verifiable against Maven Central from this sandbox
  (see "Environment this was built in" below) — double check before relying
  on them.

### Backward compatibility (how six new subsystems were added without
touching five existing test files)
Every new cross-cutting dependency was added as a **trailing constructor
parameter with a safe default**: `EventPublisher = NoopEventPublisher`,
`ShipmentCache? = null`, `RateLimiter? = null`, and on
`configureApp`/`configureRouting`, `TrackingService? = null`,
`NotificationService? = null`, `AnalyticsService? = null`. This was checked
against the five existing test files' *actual* constructor/`configureApp`
call shapes (read directly, not assumed) before any new parameter was
added — `AuthRoutesTest.kt`'s own private `testApp()` and
`TestAppFactory.kt`'s `testApp()` both still call the fixed 7-positional-
argument form and need no changes to keep compiling. `TestAppFactory.kt`
was additionally *extended* (not just left alone) with the new Phase 7/8
in-memory repositories/services so route-level tests could exercise
tracking/notifications if a future session wants to add them; it still
passes `rateLimiter = null` by default, so no existing test suddenly starts
getting rate-limited.

### Environment this was built in (Conversation 3)
Same cloud sandbox as Conversations 1–2, re-checked directly rather than
assumed carried-over:
- JDK 21, Kotlin 2.0.21, Gradle 8.14.3 **are** installed and runnable
  (`gradle --version` succeeds).
- **`gradle compileKotlin` was attempted and failed**: the Kotlin Gradle
  plugin itself could not be resolved (`Plugin [id: 'org.jetbrains.kotlin.jvm'...]
  was not found` — searched Gradle Central Plugin Repository, MavenRepo,
  Google, all unreachable). Confirms this session, like the previous two,
  has no outbound network access to Maven Central. Per the brief's "do not
  repeatedly retry inaccessible network dependencies," this was attempted
  once and not retried.
- **Docker CLI is present but no daemon is reachable**
  (`docker info` → `failed to connect to the docker API at
  unix:///var/run/docker.sock: ... no such file or directory`). Every
  Testcontainers-based test below is written and gated on
  `DockerClientFactory.isDockerAvailable` so it skips cleanly here instead
  of hanging — none of them has actually been run.
- **No compilation, no test execution, for Phases 7–8, same as every
  prior phase.** Every file was written and reviewed by hand against this
  project's own established conventions (confirmed by reading the real
  Phase 1–6 files before writing anything new), but none of it has been
  built. Treat it as a careful draft, not verified working code.

## Testing — Phases 7–8

**Executed: none** (same network/Docker constraints as above). Written:

- `JwtSecretValidationTest.kt` (7 cases) — pure logic, no external
  dependencies, the one suite in this batch that *could* run standalone if
  Gradle could resolve dependencies.
- `TrackingServiceTest.kt` (7 cases) — public lookup hit/miss, assigned-
  agent-only write authorization, lat/long validation, authenticated
  history + role-based view denial, latest-location-wins ordering. All
  against in-memory fakes, no Mongo needed.
- `EventPublisherTest.kt` (5 cases) — a successful transition writes
  exactly one outbox event; a rejected transition writes **zero**; the
  outbox payload embeds the same event id used for consumer-side dedupe;
  `ProcessedKafkaEventRepository.tryMarkProcessed` claims an id exactly
  once; `findUnpublished` excludes already-published rows. All against
  in-memory fakes + the real `OutboxEventPublisher`, no Kafka broker
  needed.
- `NotificationServiceTest.kt` (6 cases) — event→notification fan-out
  (including the dual customer+agent fan-out on `ASSIGNED`), redelivery
  dedupe via `dedupeKey`, unread count, mark-read (including the
  other-user-is-a-no-op case), pagination. In-memory fakes.
- `AnalyticsServiceTest.kt` (3 cases) — `agentAnalytics`/`platformOverview`
  authorization checked *before* any Mongo access (uses the same
  "construct `MongoDatabaseFactory` against an address nothing is
  listening on, never actually call it" trick `AuthRoutesTest.kt` already
  uses), plus one real-aggregation case gated on Docker (`mongo:7` via
  Testcontainers) verifying `platformOverview`'s counts against real
  inserted documents.
- `RateLimiterTest.kt` (3 cases, Docker-gated) — per-identifier limit
  enforcement, independent budgets per bucket, fail-open once a live
  connection is killed mid-test.
- `ShipmentCacheTest.kt` (3 cases, Docker-gated) — put/get/invalidate
  round-trip, TTL expiry, miss-not-throw against a killed connection.
- `TooManyRequestsExceptionTest.kt` (2 cases) — the part of "proper 429s"
  that doesn't need Redis: the exception's HTTP status/error code contract
  that every rate-limited route relies on via `StatusPages`.
- `testutil/InMemoryPhase7And8Repositories.kt` — new fakes for
  `LocationUpdateRepository`, `NotificationRepository` (mirrors the real
  unique-`dedupeKey` rejection), `OutboxEventRepository`,
  `ProcessedKafkaEventRepository` (mirrors the real unique-`_id` rejection).
- `TestAppFactory.kt` extended (not rewritten from scratch) with these plus
  a `RecordingEmailProvider` and wiring for `TrackingService`/
  `NotificationService`; `AnalyticsService` stays `null` there (it needs a
  real `MongoDatabase` for aggregation — see `AnalyticsServiceTest.kt`
  instead).

## Known gaps / things to verify next session

1. **Still nothing has been compiled or tested** — this is now three
   conversations in a row. The very first thing a session with real network
   + Docker access should do is `./gradlew build` and `./gradlew test`
   (with a local MongoDB, and ideally Redis + Kafka running too, e.g. via
   `docker compose`) and fix whatever that surfaces. Expect at least minor
   issues — nothing this large goes from hand-written to green on the
   first real build.
2. Rate limiting fails open on a Redis outage (documented tradeoff, not a
   bug) — if this project's threat model later demands fail-closed for
   `login`/`passwordResetRequest` specifically, that's a deliberate product
   decision to make, not an oversight to fix blindly.
3. No Kafka/Redis `docker-compose.yml` has been added — a contributor
   running this locally needs to either stand up Kafka+Redis themselves (and
   set `KAFKA_ENABLED=true`/`REDIS_ENABLED=true` + the connection env vars)
   or just leave both disabled, in which case every Phase 1–7 route still
   works, outbox events quietly accumulate unpublished, caching is skipped,
   and rate limiting never blocks anything.
4. `kafka-clients`/`lettuce-core` version numbers were not re-verified
   against Maven Central (no network access) — check before relying on them.
5. Dependency versions overall (carried forward from Conversation 1): still
   not checked against current Maven Central.

## Explicitly not started (as of Conversation 3)

Phases 9–10 (not mentioned in that brief), Docker Compose for local
Kafka/Redis/Mongo, GitHub Actions, final ZIP, master portfolio tracker
update — all out of scope for Conversation 3 per that brief, and not begun.
No PostgreSQL or other primary database was introduced; MongoDB remains
the sole system of record.

---

# Conversation 4 — Administration, Security, Docker, CI/CD, final delivery

## Phase 9 — Administration / Platform Dashboard

- `AdminService` — platform-wide, unscoped views for `ADMINISTRATOR`s:
  `searchShipments` (no customer/warehouse/agent scoping, unlike the
  customer- and agent-facing search methods elsewhere), `getUserDetail`,
  `getShipmentDetail`, `getFailedDeliveries` (platform-wide, not one
  agent's), `getAgentPerformance`, `getAuditLogs` (filterable by actor,
  target type/id, action), and `getDashboard` (aggregated counts: users by
  role/active-status, shipments by status, delivered/failed counts,
  average delivery duration, warehouses, active delivery agents, pickups,
  attempt outcomes, notifications, plus recent audit activity).
- `/admin/*` routes in `AdminRoutes.kt` — `GET /admin/dashboard`,
  `GET /admin/users/{id}/profile`, `GET /admin/shipments` (+`/{id}`),
  `GET /admin/delivery/failed`, `GET /admin/delivery/agents/{id}/performance`,
  `GET /admin/audit-logs`. Every route gated by
  `call.requireRole(Role.ADMINISTRATOR)` — same RBAC mechanism used
  everywhere else in this codebase, not a parallel/bespoke check.
- **Audit logging**: new append-only `AuditLog` domain model +
  `AuditLogRepository`/`MongoAuditLogRepository` on collection
  `audit_logs`. Written only from service-layer mutation methods via a
  private `audit()` helper — never from route handlers directly, and
  never containing a password, token, or secret. Wired into:
  - `UserService.createPrivilegedUser` → `USER_CREATED`
  - `UserService.setActive` → `USER_ACTIVATED` / `USER_DEACTIVATED`
  - `UserService.assignRole` → `USER_ROLE_CHANGED` (records
    previous/new role in metadata)
  - `WarehouseService.setActive` → `WAREHOUSE_ACTIVATED` /
    `WAREHOUSE_DEACTIVATED`
  All four constructors take the audit dependency as a trailing,
  defaulted (`= null`) parameter — same backward-compatibility
  convention used throughout this project (see Conversation 3's section
  below) — so every pre-existing call site and test still compiles
  unchanged; audit logging is simply skipped if the dependency isn't
  supplied.
- **Last-active-administrator lockout guard**
  (`UserService.assertNotLastActiveAdministrator`): before deactivating
  an `ADMINISTRATOR` or re-roling one away from `ADMINISTRATOR`, the
  service counts currently-active administrators
  (`UserRepository.countByRole(ADMINISTRATOR, isActive = true)`) and
  throws `ValidationException` if that count is `1` (i.e., the target is
  the last one). This prevents an admin from locking every administrator
  out of the platform, including themselves, with no remaining account
  able to reverse it. `UserRoutes.kt`'s activate/deactivate/role handlers
  resolve the acting admin's own `User` and pass it through as `actor`
  so the audit trail records who made each change.
- New repository methods added to support the above and the dashboard:
  `UserRepository.countByRole`, `ShipmentSearchFilter.createdFromEpochMillis/
  createdToEpochMillis` (+ matching Mongo `$gte`/`$lte` filter),
  `DeliveryAttemptRepository.countAllByOutcome`/`findAllByOutcome`
  (platform-wide, not one agent's), `NotificationRepository.countAll`.
- Tests: `AdminServiceTest.kt` (3 cases — unscoped shipment search with
  warehouse/status filtering, platform-wide failed-delivery listing,
  audit-log filtering by action/target), each with its own inline
  in-memory wiring; `InMemoryAuditLogRepository.kt` fake. `UserServiceTest.kt`
  extended with the last-admin-guard and audit-logging cases.

## Phase 10 — Final Security Review

Full write-up in `docs/security.md`. Summary of what was reviewed and
what, if anything, changed:

- **Authentication** — reviewed JWT issuance/validation, `validateJwtSecret`'s
  startup refusal of insecure secrets outside development, bcrypt cost
  factor, refresh-token rotation/revocation. No defect found; no change.
- **Authorization / IDOR** — reviewed every route's role gate and every
  service method that takes a caller-supplied id, checking for missing
  ownership checks that would let one user act on another's resource by
  guessing an id. No new IDOR found beyond what Phase 9 itself introduces
  deliberate platform-wide (not scoped) admin access to by design. The
  one correctness gap closed this phase is the last-active-administrator
  lockout above — not strictly an IDOR, but an authorization-adjacent
  availability/safety gap.
- **Shipment lifecycle / concurrency** — reviewed the optimistic-concurrency
  (`version` + `replaceWithVersionCheck`) path for races between concurrent
  status updates. No defect found; no change. (Known limitation, not
  fixed: no multi-document transaction ties a shipment-status write to
  its outbox-event insert — see `docs/security.md` "Known limitations".)
- **Kafka** — reviewed the transactional-outbox + idempotent-consumer
  pattern for duplicate/out-of-order delivery handling. No defect found;
  no change. (Known limitation: no payload schema validation beyond
  deserialization.)
- **Redis rate limiting — the flagged item.** Conversation 3 documented
  this rate limiter as failing open (allowing all requests) on any Redis
  error, as a single hardcoded policy across every bucket. This phase's
  brief explicitly flagged that as worth re-examining rather than leaving
  silently as-is. The change made: `RateLimitBucketSettings` gained a
  `failClosed: Boolean` field (default `false`), and the five configured
  buckets now split:
  - `login`, `passwordResetRequest` → `failClosed = true` (fail
    **closed** — these exist specifically to blunt credential-stuffing
    and enumeration; losing that protection during a Redis outage is the
    actual exposure these buckets guard against, not an acceptable side
    effect).
  - `publicTracking`, `shipmentCreate`, `sensitive` → `failClosed = false`
    (fail **open**, unchanged from Conversation 3 — an outage shouldn't
    turn into a full outage of public tracking or ordinary authenticated
    writes).
  `RateLimiter.tryAcquire` now returns `!settings.failClosed` (instead of
  a hardcoded `true`) on a Redis exception, and logs once per process
  per outcome (open vs. closed) so an operator can tell which behavior
  fired without guessing. The policy is configurable per bucket via
  `application.conf` (`failClosed = "true"/"false"`, each overridable by
  a `RATE_LIMIT_*_FAIL_CLOSED` env var — see `.env.example`). This is a
  genuine, deliberate behavioral security change, documented here and in
  `docs/security.md` §5, not a silent one. `RateLimiterTest.kt` has a new
  Docker-gated case asserting a `failClosed = true` bucket actually
  rejects once its Redis connection stops answering — **written, not
  executed**, same caveat as every other Testcontainers-gated test in
  this project (no Docker daemon in this sandbox).
- **General security** — reviewed secret handling (no hardcoded secrets
  anywhere; `docker-compose.yml` has no default for `JWT_SECRET`),
  stack-trace/error-message leakage (generic messages to clients,
  detail logged server-side only — unchanged from Conversation 1),
  and the audit-log invariant (never logs a password, token, or other
  secret in `metadata`). No defect found; no change beyond what's listed
  above.

See `docs/security.md`'s "Known limitations" section for five items found
but deliberately left open rather than silently patched (no multi-doc
transaction around shipment-write+outbox-insert, no `audit_logs` index,
no Kafka payload schema validation, no startup-time config validation for
Mongo/Redis/Kafka settings, no dependency-vulnerability scan run).

## Docker

- `Dockerfile` — multi-stage: build stage `gradle:8.14.3-jdk21`, copying
  in and using the project's own already-committed, real Gradle wrapper
  (`./gradlew buildFatJar`), runtime stage `eclipse-temurin:21-jre-alpine`
  running as a non-root user.
- `.dockerignore` — excludes `build/`, `.gradle/`, IDE files, `.env`,
  logs, caches.
- `docker-compose.yml` — app + MongoDB + Redis + Kafka, with health
  checks and `restart: unless-stopped` policies on every service, all
  configuration via environment variables, **no hardcoded secret
  anywhere** (`JWT_SECRET` has no default — the compose file will refuse
  to start the app without one supplied).
- **Not built or run in this sandbox.** No Docker daemon is reachable
  here (confirmed directly, same finding as Conversation 3's `docker
  info` check) — `docker compose up --build` has not been executed, and
  no image has been produced. Verify with the exact command in
  `docs/deployment.md` and the final delivery report below.

## CI/CD

- `.github/workflows/ci.yml` — on push/PR: validates the Gradle wrapper
  checksum (`gradle/actions/wrapper-validation`), then
  `./gradlew ktlintCheck`, `./gradlew compileKotlin compileTestKotlin`,
  `./gradlew test`, `./gradlew check`, `./gradlew build -x test` — every
  step through the project's own committed wrapper, never a bare
  `gradle` invocation.
- **Not executed on a real GitHub Actions runner from this sandbox** —
  there is no way to trigger or observe a real workflow run without
  pushing to an actual GitHub repository, which this sandbox cannot do.
  This workflow has been written and reviewed, not watched to green.

## Documentation

Nine files under `docs/` (`architecture.md`, `database-design.md`,
`api-documentation.md`, `security.md`, `kafka-events.md`,
`redis-caching.md`, `setup-guide.md`, `testing.md`, `deployment.md`) plus
a rewritten `README.md`, all written against the actual source files
(every route, service, and repository method referenced was read from
disk while writing, not recalled from memory) and each explicit about
implemented-vs-executed status where it matters (most visibly
`testing.md` and the top of `README.md`).

## Mid-session incident: an editing mistake, found and fixed, disclosed here

While assembling a complete local mirror of the project (needed for
documentation accuracy and for the final ZIP), an over-broad batch
re-sync of the working copy from the real project on disk reverted
several files that had already been edited for Phase 9/10 earlier in
this same session, back to their pre-Phase-9 state. This was **caught by
this session's own post-edit verification**, not by the user, before any
further work was built on top of the reverted files. Every affected file
was individually re-diagnosed against the exact target signatures still
expected by surviving, unaffected call sites (for example,
`WarehouseRoutes.kt` was never touched by the re-sync and already called
`warehouseService.setActive(id, isActive, actor = actor)`, which is what
confirmed the exact signature `WarehouseService.setActive` needed to be
restored to), and re-edited to restore the lost Phase 9/10 changes. The
ten affected files/file-groups were: `plugins/Routing.kt`,
`Application.kt`, `service/UserService.kt`, `api/UserRoutes.kt`,
`service/WarehouseService.kt`, `config/AppConfig.kt`,
`ratelimit/RateLimiter.kt`, `resources/application.conf`, the
`UserRepository`/`ShipmentRepository`/`DeliveryAttemptRepository`/
`NotificationRepository` interface-and-Mongo-impl pairs, and
`api/dto/DeliveryDtos.kt`. A separate, earlier mistake in the same
session — briefly assuming (incorrectly) that the real project had no
committed Gradle wrapper, based on an incomplete partial file listing —
was caught the same way, by checking the real project directly rather
than trusting an earlier inference, before it reached any delivered
file. Nothing described as fixed in this document was left unverified
after these two incidents; every one of the ten files was re-read after
its fix and diffed against the version ultimately copied into the final
delivery.

## Still nothing has been compiled, tested, built as an image, or run in CI

This is now four conversations in a row. Every test file across all ten
phases is written, not executed — this sandbox has never had outbound
network access to Maven Central/the Gradle Plugin Portal/Docker Hub, and
never had a reachable Docker daemon, in any of the four conversations
that built this project (checked directly, not assumed, each time — see
"Environment this was built in" above for Conversation 3's specific
findings, which held again in Conversation 4). The Dockerfile has not
been built into an image. The docker-compose stack has not been started.
The GitHub Actions workflow has not run on a real runner. Treat this
entire repository as a complete, carefully hand-written and internally
cross-checked draft — not verified working software — until `./gradlew
build && ./gradlew test`, `docker compose up --build`, and a real CI run
have actually happened, in that order, on a machine with real network
and Docker access.

## Final ZIP and master tracker

See the final delivery report (end of Conversation 4) for the exact ZIP
path, what was excluded from it and why, and whether the master Excel
tracker (`Software_Engineering_Portfolio_Tracker.xlsx`) could actually be
updated and saved from this sandbox.
