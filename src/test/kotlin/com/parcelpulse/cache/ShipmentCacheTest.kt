package com.parcelpulse.cache

import com.parcelpulse.config.RedisSettings
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerClientFactory

/**
 * Same Docker-availability caveat as [com.parcelpulse.ratelimit.RateLimiterTest] — gated with
 * [DockerClientFactory.isDockerAvailable] since this sandbox has no reachable Docker daemon
 * (see PROJECT_STATUS.md "Known limitations"). Written and believed correct; not actually run
 * here.
 */
class ShipmentCacheTest : StringSpec({

    "put/getById/getByTrackingNumber round-trip the same JSON, and invalidate clears both keys".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        try {
            val cache = ShipmentCache(RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}"))
            try {
                cache.getById("shipment-1").shouldBeNull()

                cache.put("shipment-1", "PP-0001", """{"id":"shipment-1"}""")
                cache.getById("shipment-1") shouldBe """{"id":"shipment-1"}"""
                cache.getByTrackingNumber("PP-0001") shouldBe """{"id":"shipment-1"}"""

                cache.invalidate("shipment-1", "PP-0001")
                cache.getById("shipment-1").shouldBeNull()
                cache.getByTrackingNumber("PP-0001").shouldBeNull()
            } finally {
                cache.close()
            }
        } finally {
            redis.stop()
        }
    }

    "a cache entry expires after its configured TTL".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        try {
            val cache = ShipmentCache(
                RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}", shipmentCacheTtlSeconds = 1),
            )
            try {
                cache.put("shipment-1", "PP-0001", """{"id":"shipment-1"}""")
                cache.getById("shipment-1") shouldBe """{"id":"shipment-1"}"""
                Thread.sleep(1_500)
                cache.getById("shipment-1").shouldBeNull()
            } finally {
                cache.close()
            }
        } finally {
            redis.stop()
        }
    }

    "a read against a dead Redis connection returns null (cache miss) instead of throwing".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        val cache = ShipmentCache(RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}"))
        try {
            cache.put("shipment-1", "PP-0001", """{"id":"shipment-1"}""")
            redis.stop()

            // Falls back to "miss" rather than propagating a Redis connection exception — the
            // caller (ShipmentService) always has Mongo as the real source of truth to fall back to.
            cache.getById("shipment-1").shouldBeNull()
        } finally {
            cache.close()
        }
    }
})
