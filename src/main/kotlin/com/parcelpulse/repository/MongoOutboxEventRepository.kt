package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.OutboxEvent
import kotlinx.coroutines.flow.toList

class MongoOutboxEventRepository(database: MongoDatabase) : OutboxEventRepository {

    private val collection = database.getCollection<OutboxEvent>("outbox_events")

    override suspend fun insert(event: OutboxEvent): OutboxEvent {
        collection.insertOne(event)
        return event
    }

    override suspend fun findUnpublished(limit: Int): List<OutboxEvent> =
        collection.find(Filters.eq("publishedAtEpochMillis", null))
            .sort(Sorts.ascending("createdAtEpochMillis"))
            .limit(limit)
            .toList()

    override suspend fun markPublished(id: String, publishedAtEpochMillis: Long): Boolean {
        val result = collection.updateOne(Filters.eq("_id", id), Updates.set("publishedAtEpochMillis", publishedAtEpochMillis))
        return result.modifiedCount > 0
    }

    override suspend fun incrementAttempts(id: String): Boolean {
        val result = collection.updateOne(Filters.eq("_id", id), Updates.inc("publishAttempts", 1))
        return result.modifiedCount > 0
    }
}
