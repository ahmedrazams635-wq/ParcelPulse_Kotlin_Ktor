# Security Review (Phase 10)

This document is the Phase 10 final security review: what was checked, what was found, what was
fixed, and — for every finding — whether it is confirmed by an actual test run or only by code
reading. Per PROJECT_STATUS.md, this sandbox has no reachable Docker daemon and no outbound
network access to Maven Central, so **no code in this project, including the tests referenced
below, has been compiled or executed in this environment.** Every "fixed" item below is a code
change believed correct by inspection against the existing, previously-working patterns in this
codebase, not a verified one. Run the commands in `docs/testing.md` on a machine with Docker and
network access to actually confirm them.

## 1. Authentication

- **JWT configuration/validation.** `JwtService` signs access tokens with HMAC256 and a
  configured issuer/audience/expiry (`application.conf` → `JwtSettings`). `validateJwtSecret`
  (`security/JwtSecretValidation.kt`) runs once at startup and refuses to boot outside
  development if `JWT_SECRET` is blank, a known placeholder (`"secret"`, `"changeme"`, the
  committed dev default, …), or shorter than 32 bytes. This was a Conversation 1 fix and is
  unchanged in this review — re-read and confirmed still correct: the check runs before any
  `JwtService` is constructed, and it never logs the secret itself in either branch.
- **Refresh-token rotation/revocation.** `AuthService.refresh` looks up the presented token by
  SHA-256 hash, rejects it if already `revoked` or past `expiresAtEpochMillis`, and — critically —
  revokes the *old* token before issuing the new pair (`refreshTokenRepository.revoke(stored.id)`
  happens as part of rotation, not logout only). That means a stolen-and-replayed refresh token is
  rejected the moment the legitimate client has rotated past it: the revoked check at the top of
  `refresh` catches the replay. `logout` revokes a single token; `confirmPasswordReset` calls
  `revokeAllForUser`, so a password reset invalidates every outstanding session, not just the one
  used to request the reset. No change needed here — this is correct as implemented.
- **Password hashing.** `jbcrypt` (`BCrypt.hashpw`/`checkpw`) for all stored passwords, no
  reduced-cost or custom work factor override anywhere in the codebase — confirmed by inspection.
- **Password-reset handling.** Reset tokens are opaque random strings (`RefreshTokenIssuer.generate`,
  32 bytes from `SecureRandom`), stored only by hash, single-use (`markUsed`), and
  `requestPasswordReset` returns the same response whether or not the email exists (checked in
  `AuthService` — no behavioral difference an attacker could use to enumerate registered emails).
  No change needed.
- **Auth error behavior.** Login failures return the same generic "invalid credentials" error for
  "no such user" and "wrong password" alike (checked in `AuthService.login` / `StatusPages.kt`) —
  no user-enumeration difference in response shape or timing-sensitive branching was found.

## 2. Authorization

- **Ownership checks.** Customer-facing shipment reads go through
  `ShipmentService.getByIdAuthorized`, which checks the caller against `customerId` /
  `assignedDeliveryAgentId` / warehouse assignment depending on role, before the raw `Shipment` is
  ever returned. The new Phase 9 admin surface (`AdminService.getShipmentDetail`,
  `.searchShipments`, `.getUserDetail`, `.getAgentPerformance`, `.getFailedDeliveries`,
  `.getAuditLogs`, `.getDashboard`) deliberately bypasses per-row ownership checks — that is
  correct *only* because every one of those methods is reachable solely through
  `AdminRoutes.kt`, and every route in that file opens with `call.requireRole(Role.ADMINISTRATOR)`
  before calling into `AdminService`. `AdminService` itself does not re-check the role — this was
  a deliberate "single call site, already enforced there" design choice (see the class doc
  comment on `AdminService`), not an oversight, and mirrors how `AnalyticsService.platformOverview`
  already does its own second administrator check independently as belt-and-suspenders.
- **Privilege escalation.** `UserService.assignRole` and `.setActive` are the only ways to change a
  user's role or active status, and both are reachable only via `AdminRoutes`/`UserRoutes` admin
  endpoints (`requireRole(Role.ADMINISTRATOR)`). There is no user-facing "update my own role"
  endpoint. `createPrivilegedUser` (creating a non-customer account) is likewise admin-only.
- **Last-active-administrator lockout (new in Phase 9).** Before this review, the only
  self-lockout guard was "an admin cannot deactivate/demote *themselves*"
  (`targetUserId == actingAdminId`). That left a gap: a *different* admin could still deactivate
  or demote the very last other active administrator, leaving the platform with zero admins and
  no way to recover without direct database access. Fixed by adding
  `UserService.assertNotLastActiveAdministrator`, called from both `setActive` (when
  deactivating) and `assignRole` (when the new role is not `ADMINISTRATOR`), using the new
  `UserRepository.countByRole(Role.ADMINISTRATOR, isActive = true)` to check the pre-mutation
  count. Covered by new tests in `UserServiceTest.kt` (not executed — see above).
