package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.LocationUpdate
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList

class MongoLocationUpdateRepository(database: MongoDatabase) : LocationUpdateRepository {

    private val collection = database.getCollection<LocationUpdate>("location_updates")

    override suspend fun insert(update: LocationUpdate): LocationUpdate {
        collection.insertOne(update)
        return update
    }

    override suspend fun findByShipmentId(shipmentId: String): List<LocationUpdate> =
        collection.find(Filters.eq("shipmentId", shipmentId))
            .sort(Sorts.ascending("recordedAtEpochMillis"))
            .toList()

    override suspend fun findLatestForShipment(shipmentId: String): LocationUpdate? =
        collection.find(Filters.eq("shipmentId", shipmentId))
            .sort(Sorts.descending("recordedAtEpochMillis"))
            .firstOrNull()
}
