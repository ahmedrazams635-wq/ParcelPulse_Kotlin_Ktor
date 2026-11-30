# Database Design (MongoDB)

One database, one collection per aggregate root — no embedding across aggregates (a shipment
references `currentWarehouseId`/`assignedDeliveryAgentId` by id, not by embedding the warehouse/
user document), because each of these is queried independently from several different angles
(by customer, by warehouse, by agent — see `docs/architecture.md`).

## Collections

| Collection | Model | Notes |
|---|---|---|
| `users` | `User` | `email` unique (case-insensitive); `role` drives RBAC throughout |
| `refresh_tokens` | `RefreshToken` | stores only a SHA-256 hash of the token, never the raw value |
| `password_reset_tokens` | `PasswordResetToken` | hash-only, single-use (`markUsed`) |
| `shipments` | `Shipment` | the central aggregate; `version: Long` backs optimistic concurrency |
| `warehouses` | `Warehouse` | `managerIds: List<String>` |
| `warehouse_shipment_records` | `WarehouseShipmentRecord` | one row per shipment arrival/departure at a warehouse — the audit trail `AnalyticsService` aggregates over directly |
| `delivery_assignments` | `DeliveryAssignment` | agent↔shipment assignment history |
| `delivery_attempts` | `DeliveryAttempt` | one row per pickup/delivered/failed attempt — distinct from `Shipment.statusHistory` because it carries delivery-specific detail (failure reason, recipient signature) |
| `location_updates` | `LocationUpdate` | agent-recorded GPS pings for tracking |
| `outbox_events` | `OutboxEvent` | the transactional outbox — see `docs/kafka-events.md` |
| `processed_kafka_events` | `ProcessedKafkaEvent` | consumer-side idempotency dedupe; unique `_id` = event id |
| `notifications` | `Notification` | `dedupeKey` unique index prevents duplicate notifications on event redelivery |
| `audit_logs` | `AuditLog` | **new in Phase 9** — append-only; see below |

## `audit_logs` (new, Phase 9)

```kotlin
data class AuditLog(
    val id: String,                      // _id, hex string
    val actorUserId: String,
    val actorEmail: String,
    val action: String,                  // e.g. "USER_CREATED", "WAREHOUSE_DEACTIVATED"
    val targetType: String,               // "User" | "Warehouse"
    val targetId: String,
    val metadata: Map<String, String>,    // small, explicit, never free-form request bodies
    val atEpochMillis: Long,
)
```

Written only from `UserService.audit`/`WarehouseService.audit`, called after a mutation
succeeds — never from a route handler, and never with secret or free-form request-body content
in `metadata` (see `docs/security.md` §6 for why that invariant matters). Queried via
`AuditLogRepository.search(actorUserId?, targetType?, targetId?, action?, page, pageSize)`,
sorted newest-first.

**Known gap (see `docs/security.md` §6 "Indexes"):** this collection has no index yet beyond the
implicit `_id` index, despite `search` filtering/sorting on `actorUserId`/`targetType`/
`targetId`/`action`/`atEpochMillis`. Recommended index to add before production volume (see
`docs/deployment.md`):

```js
db.audit_logs.createIndex({ atEpochMillis: -1 })
db.audit_logs.createIndex({ targetType: 1, targetId: 1, atEpochMillis: -1 })
db.audit_logs.createIndex({ actorUserId: 1, atEpochMillis: -1 })
```

## Optimistic concurrency

`Shipment.version` starts at `0` and is incremented by every successful
`replaceWithVersionCheck` call. Every mutating path (`ShipmentService`, `WarehouseService`
arrival/departure, `DeliveryService` assignment/pickup/attempt) passes the version it last read;
the repository's `replaceOne` filter is `{ _id: ..., version: expectedVersion }`, so a stale
write affects zero documents and is reported back as a conflict rather than silently overwriting
a concurrent change. See `docs/security.md` §3.

## Indexes (pre-existing, from earlier phases — `Indexes.kt`)

Not modified in this phase. `users.email` (unique), `shipments.trackingNumber` (unique),
`notifications.dedupeKey` (unique), plus role/status/warehouse/agent lookup indexes supporting
the query patterns each service actually uses. Not re-verified against a running Mongo instance
in this review (no Docker in this sandbox) — the `audit_logs` gap above is the one *new*,
confirmed-missing index from this phase.