- **Tracking privacy.** The public tracking lookup (`TrackingRoutes`, pre-existing from an
  earlier phase) returns status/location-level fields only, never `sender`/`recipient` contact
  details or the assigned agent's identity — re-confirmed by inspection in this review, no change.

## 3. Shipment lifecycle / concurrency

- **Status transitions.** `ShipmentService`'s transition table (pre-existing) was re-read and
  still rejects any transition not in its explicit allow-list — e.g. `DELIVERED` cannot transition
  anywhere, `CANCELLED` is terminal. No change.
- **Optimistic versioning.** Every mutating write goes through
  `ShipmentRepository.replaceWithVersionCheck`, an atomic `replaceOne` filtered on both `_id` and
  the caller's in-memory `version`. Re-confirmed this review: there is no code path that mutates a
  `Shipment` via a plain `replaceOne`/`updateOne` that skips the version filter, which would
  reintroduce a lost-update race. No change.
- **Duplicate-delivery prevention.** A delivery attempt is only accepted if the shipment's current
  status is a state that permits it (enforced by the same transition table) — two concurrent
  "mark delivered" calls for the same shipment race on the version-checked replace, so only one
  can win; the loser gets a normal "conflict, reload and retry" failure rather than double-booking
  the delivery. No change.
- **Audit/outbox consistency.** Every status-changing write and its corresponding `OutboxEvent`
  insert happen in the same service-layer method, against the same Mongo document in the common
  case — this project does not use multi-document ACID transactions for this (no replica-set
  transaction wrapping was found), so a crash between the shipment write and the outbox insert is
  a real, pre-existing gap. This is **not fixed in this review** — doing so would mean introducing
  Mongo multi-document transactions project-wide, which is a larger architectural change than a
  security-review bug fix, and is called out below under Known Limitations instead.

## 4. Kafka

- **Idempotency.** `ShipmentEventConsumer.handle` calls
  `processedEventRepository.tryMarkProcessed(payload.eventId)` *before* calling
  `NotificationService.createFromEvent`, and skips processing if that call reports the event id
  already seen. `ProcessedKafkaEvent._id` is the event id itself, so a duplicate insert is a Mongo
  duplicate-key no-op, not a race — re-confirmed this review, no change needed.
- **Retries.** The consumer commits offsets manually (`enable.auto.commit = false`), only after an
  entire poll batch is handled, so a crash mid-batch re-delivers from the last committed offset —
  which the idempotency check above absorbs. The outbox publisher retries a failed send
  indefinitely via `incrementAttempts` + the next poll cycle, rather than blocking the batch or
  crashing the worker. No change.
- **Poison messages.** `handle` wraps JSON decoding in a `try/catch` and logs+skips a message that
  fails to parse, rather than throwing out of the poll loop (which would otherwise stall the
  consumer on the same unparseable record forever). Re-confirmed, no change.
- **Payload validation.** `ShipmentEventPayload` is a `kotlinx.serialization` data class decoded
  with `ignoreUnknownKeys = true`; a structurally valid-but-garbage payload (e.g. an unknown
  shipment id) is handled downstream by `NotificationService.createFromEvent`, which looks up the
  referenced shipment/user and is expected to no-op or log if the reference doesn't resolve. This
  was not changed, and is noted under Known Limitations: there is no schema-level validation layer
  rejecting a malformed-but-parseable event before it reaches notification creation.
- **Graceful shutdown.** `ShipmentEventConsumer.stop()`/the `WakeupException` catch and
  `OutboxPublisherWorker.stop()`'s `job?.cancel()` were re-confirmed to run as part of this
  review — both are wired into `Application.module()`'s shutdown hook from an earlier phase.

## 5. Redis

- **Cache authorization/isolation.** `ShipmentCache` stores only the serialized `Shipment` JSON,
  keyed by shipment id / tracking number — no per-viewer or per-role variant is ever cached, so a
  cache hit carries no authorization decision; `ShipmentService` always runs its own
  `assertCanView` check *after* the cache returns a value, hit or miss. Confirmed by inspection,
  no change.
- **Invalidation.** `ShipmentCache.invalidate` is called after every successful shipment write
  (pre-existing). Re-confirmed this review: there is no mutating code path that updates a
  `Shipment` without the corresponding cache invalidation call.
