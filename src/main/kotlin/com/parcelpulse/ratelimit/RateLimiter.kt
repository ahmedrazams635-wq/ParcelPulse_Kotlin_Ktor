package com.parcelpulse.ratelimit

import com.parcelpulse.config.RateLimitBucketSettings
import com.parcelpulse.config.RedisSettings
import io.lettuce.core.RedisClient
import io.lettuce.core.api.StatefulRedisConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fixed-window counter backed by Redis `INCR` + `EXPIRE`. Simpler than a sliding window or token
 * bucket, and good enough for the brute-force/enumeration protection this project needs — the
 * brief does not call for strict traffic shaping.
 *
 * Key shape: `rl:{bucket}:{identifier}`. [identifier] is the caller's choice per bucket (see
 * call sites in the route files): the remote IP for anonymous endpoints (login, password-reset
 * request, public tracking), the authenticated user id for everything else — which is what keeps
 * users sharing an IP (an office, a NAT gateway) from sharing each other's authenticated-request
 * budget (see the Phase 8 brief's explicit requirement on this).
 *
 * ## Failure policy — configurable per bucket (see docs/security.md §5)
 * If Redis is unavailable or disabled, the outcome depends on [RateLimitBucketSettings.failClosed]
 * for the bucket being checked, not a single global policy:
 * - fail OPEN (`failClosed = false`, the default): the request is allowed through, as if
 *   unlimited. Availability wins. Used for `publicTracking`, `shipmentCreate`, and `sensitive` —
 *   buckets where an outage-triggered lockout would be worse than temporarily losing throttling.
 * - fail CLOSED (`failClosed = true`): the request is rejected. Safety wins, at the cost of
 *   availability. Used for `login` and `passwordResetRequest` — the two buckets that exist
 *   specifically to blunt credential-stuffing and brute-force/enumeration attacks, where losing
 *   enforcement during a Redis outage is the actual exposure, not a side effect of one.
 * A warning is logged once per process per outcome (open vs. closed) so an operator can tell which
 * behavior is in effect without guessing from request volume alone.
 */
class RateLimiter(redisSettings: RedisSettings) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(RateLimiter::class.java)
    private val loggedOpenOnce = AtomicBoolean(false)
    private val loggedClosedOnce = AtomicBoolean(false)

    private val client: RedisClient = RedisClient.create(redisSettings.url)
    private val connection: StatefulRedisConnection<String, String> = client.connect()

    /** @return `true` if the call is allowed, `false` if [bucket]/[identifier] is over its limit. */
    suspend fun tryAcquire(bucket: String, identifier: String, settings: RateLimitBucketSettings): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val key = "rl:$bucket:$identifier"
                val commands = connection.sync()
                val count = commands.incr(key)
                if (count == 1L) {
                    commands.expire(key, Duration.ofSeconds(settings.windowSeconds))
                }
                count <= settings.limit
            } catch (e: Exception) {
                val allow = !settings.failClosed
                val loggedOnce = if (allow) loggedOpenOnce else loggedClosedOnce
                if (loggedOnce.compareAndSet(false, true)) {
                    logger.warn(
                        "Redis unavailable for rate-limit bucket '{}' — failing {} ({}): {}",
                        bucket,
                        if (allow) "OPEN (allowing requests)" else "CLOSED (rejecting requests)",
                        if (allow) "failClosed=false" else "failClosed=true",
                        e.message,
                    )
                }
                allow
            }
        }

    override fun close() {
        runCatching { connection.close() }
        runCatching { client.shutdown() }
    }
}

// No separate "NoRateLimiter" no-op object: every call site (AuthRoutes, ShipmentRoutes,
// TrackingRoutes) already takes `rateLimiter: RateLimiter?` and does
// `rateLimiter?.tryAcquire(...) ?: true`, so `null` itself is the no-op case. Keeping a second,
// unused way to express "no limiting" would be dead code.
