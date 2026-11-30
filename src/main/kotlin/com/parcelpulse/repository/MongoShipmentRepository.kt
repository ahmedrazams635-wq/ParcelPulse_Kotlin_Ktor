package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.Shipment
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.bson.conversions.Bson

class MongoShipmentRepository(database: MongoDatabase) : ShipmentRepository {

    private val collection = database.getCollection<Shipment>("shipments")

    override suspend fun insert(shipment: Shipment): Shipment {
        collection.insertOne(shipment)
        return shipment
    }

    override suspend fun findById(id: String): Shipment? =
        collection.find(Filters.eq("_id", id)).firstOrNull()

    override suspend fun findByTrackingNumber(trackingNumber: String): Shipment? =
        collection.find(Filters.eq("trackingNumber", trackingNumber)).firstOrNull()

    override suspend fun existsByTrackingNumber(trackingNumber: String): Boolean =
        findByTrackingNumber(trackingNumber) != null

    override suspend fun replaceWithVersionCheck(updated: Shipment, expectedVersion: Long): Shipment? {
        val filter = Filters.and(Filters.eq("_id", updated.id), Filters.eq("version", expectedVersion))
        val toSave = updated.copy(version = expectedVersion + 1)
        val result = collection.replaceOne(filter, toSave)
        return if (result.modifiedCount > 0) toSave else null
    }

    override suspend fun search(filter: ShipmentSearchFilter, page: Int, pageSize: Int): ShipmentSearchResult {
        val filters = mutableListOf<Bson>()

        filter.customerId?.let { filters += Filters.eq("customerId", it) }
        filter.warehouseId?.let { filters += Filters.eq("currentWarehouseId", it) }
        filter.deliveryAgentId?.let { filters += Filters.eq("assignedDeliveryAgentId", it) }
        filter.status?.let { filters += Filters.eq("status", it.name) }
        filter.priority?.let { filters += Filters.eq("priority", it.name) }
        if (!filter.query.isNullOrBlank()) {
            // Regex.escape neutralizes any regex metacharacters in user input, same reasoning
            // as MongoUserRepository.search.
            val escaped = Regex.escape(filter.query.trim())
            filters += Filters.or(
                Filters.regex("trackingNumber", escaped, "i"),
                Filters.regex("packageDescription", escaped, "i"),
            )
        }
        filter.createdFromEpochMillis?.let { filters += Filters.gte("createdAtEpochMillis", it) }
        filter.createdToEpochMillis?.let { filters += Filters.lte("createdAtEpochMillis", it) }

        val mongoFilter: Bson = if (filters.isEmpty()) Filters.empty() else Filters.and(filters)

        val totalCount = collection.countDocuments(mongoFilter)
        val shipments = collection.find(mongoFilter)
            .sort(Sorts.descending("createdAtEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()

        return ShipmentSearchResult(shipments = shipments, totalCount = totalCount)
    }
}
