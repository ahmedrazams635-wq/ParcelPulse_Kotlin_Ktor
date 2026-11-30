# API Documentation

All responses use the envelope `{ "success": bool, "data": ..., "error": { "code", "message" } }`.
Auth is a `Bearer <accessToken>` header unless marked "none". Roles:
`ADMINISTRATOR`, `WAREHOUSE_MANAGER`, `DELIVERY_AGENT`, `CUSTOMER`.

This list was built by reading the actual route files, not from memory of what was planned —
accurate as of this delivery. It has not been exercised against a running server (no network/
Docker in this sandbox — see the top of README.md).

## Health

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/health/live` | none | process liveness only, never touches Mongo |
| GET | `/health/ready` | none | 503 if MongoDB is unreachable |

## Auth

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/auth/register` | none | always creates a `CUSTOMER` |
| POST | `/auth/login` | none | rate-limited (`login` bucket); returns access + refresh token |
| POST | `/auth/refresh` | none | rotates the refresh token; the old one is revoked |
| POST | `/auth/logout` | none | revokes the given refresh token |
| GET | `/auth/me` | bearer | current principal (id/email/role) |
| POST | `/auth/password/change` | bearer | revokes all existing sessions |
| POST | `/auth/password/reset/request` | none | rate-limited (`passwordResetRequest`); never reveals whether the email exists |
| POST | `/auth/password/reset/confirm` | none | single-use, time-limited token |

## Users

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/users/me` | bearer | own profile |
| PATCH | `/users/me` | bearer | update own profile fields |
| GET | `/admin/users` | ADMINISTRATOR | search/paginate (`query`, `role`, `isActive`, `page`, `pageSize`) |
| POST | `/admin/users` | ADMINISTRATOR | create a privileged account (non-`CUSTOMER` role); audited |
| GET | `/admin/users/{id}` | ADMINISTRATOR | single-user detail |
| PATCH | `/admin/users/{id}/activate` | ADMINISTRATOR | audited |
| PATCH | `/admin/users/{id}/deactivate` | ADMINISTRATOR | an admin can't deactivate themself, or the last active administrator; audited |
| PATCH | `/admin/users/{id}/role` | ADMINISTRATOR | an admin can't change their own role here, or demote the last active administrator; audited |

## Shipments

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/shipments` | bearer | rate-limited (`shipmentCreate`, per user) |
| GET | `/shipments` | bearer | own-scoped list (`query`, `status`, `priority`, `page`, `pageSize`) — see `AdminService.searchShipments` for the unscoped admin equivalent |
| GET | `/shipments/{id}` | bearer | ownership-checked (`getByIdAuthorized`) |
| PATCH | `/shipments/{id}/status` | bearer | optimistic-concurrency version check |
| POST | `/shipments/{id}/cancel` | bearer | |
| GET | `/shipments/{id}/warehouse-history` | bearer | |
| GET | `/shipments/{id}/delivery-attempts` | bearer | |

## Warehouses

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/admin/warehouses` | ADMINISTRATOR | |
| POST | `/admin/warehouses` | ADMINISTRATOR | |
| PATCH | `/admin/warehouses/{id}` | ADMINISTRATOR | |
| PATCH | `/admin/warehouses/{id}/activate` | ADMINISTRATOR | audited |
| PATCH | `/admin/warehouses/{id}/deactivate` | ADMINISTRATOR | audited |
| PATCH | `/admin/warehouses/{id}/managers` | ADMINISTRATOR | |
| GET | `/warehouses` | bearer, non-CUSTOMER | a manager sees only their own assignments |
| GET | `/warehouses/{id}` | bearer, non-CUSTOMER | manager must be assigned |
| GET | `/warehouses/{id}/inventory` | bearer, non-CUSTOMER | `direction=incoming\|outgoing` |
| GET | `/warehouses/{id}/stats` | bearer, non-CUSTOMER | |
| POST | `/warehouses/{id}/shipments/{shipmentId}/arrival` | bearer, non-CUSTOMER | optimistic-concurrency version check |
| POST | `/warehouses/{id}/shipments/{shipmentId}/departure` | bearer, non-CUSTOMER | optimistic-concurrency version check |

## Delivery

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/shipments/{id}/assign` | bearer | assign a delivery agent |
| POST | `/shipments/{id}/reassign` | bearer | |
| GET | `/shipments/{id}/assignments` | bearer | |
| POST | `/shipments/{id}/pickup` | bearer | |
| POST | `/shipments/{id}/delivery-attempts` | bearer | records a delivery attempt (`DELIVERED`/`FAILED`) |
| GET | `/delivery/agents/{agentId}/assignments` | bearer | |
| GET | `/delivery/agents/{agentId}/daily` | bearer | |
| GET | `/delivery/agents/{agentId}/stats` | bearer | per-agent statistics — see also `/admin/delivery/agents/{id}/performance` for the unchecked admin view |
| GET | `/delivery/me/assignments` | bearer, DELIVERY_AGENT | own assignments |
| GET | `/delivery/me/daily` | bearer, DELIVERY_AGENT | |
| GET | `/delivery/me/stats` | bearer, DELIVERY_AGENT | |

## Tracking

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/tracking/{trackingNumber}` | none | public; rate-limited by IP (`publicTracking` bucket); status/location only, no sender/recipient PII |
| GET | `/tracking/{id}/history` | bearer | full history, ownership-checked |
| GET | `/tracking/{id}/location` | bearer | |
| POST | `/tracking/{id}/location` | bearer | assigned agent only |

## Notifications

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/notifications` | bearer | own notifications only, paginated |
| GET | `/notifications/unread-count` | bearer | |
| PATCH | `/notifications/{id}/read` | bearer | no-op if the notification belongs to someone else |

## Analytics

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/analytics/overview` | ADMINISTRATOR | platform-wide; also reused directly by `/admin/dashboard` |
| GET | `/analytics/warehouses/{id}` | checked in `AnalyticsService` | |
| GET | `/analytics/agents/{id}` | checked in `AnalyticsService` | |

## Administration (Phase 9 — all `ADMINISTRATOR`-only)

New this phase. Deliberately thin wrappers — every mutation is delegated to the Phase 3–8
service that already owns that invariant (see `docs/architecture.md`); this layer adds only
read-side aggregation, platform-wide (unscoped) search, and the audit-log query surface.

| Method | Path | Notes |
|---|---|---|
| GET | `/admin/dashboard` | totals/breakdowns for users, shipments, warehouses, delivery agents, notifications, recent audit activity |
| GET | `/admin/users/{id}/profile` | same as `/admin/users/{id}`, exposed under the admin namespace too |
| GET | `/admin/shipments` | unscoped search: `status`, `priority`, `warehouseId`, `deliveryAgentId`, `query`, `createdFrom`, `createdTo`, `page`, `pageSize` |
| GET | `/admin/shipments/{id}` | no ownership check — an administrator may view any shipment |
| GET | `/admin/delivery/failed` | platform-wide failed delivery attempts, paginated |
| GET | `/admin/delivery/agents/{id}/performance` | any agent's statistics, no self/assignment check |
| GET | `/admin/audit-logs` | filter by `actorUserId`, `targetType`, `targetId`, `action`; paginated, newest first |

Every audit-logged mutation above (user create/activate/deactivate/role-change, warehouse
activate/deactivate) writes an `AuditLog` row via the mutating service itself (`UserService`/
`WarehouseService`), never from a route handler directly — see `docs/security.md` for why that
matters (it's the invariant that keeps secrets out of the audit log).
