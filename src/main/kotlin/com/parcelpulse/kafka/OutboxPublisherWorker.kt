package com.parcelpulse.kafka

import com.parcelpulse.config.KafkaSettings
import com.parcelpulse.repository.OutboxEventRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

/**
 * Polls `outbox_events` for rows not yet published and republishes them, one batch at a time, on
 * a fixed interval. This is the "separate consumer... can react to them" half of the
 * at-least-once delivery story described in [com.parcelpulse.domain.model.OutboxEvent]: a crash
 * right after the Mongo insert and before this worker's next poll just means the event sits in
 * Mongo a little longer, not that it's lost.
 *
 * A send failure for one event (broker unreachable, timeout, ...) only increments that event's
 * attempt counter and logs a warning — it is retried on the next poll along with everything
 * else, rather than blocking the whole batch or crashing the worker loop.
 */
class OutboxPublisherWorker(
    private val outboxEventRepository: OutboxEventRepository,
    private val producer: KafkaProducerService,
    private val settings: KafkaSettings,
) {
    private val logger = LoggerFactory.getLogger(OutboxPublisherWorker::class.java)
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job = scope.launch {
            while (isActive) {
                runCatching { publishBatch() }.onFailure {
                    logger.error("Outbox publisher batch failed: {}", it.message, it)
                }
                delay(settings.outboxPollIntervalMillis)
            }
        }
        logger.info("Outbox publisher worker started (pollIntervalMs={}).", settings.outboxPollIntervalMillis)
    }

    private suspend fun publishBatch() {
        val unpublished = outboxEventRepository.findUnpublished(settings.outboxBatchSize)
        for (event in unpublished) {
            try {
                producer.send(key = event.shipmentId, value = event.payloadJson)
                outboxEventRepository.markPublished(event.id, System.currentTimeMillis())
            } catch (e: Exception) {
                outboxEventRepository.incrementAttempts(event.id)
                logger.warn("Failed to publish outbox event {} (attempt will be retried): {}", event.id, e.message)
            }
        }
    }

    fun stop() {
        job?.cancel()
        logger.info("Outbox publisher worker stopped.")
    }
}
