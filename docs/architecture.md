# Architecture

Plain layered architecture, no DI framework (Koin/Dagger would be unnecessary ceremony for a
project this size) — every dependency is wired by hand in `Application.kt`, then threaded through
`configureApp(...)` → `configureRouting(...)` into each `*Routes.kt` function.

```
api/            Ktor routes + request/response DTOs. Thin — no business logic.
  dto/          *Dtos.kt + toResponse() extension functions per domain area.
service/        Business logic. Talks to repositories, never to Mongo/Redis/Kafka directly.
repository/     Interfaces + MongoDB implementations. One collection each.
domain/model/   Plain @Serializable data classes stored in MongoDB.
security/       Password hashing, JWT issuing/validation, refresh-token hashing.
cache/          ShipmentCache — Redis-backed read-through cache.
ratelimit/      RateLimiter — Redis-backed fixed-window counter.
kafka/          OutboxPublisherWorker, ShipmentEventConsumer, KafkaProducerService.
database/       MongoDatabaseFactory (client/codec setup, index bootstrap, health ping).
plugins/        Ktor feature installation, one file per concern (Routing, Security, ...).
config/         Typed data classes over application.conf (AppConfig and friends).
common/         Shared ApiResponse envelope + exception hierarchy (StatusPages maps these to HTTP).
```

## Layering rule

A route handler: reads/validates input, resolves the authenticated principal, calls exactly one
service method, serializes the result. It never talks to a repository, the cache, or Kafka
directly. `AdminService` (Phase 9) follows the same rule one level up — it is itself a thin
aggregation layer over the Phase 3–8 services, not a second copy of their business logic (see
"Reuse over duplication" below).

## Cross-cutting decisions

- **String IDs, not BSON `ObjectId`, in application code.** Every document's `_id` is a hex
  string generated with `ObjectId().toHexString()` at creation time — a stable, opaque string
  from creation through every API response and JWT claim, no BSON-type conversion in the stack.
- **Timestamps as epoch-millis `Long`, not BSON `Date`.** Simple, deterministic
  (de)serialization with `kotlinx.serialization`. Trade-off: no Mongo TTL index on these fields —
  refresh-token/password-reset-token expiry is checked in application code instead.
- **Optimistic concurrency via a `version: Long` field**, not Mongo transactions. Every mutating
  write to a `Shipment` goes through `ShipmentRepository.replaceWithVersionCheck` — an atomic
  `replaceOne` filtered on both `_id` and the caller's expected `version`. Two concurrent updates
  can't both win; the loser's filter simply stops matching. See `docs/database-design.md` and
  `docs/security.md` §3.
- **Transactional outbox for Kafka, not a dual-write.** A shipment mutation and its
  corresponding `OutboxEvent` are written in the same service-layer call (same Mongo document in
  the common case); `OutboxPublisherWorker` polls and publishes independently. See
  `docs/kafka-events.md`.
- **Redis is fully optional at runtime.** `REDIS_ENABLED=false` (the default) means no cache, no
  rate limiting — every other feature works unchanged. `KAFKA_ENABLED=false` similarly means
  outbox events accumulate unpublished rather than failing anything.
- **Reuse over duplication (Phase 9 specifically).** `AdminService` does not re-implement
  user/warehouse/shipment mutation logic — it delegates to `UserService`/`WarehouseService`/
  `ShipmentService`/`DeliveryService` for every write, and to `AnalyticsService.platformOverview`
  for the dashboard's shipment aggregation, adding only the read-side queries
  (`searchShipments`, `getFailedDeliveries`, `getAuditLogs`) that didn't already exist in an
  unscoped (platform-wide) form.
- **Audit logging is a service-layer concern, not a route concern.** `AuditLogRepository.insert`
  is only ever called from inside `UserService`/`WarehouseService` mutation methods — never from
  a route handler — so there is exactly one place per mutation that decides what gets logged,
  which is also what keeps secrets out of the log (see `docs/security.md` §6).
- **No automatic POJO/reflection mapping.** Documents are plain `@Serializable` data classes,
  mapped via the official driver's `bson-kotlinx` module (`KotlinSerializerCodecProvider`).

## Request flow (typical authenticated write)

```
HTTP request
  → Ktor routing (plugins/Routing.kt) matches the route
  → authenticate(AUTH_JWT) validates the JWT, builds a UserPrincipal
  → *Routes.kt handler: parse/validate input, call one service method
  → *Service: authorization check → business-rule validation → repository call(s)
       (→ ShipmentCache invalidate, OutboxEvent insert, AuditLog insert — as applicable)
  → repository: typed Filters.*, replaceWithVersionCheck for mutations
  → handler: map result to a *Response DTO, call.respond(ApiResponse.ok(...))

Any thrown domain exception (ValidationException, NotFoundException, ForbiddenException,
TooManyRequestsException, ...) is caught once, centrally, by StatusPages and mapped to the
matching HTTP status + ApiResponse error envelope — handlers never catch these themselves.
```
