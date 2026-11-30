package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.WarehouseEventType
import com.parcelpulse.domain.model.WarehouseShipmentRecord
import kotlinx.coroutines.flow.toList
import org.bson.conversions.Bson

class MongoWarehouseShipmentRecordRepository(database: MongoDatabase) : WarehouseShipmentRecordRepository {

    private val collection = database.getCollection<WarehouseShipmentRecord>("warehouse_shipment_records")

    override suspend fun insert(record: WarehouseShipmentRecord): WarehouseShipmentRecord {
        collection.insertOne(record)
        return record
    }

    override suspend fun findByShipmentId(shipmentId: String): List<WarehouseShipmentRecord> =
        collection.find(Filters.eq("shipmentId", shipmentId))
            .sort(Sorts.ascending("atEpochMillis"))
            .toList()

    override suspend fun findByWarehouseId(
        warehouseId: String,
        eventType: WarehouseEventType?,
        page: Int,
        pageSize: Int,
    ): List<WarehouseShipmentRecord> {
        val filters = mutableListOf<Bson>(Filters.eq("warehouseId", warehouseId))
        eventType?.let { filters += Filters.eq("eventType", it.name) }

        return collection.find(Filters.and(filters))
            .sort(Sorts.descending("atEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()
    }

    override suspend fun countByWarehouseId(warehouseId: String, eventType: WarehouseEventType): Long =
        collection.countDocuments(
            Filters.and(Filters.eq("warehouseId", warehouseId), Filters.eq("eventType", eventType.name)),
        )
}
