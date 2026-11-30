package com.parcelpulse.cache

import com.parcelpulse.config.RedisSettings
import io.lettuce.core.RedisClient
import io.lettuce.core.api.StatefulRedisConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Read-through cache for the two hot shipment read paths: by id and by tracking number (the
 * public tracking lookup hits the latter on every call). Caches the raw serialized [Shipment]
 * JSON only — nothing role- or viewer-specific is ever stored here, so a cache hit is exactly as
 * safe to return as a fresh Mongo read: [com.parcelpulse.service.ShipmentService] still runs its
 * normal `assertCanView` authorization check *after* the cache (hit or miss) returns the
 * shipment, same as it always did. Caching can never widen who is allowed to see a shipment.
 *
 * Every operation is wrapped so a Redis outage degrades to "always a cache miss" / "invalidation
 * silently skipped" rather than failing the request — see [guarded]. A miss always falls back to
 * Mongo, so Redis being down can make reads slower, never wrong.
 */
class ShipmentCache(settings: RedisSettings) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(ShipmentCache::class.java)
    private val ttlSeconds = settings.shipmentCacheTtlSeconds
    private val loggedFailureOnce = AtomicBoolean(false)

    private val client: RedisClient = RedisClient.create(settings.url)
    private val connection: StatefulRedisConnection<String, String> = client.connect()

    private fun idKey(shipmentId: String) = "shipment:id:$shipmentId"
    private fun trackingKey(trackingNumber: String) = "shipment:tracking:$trackingNumber"

    suspend fun getById(shipmentId: String): String? = guarded { connection.sync().get(idKey(shipmentId)) }

    suspend fun getByTrackingNumber(trackingNumber: String): String? =
        guarded { connection.sync().get(trackingKey(trackingNumber)) }

    suspend fun put(shipmentId: String, trackingNumber: String, json: String) {
        guarded {
            connection.sync().setex(idKey(shipmentId), ttlSeconds, json)
            connection.sync().setex(trackingKey(trackingNumber), ttlSeconds, json)
        }
    }

    /** Called by [com.parcelpulse.service.ShipmentService] after every successful shipment write. */
    suspend fun invalidate(shipmentId: String, trackingNumber: String) {
        guarded { connection.sync().del(idKey(shipmentId), trackingKey(trackingNumber)) }
    }

    private suspend fun <T> guarded(block: () -> T): T? = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: Exception) {
            if (loggedFailureOnce.compareAndSet(false, true)) {
                logger.warn("Redis shipment cache unavailable, falling back to MongoDB for every read: {}", e.message)
            }
            null
        }
    }

    override fun close() {
        runCatching { connection.close() }
        runCatching { client.shutdown() }
    }
}
