package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.DeliveryAssignment
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.bson.conversions.Bson

class MongoDeliveryAssignmentRepository(database: MongoDatabase) : DeliveryAssignmentRepository {

    private val collection = database.getCollection<DeliveryAssignment>("delivery_assignments")

    override suspend fun insert(assignment: DeliveryAssignment): DeliveryAssignment {
        collection.insertOne(assignment)
        return assignment
    }

    override suspend fun findActiveByShipmentId(shipmentId: String): DeliveryAssignment? =
        collection.find(Filters.and(Filters.eq("shipmentId", shipmentId), Filters.eq("active", true))).firstOrNull()

    override suspend fun findByShipmentId(shipmentId: String): List<DeliveryAssignment> =
        collection.find(Filters.eq("shipmentId", shipmentId))
            .sort(Sorts.ascending("assignedAtEpochMillis"))
            .toList()

    override suspend fun findByAgentId(agentId: String, activeOnly: Boolean, page: Int, pageSize: Int): List<DeliveryAssignment> {
        val filters = mutableListOf<Bson>(Filters.eq("deliveryAgentId", agentId))
        if (activeOnly) filters += Filters.eq("active", true)

        return collection.find(Filters.and(filters))
            .sort(Sorts.descending("assignedAtEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()
    }

    override suspend fun deactivate(id: String, unassignedAtEpochMillis: Long): Boolean {
        val result = collection.updateOne(
            Filters.eq("_id", id),
            Updates.combine(Updates.set("active", false), Updates.set("unassignedAtEpochMillis", unassignedAtEpochMillis)),
        )
        return result.modifiedCount > 0
    }

    override suspend fun countActiveByAgentId(agentId: String): Long =
        collection.countDocuments(Filters.and(Filters.eq("deliveryAgentId", agentId), Filters.eq("active", true)))
}
