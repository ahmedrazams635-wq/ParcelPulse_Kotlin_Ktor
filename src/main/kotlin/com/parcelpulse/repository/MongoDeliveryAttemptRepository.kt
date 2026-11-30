package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome
import kotlinx.coroutines.flow.toList

class MongoDeliveryAttemptRepository(database: MongoDatabase) : DeliveryAttemptRepository {

    private val collection = database.getCollection<DeliveryAttempt>("delivery_attempts")

    override suspend fun insert(attempt: DeliveryAttempt): DeliveryAttempt {
        collection.insertOne(attempt)
        return attempt
    }

    override suspend fun findByShipmentId(shipmentId: String): List<DeliveryAttempt> =
        collection.find(Filters.eq("shipmentId", shipmentId))
            .sort(Sorts.ascending("attemptedAtEpochMillis"))
            .toList()

    override suspend fun findByAgentId(agentId: String, page: Int, pageSize: Int): List<DeliveryAttempt> =
        collection.find(Filters.eq("deliveryAgentId", agentId))
            .sort(Sorts.descending("attemptedAtEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()

    override suspend fun countByAgentAndOutcome(agentId: String, outcome: DeliveryOutcome): Long =
        collection.countDocuments(Filters.and(Filters.eq("deliveryAgentId", agentId), Filters.eq("outcome", outcome.name)))

    override suspend fun countAllByOutcome(outcome: DeliveryOutcome): Long =
        collection.countDocuments(Filters.eq("outcome", outcome.name))

    override suspend fun findAllByOutcome(outcome: DeliveryOutcome, page: Int, pageSize: Int): List<DeliveryAttempt> =
        collection.find(Filters.eq("outcome", outcome.name))
            .sort(Sorts.descending("attemptedAtEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()
}
