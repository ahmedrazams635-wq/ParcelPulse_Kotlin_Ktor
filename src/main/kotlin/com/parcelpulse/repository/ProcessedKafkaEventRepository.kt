package com.parcelpulse.repository

interface ProcessedKafkaEventRepository {
    /**
     * Attempts to claim [eventId] as processed. Returns `true` the first time (the caller should
     * go on to apply the event's side effects), `false` if it was already claimed — a redelivery
     * — in which case the caller must skip the side effects (but still commit the Kafka offset).
     */
    suspend fun tryMarkProcessed(eventId: String): Boolean
}
