package com.parcelpulse.kafka

import com.parcelpulse.config.KafkaSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerConfig
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import org.apache.kafka.common.serialization.StringSerializer
import org.slf4j.LoggerFactory
import java.util.Properties
import java.util.concurrent.TimeUnit

/**
 * Thin coroutine wrapper around the plain Java [KafkaProducer]. One instance for the whole
 * process (created once in `Application.module()`, closed on [ApplicationStopped]).
 *
 * `enable.idempotence=true` + `acks=all` make a single producer-side retry safe (no duplicate
 * delivery from a retried *send*); it does not, by itself, make redelivery across a *restart*
 * safe — that's what the outbox ([OutboxEvent]) and the consumer-side dedupe
 * ([com.parcelpulse.domain.model.ProcessedKafkaEvent]) are for.
 */
class KafkaProducerService(settings: KafkaSettings) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(KafkaProducerService::class.java)

    private val producer: KafkaProducer<String, String> = KafkaProducer(
        Properties().apply {
            put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, settings.bootstrapServers)
            put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
            put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
            put(ProducerConfig.ACKS_CONFIG, "all")
            put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true)
            put(ProducerConfig.RETRIES_CONFIG, 3)
            put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10_000)
            put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 5_000)
        },
    )

    private val topic = settings.topic

    /** Keyed by shipmentId so every event for one shipment is strictly ordered within its partition. */
    suspend fun send(key: String, value: String): RecordMetadata = withContext(Dispatchers.IO) {
        producer.send(ProducerRecord(topic, key, value)).get(10, TimeUnit.SECONDS)
    }

    override fun close() {
        try {
            producer.close(java.time.Duration.ofSeconds(5))
        } catch (e: Exception) {
            logger.warn("Error closing Kafka producer: {}", e.message)
        }
    }
}
