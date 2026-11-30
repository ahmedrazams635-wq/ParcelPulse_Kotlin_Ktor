package com.parcelpulse.repository

import com.parcelpulse.domain.model.OutboxEvent

interface OutboxEventRepository {
    suspend fun insert(event: OutboxEvent): OutboxEvent

    /** Oldest-first batch of events not yet published, for [com.parcelpulse.kafka.OutboxPublisherWorker]. */
    suspend fun findUnpublished(limit: Int): List<OutboxEvent>

    suspend fun markPublished(id: String, publishedAtEpochMillis: Long): Boolean

    suspend fun incrementAttempts(id: String): Boolean
}
