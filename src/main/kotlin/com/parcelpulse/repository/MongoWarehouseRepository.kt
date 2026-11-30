package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.Warehouse
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.bson.conversions.Bson

class MongoWarehouseRepository(database: MongoDatabase) : WarehouseRepository {

    private val collection = database.getCollection<Warehouse>("warehouses")

    override suspend fun insert(warehouse: Warehouse): Warehouse {
        collection.insertOne(warehouse)
        return warehouse
    }

    override suspend fun findById(id: String): Warehouse? =
        collection.find(Filters.eq("_id", id)).firstOrNull()

    override suspend fun findByCode(code: String): Warehouse? =
        collection.find(Filters.eq("code", code.uppercase())).firstOrNull()

    override suspend fun existsByCode(code: String): Boolean = findByCode(code) != null

    override suspend fun update(warehouse: Warehouse): Boolean {
        val result = collection.replaceOne(Filters.eq("_id", warehouse.id), warehouse)
        return result.modifiedCount > 0
    }

    override suspend fun search(
        query: String?,
        isActive: Boolean?,
        managerId: String?,
        page: Int,
        pageSize: Int,
    ): WarehouseSearchResult {
        val filters = mutableListOf<Bson>()
        if (!query.isNullOrBlank()) {
            val escaped = Regex.escape(query.trim())
            filters += Filters.or(Filters.regex("name", escaped, "i"), Filters.regex("code", escaped, "i"))
        }
        isActive?.let { filters += Filters.eq("isActive", it) }
        // managerIds is a Set<String> stored as a BSON array; Filters.eq against an array
        // field matches documents where the array contains the given scalar value.
        managerId?.let { filters += Filters.eq("managerIds", it) }

        val filter: Bson = if (filters.isEmpty()) Filters.empty() else Filters.and(filters)
        val totalCount = collection.countDocuments(filter)
        val warehouses = collection.find(filter)
            .sort(Sorts.ascending("name"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()
        return WarehouseSearchResult(warehouses = warehouses, totalCount = totalCount)
    }
}
