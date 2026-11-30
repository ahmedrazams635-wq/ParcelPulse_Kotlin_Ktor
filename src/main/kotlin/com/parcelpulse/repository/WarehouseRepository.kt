package com.parcelpulse.repository

import com.parcelpulse.domain.model.Warehouse

data class WarehouseSearchResult(
    val warehouses: List<Warehouse>,
    val totalCount: Long,
)

interface WarehouseRepository {
    suspend fun insert(warehouse: Warehouse): Warehouse
    suspend fun findById(id: String): Warehouse?
    suspend fun findByCode(code: String): Warehouse?
    suspend fun existsByCode(code: String): Boolean
    suspend fun update(warehouse: Warehouse): Boolean

    /** @param query case-insensitive partial match against name or code */
    suspend fun search(
        query: String?,
        isActive: Boolean?,
        managerId: String?,
        page: Int,
        pageSize: Int,
    ): WarehouseSearchResult
}