- **TTL.** `shipmentCacheTtlSeconds` bounds staleness even if an invalidation call were ever
  missed. No change.
- **Outage behavior (cache).** `ShipmentCache.guarded` catches any Redis exception, logs once,
  and returns `null` — a Redis outage degrades every cached read to "always miss, fall through to
  Mongo." This fail-open behavior is intentional and correct **for the cache**: a cache is a speed
  optimization, not a security control, so losing it should never block a request. No change.
- **Outage behavior (rate limiter) — the flagged item.** Before this review,
  `RateLimiter.tryAcquire` had the identical fail-open behavior as the cache: on any Redis
  exception, the request was always allowed through, for every bucket, with no way to configure
  otherwise. That is defensible for a cache; it is **not** defensible for every rate-limited
  endpoint. If Redis goes down, `login` and `passwordResetRequest` — the two buckets that exist
  specifically to blunt credential-stuffing and account-enumeration — would silently lose all
  brute-force protection for the entire outage, with nothing but a once-per-process log line to
  notice it.

  **Fix:** rate limiting is now a *per-bucket configurable* policy, not a single project-wide
  constant. `RateLimitBucketSettings` gained a `failClosed: Boolean` field (default `false`,
  preserving the old behavior for buckets where it's still the right call). `RateLimiter.tryAcquire`
  now returns `!settings.failClosed` on a Redis failure instead of the old hardcoded `true`.
  `AppConfig.RateLimitSettings` sets the new field's *default* per bucket:

  | Bucket | `failClosed` | Rationale |
  |---|---|---|
  | `login` | `true` | Exists specifically to blunt credential stuffing; silently disabling it during an outage is worse than returning 429s to legitimate users for that window. |
  | `passwordResetRequest` | `true` | Same reasoning — this endpoint is a prime enumeration/abuse target. |
  | `publicTracking` | `false` (unchanged) | Public, read-only, no credentials at stake; blocking all tracking lookups platform-wide because Redis is briefly down is worse than a temporary loss of abuse throttling. |
  | `shipmentCreate` | `false` (unchanged) | Authenticated, already behind login; an outage-window write-throughput spike is a much smaller risk than blocking legitimate customer/warehouse operations. |
  | `sensitive` | `false` (unchanged) | Generic catch-all bucket for already-authenticated sensitive actions; kept conservative (fail open) since it isn't a single well-understood attack surface the way login/password-reset are. |

  Every default is overridable per-environment via `application.conf` (`rateLimit.<bucket>.failClosed`,
  itself overridable by `RATE_LIMIT_<BUCKET>_FAIL_CLOSED` env vars — see `.env.example`), so an
  operator can tighten or loosen any bucket without a code change. **This is a deliberate,
  documented security-behavior change, not a silent one** — exactly per the brief's instruction
  not to silently change security behavior.

  **Test coverage:** `RateLimiterTest.kt` gained one new Docker-gated case (Testcontainers Redis):
  start a real Redis, acquire once successfully, stop the container, then assert that a
  `failClosed = true` bucket now denies the next call (whereas the project's existing cases
  already cover the `failClosed = false` / allow-through path). Like every other Testcontainers
  case in this project, it is written and believed correct but **not executed** in this sandbox —
  see `docs/testing.md`.

## 6. General security

- **Input validation.** Request DTOs are validated in the service layer (e.g. `AuthService`
  checks password strength, `ShipmentService` validates weight/dimensions are positive) before
  any database write — re-confirmed by inspection, no gaps found in the admin-surface DTOs added
  this phase (`AdminDtos.kt` carries no user-supplied free-form field beyond what's already
  validated by the services it delegates to).
- **NoSQL injection.** All Mongo queries in this project are built with the driver's typed
  `Filters.eq`/`Filters.and`/etc. builders against typed Kotlin values — there is no string
  concatenation into a query document anywhere in the codebase (checked across every
  `Mongo*Repository.kt` file, including the two new ones this phase,
  `MongoAuditLogRepository.kt` and the `createdFromEpochMillis`/`createdToEpochMillis` filter
  added to `MongoShipmentRepository.search`). This class of injection isn't reachable here.
- **Sensitive-data exposure.** Password hashes, refresh-token hashes, and reset-token hashes are
  never included in any `*Response` DTO (checked `UserDtos`/`AuthDtos`) — only on the internal
  domain models that are never serialized back to a client. The new `AuditLogResponse` DTO
  (`AdminDtos.kt`) exposes `actorEmail`, `action`, `targetType`/`targetId`, and `metadata` — see
  the next bullet for why `metadata` specifically is safe.
- **Logging safety / audit-log safety.** `AuditLogRepository.insert` is only ever called from
  service-layer mutation methods (`UserService.audit`, `WarehouseService.audit`) with small,
  explicit `Map<String, String>` metadata built by the calling method itself (e.g.
  `mapOf("role" to saved.role.name)`, `mapOf("previousIsActive" to ..., "newIsActive" to ...)`) —
  there is no code path that logs an entire request body, a password, or a token into an audit
  entry's metadata. This was a deliberate invariant from the design stage of this feature, not
  something retrofitted after the fact: every call site was written to log identifiers and enum
  values only.
- **Config validation.** `validateJwtSecret` (above) is the one startup-time config check in this
  project; `MongoSettings`/`RedisSettings`/`KafkaSettings` are read via HOCON with
  `${?ENV_VAR}` overrides and have sensible local-dev defaults, but (pre-existing, unchanged) no
  equivalent hard-fail validation for, say, an empty Mongo connection string outside development —
  noted under Known Limitations rather than fixed, since broadening `validateJwtSecret`'s pattern
  to every setting is a larger change than this review's scope of "fix genuine defects, avoid
  unnecessary rewrites."
- **Dependency security.** No dependency versions were changed in this review. `build.gradle.kts`
  pins specific versions (Ktor 3.0.3, Mongo driver 5.2.1, kafka-clients 3.8.0, lettuce 6.4.0,
  java-jwt, jbcrypt) rather than open ranges, which is good practice for reproducibility; running
  `./gradlew dependencies` and checking against a CVE database (e.g. via `gradle-versions-plugin`
  or OWASP Dependency-Check) was **not performed** — no network access in this sandbox to resolve
  or scan dependencies. Listed as a manual follow-up in `docs/deployment.md`.
- **Rate limiting.** Covered above (section 5) — this is where the review's one behavioral change
  lives.
- **Error handling.** `StatusPages.kt` (pre-existing, re-confirmed) maps domain exceptions
  (`ValidationException`, `NotFoundException`, `AuthorizationException`, etc.) to specific HTTP
  statuses with a generic message, and maps any unhandled exception to a generic 500 with no
  stack trace or exception message in the response body — re-confirmed no code path leaks an
  exception's `.message` (which could contain internal detail) directly into an HTTP response for
  unexpected exceptions.
- **Resource exhaustion.** Every paginated admin/search endpoint added or touched this phase
  (`AdminService.searchShipments`, `.getFailedDeliveries`, `.getAuditLogs`, and the pre-existing
  user/warehouse list endpoints) clamps `page` to `≥ 1` and `pageSize` to `1..100` before hitting
  the repository — re-confirmed no new unbounded-`pageSize` endpoint was introduced.
- **Indexes.** `Indexes.kt` (pre-existing) was not modified this phase for the collections it
  already covers. The new `audit_logs` collection has **no index defined yet** beyond Mongo's
  implicit `_id` index — `AuditLogRepository.search` filters/sorts on `actorUserId`, `targetType`,
  `targetId`, `action`, and `atEpochMillis`, none of which are indexed. This is a genuine,
  real gap: left as a Known Limitation below rather than silently "fixed" with an index whose
  effect can't be verified without a running Mongo instance in this sandbox — see
  `docs/deployment.md` for the exact index to add before this collection sees production volume.
- **API privacy.** No new endpoint added this phase returns a field not already covered by an
  existing DTO's privacy posture (checked `AdminDtos.kt` against `UserDtos`/`ShipmentDtos`'s
  existing field sets).

## Known limitations (not fixed in this review, and why)

1. **No multi-document transaction wrapping shipment-write + outbox-insert.** A crash in the
   narrow window between the two leaves the shipment mutated with no corresponding outbox event.
   Architecturally correctable with Mongo replica-set transactions, but that is a larger change
   than this review's "fix genuine defects, avoid unnecessary rewrites" scope.
2. **No index on `audit_logs`** for `actorUserId`/`targetType`/`targetId`/`action`/`atEpochMillis`.
   See `docs/deployment.md` for the recommended index to add before production use.
3. **No schema-level rejection of a structurally-valid-but-semantically-garbage Kafka event**
   beyond what `NotificationService.createFromEvent`'s own lookups happen to catch.
4. **No startup-time hard validation for Mongo/Redis/Kafka connection settings** analogous to
   `validateJwtSecret` — a misconfigured (but non-blank) connection string is only discovered at
   first use, not at boot.
5. **No automated dependency-vulnerability scan was run** (no network access in this sandbox) —
   see `docs/deployment.md` for the manual step to run before a real deployment.

None of the above were silently patched over; each is a conscious decision, documented here, to
leave as a known gap rather than expand this review beyond fixing confirmed defects.
