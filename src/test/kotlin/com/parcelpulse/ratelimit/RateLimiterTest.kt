package com.parcelpulse.ratelimit

import com.parcelpulse.config.RateLimitBucketSettings
import com.parcelpulse.config.RedisSettings
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerClientFactory

/**
 * [RateLimiter] talks to a real Redis — there is no fake/in-memory implementation of it,
 * deliberately (see RateLimiter.kt's own doc comment: the fixed-window `INCR`+`EXPIRE` behaviour
 * is exactly what's under test, and faking it would just re-assert the implementation against
 * itself). This test spins up a disposable Redis container via Testcontainers.
 *
 * **This requires a working Docker daemon.** This sandbox's Docker CLI has no daemon reachable
 * (`docker info` fails with "no such file or directory" on the socket — see PROJECT_STATUS.md
 * "Known limitations"), so this test is written and believed correct but has **not actually been
 * run** here. [DockerClientFactory.isDockerAvailable] guards every test so it skips cleanly
 * (rather than hanging or failing with a confusing Testcontainers stack trace) in any
 * environment — this one included — where Docker genuinely isn't reachable.
 */
class RateLimiterTest : StringSpec({

    "tryAcquire allows requests within the limit and blocks once the limit is exceeded".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        try {
            val settings = RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}")
            val limiter = RateLimiter(settings)
            try {
                val bucket = RateLimitBucketSettings(limit = 3, windowSeconds = 60)

                limiter.tryAcquire("test-bucket", "caller-1", bucket).shouldBeTrue()
                limiter.tryAcquire("test-bucket", "caller-1", bucket).shouldBeTrue()
                limiter.tryAcquire("test-bucket", "caller-1", bucket).shouldBeTrue()
                // 4th call within the window exceeds the limit of 3.
                limiter.tryAcquire("test-bucket", "caller-1", bucket).shouldBeFalse()

                // A different identifier has its own independent budget.
                limiter.tryAcquire("test-bucket", "caller-2", bucket).shouldBeTrue()
            } finally {
                limiter.close()
            }
        } finally {
            redis.stop()
        }
    }

    "different buckets for the same identifier do not share a budget".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        try {
            val settings = RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}")
            val limiter = RateLimiter(settings)
            try {
                val tightBucket = RateLimitBucketSettings(limit = 1, windowSeconds = 60)

                limiter.tryAcquire("login", "1.2.3.4", tightBucket).shouldBeTrue()
                limiter.tryAcquire("login", "1.2.3.4", tightBucket).shouldBeFalse()
                // Same identifier, different bucket name -> separate key, separate budget.
                limiter.tryAcquire("public-tracking", "1.2.3.4", tightBucket).shouldBeTrue()
            } finally {
                limiter.close()
            }
        } finally {
            redis.stop()
        }
    }

    "tryAcquire fails open once a live connection stops answering".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        val settings = RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}")
        val limiter = RateLimiter(settings)
        try {
            val bucket = RateLimitBucketSettings(limit = 1, windowSeconds = 60)
            limiter.tryAcquire("bucket", "caller", bucket).shouldBeTrue()

            // Kill Redis out from under an already-connected RateLimiter — this is the actual
            // runtime failure RateLimiter.tryAcquire's try/catch is documented to handle, as
            // opposed to the connect()-time failure Application.module() guards with runCatching.
            redis.stop()

            // Fails open (allowed) rather than throwing — see RateLimiter.kt's own doc comment
            // on why availability wins over strict enforcement here.
            limiter.tryAcquire("bucket", "caller", bucket).shouldBeTrue()
        } finally {
            limiter.close()
        }
    }

    // Phase 10 fix: the fail-open behavior above is the default (failClosed = false), but
    // login/passwordResetRequest now ship with failClosed = true in application.conf (see
    // AppConfig.kt / RateLimiter.kt docs and docs/security.md). This verifies the other half of
    // that policy actually denies instead of allowing once Redis is unreachable.
    "tryAcquire fails closed once a live connection stops answering, when the bucket is configured failClosed".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val redis = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        redis.start()
        val settings = RedisSettings(enabled = true, url = "redis://${redis.host}:${redis.getMappedPort(6379)}")
        val limiter = RateLimiter(settings)
        try {
            val bucket = RateLimitBucketSettings(limit = 1, windowSeconds = 60, failClosed = true)
            limiter.tryAcquire("login", "caller", bucket).shouldBeTrue()

            redis.stop()

            // Denied (fails closed) rather than allowed — the opposite of the fail-open case above,
            // because this bucket was constructed with failClosed = true.
            limiter.tryAcquire("login", "caller", bucket).shouldBeFalse()
        } finally {
            limiter.close()
        }
    }
})
