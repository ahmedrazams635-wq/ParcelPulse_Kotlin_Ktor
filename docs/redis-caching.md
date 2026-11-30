# Redis: Caching & Rate Limiting

Both optional (`REDIS_ENABLED=false` by default). Disabled means: no shipment caching (every
read goes to Mongo) and no rate limiting (every request allowed) — nothing else changes.

## Shipment cache (`cache/ShipmentCache.kt`)

Read-through cache for the two hot read paths: by shipment id and by tracking number. Caches
the serialized `Shipment` JSON only — **nothing role- or viewer-specific is ever stored**, so a
cache hit is exactly as safe to return as a fresh Mongo read: `ShipmentService` still runs its
normal `assertCanView` authorization check *after* the cache returns a value, hit or miss.
Caching can never widen who is allowed to see a shipment (see `docs/security.md` §5).

- **Put:** after every successful shipment write, under both keys (`shipment:id:{id}` and
  `shipment:tracking:{trackingNumber}`), with `shipmentCacheTtlSeconds` (default 60s).
- **Invalidate:** called by the same write path, so a cache entry never outlives the write that
  made it stale by more than the time between the two calls.
- **Outage behavior:** every operation is wrapped (`guarded`) so a Redis exception degrades to
  "always miss" / "invalidation silently skipped," logged once per process, never thrown up to
  the caller. A miss always falls through to Mongo — Redis being down can make reads slower,
  never wrong. This fail-open behavior is intentional for a cache (see `docs/security.md` §5):
  losing a performance optimization should never block a request.

## Rate limiter (`ratelimit/RateLimiter.kt`)

Fixed-window counter: `INCR` the key `rl:{bucket}:{identifier}`, `EXPIRE` it to the bucket's
window on the first increment, allow if the resulting count is `≤ limit`. Simpler than a sliding
window or token bucket — adequate for this project's brute-force/enumeration-throttling goal,
not strict traffic shaping.

`identifier` is the caller's choice per bucket: the remote IP for anonymous endpoints (`login`,
`passwordResetRequest`, `publicTracking`), the authenticated user id for everything else — so
users sharing an IP (an office, a NAT gateway) don't share each other's authenticated-request
budget.

### Buckets

| Bucket | Default limit | Window | `failClosed` default |
|---|---|---|---|
| `login` | 10 | 300s | **true** |
| `passwordResetRequest` | 5 | 900s | **true** |
| `publicTracking` | 30 | 60s | false |
| `shipmentCreate` | 20 | 60s | false |
| `sensitive` | 20 | 60s | false |

### Redis-outage policy — per-bucket, configurable (the Phase 10 fix)

Every bucket used to fail open unconditionally: if Redis is unreachable, the request was always
allowed. That is fine for a cache but was judged wrong for `login`/`passwordResetRequest`
specifically — those endpoints exist to blunt credential stuffing and account enumeration, so
silently losing that protection for an entire outage window (with only a once-per-process log
line to notice it) was the actual security gap Phase 10 was asked to look for.

`RateLimitBucketSettings.failClosed: Boolean` now controls, per bucket, what `tryAcquire` returns
on a Redis exception: `!failClosed`. Defaults are set in `AppConfig.RateLimitSettings` (table
above) and are overridable per-environment via `application.conf`
(`rateLimit.<bucket>.failClosed`) or the `RATE_LIMIT_<BUCKET>_FAIL_CLOSED` env vars (see
`.env.example`). Full rationale and the alternatives considered: `docs/security.md` §5.

```kotlin
suspend fun tryAcquire(bucket: String, identifier: String, settings: RateLimitBucketSettings): Boolean =
    try {
        // INCR + conditional EXPIRE, compare against settings.limit
    } catch (e: Exception) {
        logOnceWithPolicy(bucket, settings.failClosed)
        !settings.failClosed   // false → deny (fail closed); true (old universal default) → allow
    }
```

### Test coverage

`RateLimiterTest.kt` (Docker-gated, Testcontainers Redis): per-identifier limits, independent
per-bucket budgets, and — new this phase — a case that starts a real Redis, succeeds once, stops
the container, and asserts a `failClosed = true` bucket now denies the next call where it
previously would have allowed it. Like every Testcontainers case in this project, **written but
not executed** in this sandbox (no Docker here) — see `docs/testing.md`.

## Setup

See `docs/setup-guide.md` and `docker-compose.yml` (`redis:7-alpine`). `REDIS_URL`,
`REDIS_SHIPMENT_CACHE_TTL_SECONDS`, and the rate-limit env vars above are all configured via
`.env.example`.
