package com.parcelpulse.repository

import com.mongodb.MongoWriteException
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.ProcessedKafkaEvent

/**
 * Idempotency relies entirely on the unique `_id` (= the source event id) rejecting a second
 * insert — see [ProcessedKafkaEvent] and [com.parcelpulse.kafka.ShipmentEventConsumer].
 */
class MongoProcessedKafkaEventRepository(database: MongoDatabase) : ProcessedKafkaEventRepository {

    private val collection = database.getCollection<ProcessedKafkaEvent>("processed_kafka_events")

    override suspend fun tryMarkProcessed(eventId: String): Boolean = try {
        collection.insertOne(ProcessedKafkaEvent(id = eventId, processedAtEpochMillis = System.currentTimeMillis()))
        true
    } catch (e: MongoWriteException) {
        if (e.error.code == 11000) false else throw e
    }
}
