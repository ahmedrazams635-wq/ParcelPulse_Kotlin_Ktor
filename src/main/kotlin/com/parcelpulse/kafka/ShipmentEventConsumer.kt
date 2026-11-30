package com.parcelpulse.kafka

import com.parcelpulse.config.KafkaSettings
import com.parcelpulse.repository.ProcessedKafkaEventRepository
import com.parcelpulse.service.NotificationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.errors.WakeupException
import org.apache.kafka.common.serialization.StringDeserializer
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.Properties

/**
 * Subscribes to [KafkaSettings.topic] and turns each event into notifications via
 * [NotificationService.createFromEvent]. Runs its poll loop on a dedicated thread (the Java
 * [KafkaConsumer] is not thread-safe and blocks on [KafkaConsumer.poll], so it cannot share a
 * coroutine dispatcher the way the rest of this app's I/O does) wrapped so [stop] can interrupt
 * it cleanly via [KafkaConsumer.wakeup].
 *
 * Idempotency/retry strategy: `enable.auto.commit=false` + a manual [KafkaConsumer.commitSync]
 * only *after* every record in a poll batch has been durably handled. If the process dies
 * mid-batch, the next consumer to take over the partition re-reads from the last committed
 * offset — i.e. it may reprocess records that were already handled. [ProcessedKafkaEventRepository]
 * is exactly what absorbs that: [com.parcelpulse.domain.model.ProcessedKafkaEvent]'s unique `_id`
 * makes a repeat `tryMarkProcessed` call for the same event id a no-op.
 */
class ShipmentEventConsumer(
    private val settings: KafkaSettings,
    private val processedEventRepository: ProcessedKafkaEventRepository,
    private val notificationService: NotificationService,
) {
    private val logger = LoggerFactory.getLogger(ShipmentEventConsumer::class.java)
    private val json = Json { ignoreUnknownKeys = true }

    private val consumer: KafkaConsumer<String, String> = KafkaConsumer(
        Properties().apply {
            put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, settings.bootstrapServers)
            put(ConsumerConfig.GROUP_ID_CONFIG, settings.consumerGroupId)
            put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java.name)
            put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java.name)
            put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false)
            put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
            put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 50)
        },
    )

    private var job: Job? = null

    /**
     * Launched on [kotlinx.coroutines.Dispatchers.IO] (blocking-friendly) rather than the
     * default dispatcher, since [KafkaConsumer.poll] blocks the calling thread.
     */
    fun start(scope: CoroutineScope) {
        consumer.subscribe(listOf(settings.topic))
        job = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                while (true) {
                    val records = consumer.poll(Duration.ofSeconds(1))
                    for (record in records) {
                        handle(record.key(), record.value())
                    }
                    if (!records.isEmpty) {
                        consumer.commitSync()
                    }
                }
            } catch (e: WakeupException) {
                logger.info("Shipment event consumer woken up for shutdown.")
            } catch (e: Exception) {
                logger.error("Shipment event consumer loop failed: {}", e.message, e)
            } finally {
                runCatching { consumer.close(Duration.ofSeconds(5)) }
            }
        }
        logger.info("Shipment event consumer started (topic={}, group={}).", settings.topic, settings.consumerGroupId)
    }

    private suspend fun handle(key: String?, value: String?) {
        if (value == null) return
        val payload = try {
            json.decodeFromString(ShipmentEventPayload.serializer(), value)
        } catch (e: Exception) {
            logger.error("Could not parse shipment event (key={}): {}", key, e.message)
            return
        }

        val isNew = processedEventRepository.tryMarkProcessed(payload.eventId)
        if (!isNew) {
            logger.debug("Skipping already-processed event {}", payload.eventId)
            return
        }

        try {
            notificationService.createFromEvent(payload)
        } catch (e: Exception) {
            // The event is already marked processed, so a failure here does not get retried by
            // redelivery — acceptable for a notification side-effect (see NotificationService doc);
            // logged loudly so it's visible, not silently dropped.
            logger.error("Failed to create notifications for event {}: {}", payload.eventId, e.message, e)
        }
    }

    fun stop() {
        consumer.wakeup()
        job?.cancel()
        logger.info("Shipment event consumer stop requested.")
    }
}
