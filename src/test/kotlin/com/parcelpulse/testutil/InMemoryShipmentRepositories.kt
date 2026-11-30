package com.parcelpulse.testutil

import com.parcelpulse.domain.model.DeliveryAssignment
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.Warehouse
import com.parcelpulse.domain.model.WarehouseEventType
import com.parcelpulse.domain.model.WarehouseShipmentRecord
import com.parcelpulse.repository.DeliveryAssignmentRepository
import com.parcelpulse.repository.DeliveryAttemptRepository
import com.parcelpulse.repository.ShipmentRepository
import com.parcelpulse.repository.ShipmentSearchFilter
import com.parcelpulse.repository.ShipmentSearchResult
import com.parcelpulse.repository.WarehouseRepository
import com.parcelpulse.repository.WarehouseSearchResult
import com.parcelpulse.repository.WarehouseShipmentRecordRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * Plain in-memory fakes for the Phase 4-6 domain, same style and purpose as
 * [InMemoryUserRepository] and its siblings: real (if simplified) behaviour over a
 * ConcurrentHashMap, including the optimistic-concurrency version check, so service
 * tests exercise real control flow without a running MongoDB.
 */
class InMemoryShipmentRepository : ShipmentRepository {
    private val byId = ConcurrentHashMap<String, Shipment>()

    override suspend fun insert(shipment: Shipment): Shipment {
        byId[shipment.id] = shipment
        return shipment
    }

    override suspend fun findById(id: String): Shipment? = byId[id]

    override suspend fun findByTrackingNumber(trackingNumber: String): Shipment? =
        byId.values.firstOrNull { it.trackingNumber == trackingNumber }

    override suspend fun existsByTrackingNumber(trackingNumber: String): Boolean = findByTrackingNumber(trackingNumber) != null

    override suspend fun replaceWithVersionCheck(updated: Shipment, expectedVersion: Long): Shipment? {
        val existing = byId[updated.id] ?: return null
        if (existing.version != expectedVersion) return null
        val toSave = updated.copy(version = expectedVersion + 1)
        byId[updated.id] = toSave
        return toSave
    }

    override suspend fun search(filter: ShipmentSearchFilter, page: Int, pageSize: Int): ShipmentSearchResult {
        var results = byId.values.toList()
        filter.customerId?.let { id -> results = results.filter { it.customerId == id } }
        filter.warehouseId?.let { id -> results = results.filter { it.currentWarehouseId == id } }
        filter.deliveryAgentId?.let { id -> results = results.filter { it.assignedDeliveryAgentId == id } }
        filter.status?.let { s -> results = results.filter { it.status == s } }
        filter.priority?.let { p -> results = results.filter { it.priority == p } }
        filter.createdFromEpochMillis?.let { from -> results = results.filter { it.createdAtEpochMillis >= from } }
        filter.createdToEpochMillis?.let { to -> results = results.filter { it.createdAtEpochMillis <= to } }
        if (!filter.query.isNullOrBlank()) {
            results = results.filter {
                it.trackingNumber.contains(filter.query, ignoreCase = true) ||
                    it.packageDescription.contains(filter.query, ignoreCase = true)
            }
        }

        val sorted = results.sortedByDescending { it.createdAtEpochMillis }
        val paged = sorted.drop((page - 1) * pageSize).take(pageSize)
        return ShipmentSearchResult(shipments = paged, totalCount = sorted.size.toLong())
    }
}

class InMemoryWarehouseRepository : WarehouseRepository {
    private val byId = ConcurrentHashMap<String, Warehouse>()

    override suspend fun insert(warehouse: Warehouse): Warehouse {
        byId[warehouse.id] = warehouse
        return warehouse
    }

    override suspend fun findById(id: String): Warehouse? = byId[id]

    override suspend fun findByCode(code: String): Warehouse? =
        byId.values.firstOrNull { it.code.equals(code, ignoreCase = true) }

    override suspend fun existsByCode(code: String): Boolean = findByCode(code) != null

    override suspend fun update(warehouse: Warehouse): Boolean {
        val existed = byId.containsKey(warehouse.id)
        byId[warehouse.id] = warehouse
        return existed
    }

    override suspend fun search(query: String?, isActive: Boolean?, managerId: String?, page: Int, pageSize: Int): WarehouseSearchResult {
        var results = byId.values.toList()
        if (!query.isNullOrBlank()) {
            results = results.filter { it.name.contains(query, ignoreCase = true) || it.code.contains(query, ignoreCase = true) }
        }
        isActive?.let { a -> results = results.filter { it.isActive == a } }
        managerId?.let { m -> results = results.filter { m in it.managerIds } }

        val sorted = results.sortedBy { it.name }
        val paged = sorted.drop((page - 1) * pageSize).take(pageSize)
        return WarehouseSearchResult(warehouses = paged, totalCount = sorted.size.toLong())
    }
}

class InMemoryWarehouseShipmentRecordRepository : WarehouseShipmentRecordRepository {
    private val byId = ConcurrentHashMap<String, WarehouseShipmentRecord>()

    override suspend fun insert(record: WarehouseShipmentRecord): WarehouseShipmentRecord {
        byId[record.id] = record
        return record
    }

    override suspend fun findByShipmentId(shipmentId: String): List<WarehouseShipmentRecord> =
        byId.values.filter { it.shipmentId == shipmentId }.sortedBy { it.atEpochMillis }

    override suspend fun findByWarehouseId(
        warehouseId: String,
        eventType: WarehouseEventType?,
        page: Int,
        pageSize: Int,
    ): List<WarehouseShipmentRecord> {
        var results = byId.values.filter { it.warehouseId == warehouseId }
        eventType?.let { t -> results = results.filter { it.eventType == t } }
        val sorted = results.sortedByDescending { it.atEpochMillis }
        return sorted.drop((page - 1) * pageSize).take(pageSize)
    }

    override suspend fun countByWarehouseId(warehouseId: String, eventType: WarehouseEventType): Long =
        byId.values.count { it.warehouseId == warehouseId && it.eventType == eventType }.toLong()
}

class InMemoryDeliveryAssignmentRepository : DeliveryAssignmentRepository {
    private val byId = ConcurrentHashMap<String, DeliveryAssignment>()

    override suspend fun insert(assignment: DeliveryAssignment): DeliveryAssignment {
        byId[assignment.id] = assignment
        return assignment
    }

    override suspend fun findActiveByShipmentId(shipmentId: String): DeliveryAssignment? =
        byId.values.firstOrNull { it.shipmentId == shipmentId && it.active }

    override suspend fun findByShipmentId(shipmentId: String): List<DeliveryAssignment> =
        byId.values.filter { it.shipmentId == shipmentId }.sortedBy { it.assignedAtEpochMillis }

    override suspend fun findByAgentId(agentId: String, activeOnly: Boolean, page: Int, pageSize: Int): List<DeliveryAssignment> {
        var results = byId.values.filter { it.deliveryAgentId == agentId }
        if (activeOnly) results = results.filter { it.active }
        val sorted = results.sortedByDescending { it.assignedAtEpochMillis }
        return sorted.drop((page - 1) * pageSize).take(pageSize)
    }

    override suspend fun deactivate(id: String, unassignedAtEpochMillis: Long): Boolean {
        val existing = byId[id] ?: return false
        byId[id] = existing.copy(active = false, unassignedAtEpochMillis = unassignedAtEpochMillis)
        return true
    }

    override suspend fun countActiveByAgentId(agentId: String): Long =
        byId.values.count { it.deliveryAgentId == agentId && it.active }.toLong()
}

class InMemoryDeliveryAttemptRepository : DeliveryAttemptRepository {
    private val byId = ConcurrentHashMap<String, DeliveryAttempt>()

    override suspend fun insert(attempt: DeliveryAttempt): DeliveryAttempt {
        byId[attempt.id] = attempt
        return attempt
    }

    override suspend fun findByShipmentId(shipmentId: String): List<DeliveryAttempt> =
        byId.values.filter { it.shipmentId == shipmentId }.sortedBy { it.attemptedAtEpochMillis }

    override suspend fun findByAgentId(agentId: String, page: Int, pageSize: Int): List<DeliveryAttempt> {
        val sorted = byId.values.filter { it.deliveryAgentId == agentId }.sortedByDescending { it.attemptedAtEpochMillis }
        return sorted.drop((page - 1) * pageSize).take(pageSize)
    }

    override suspend fun countByAgentAndOutcome(agentId: String, outcome: DeliveryOutcome): Long =
        byId.values.count { it.deliveryAgentId == agentId && it.outcome == outcome }.toLong()

    override suspend fun countAllByOutcome(outcome: DeliveryOutcome): Long =
        byId.values.count { it.outcome == outcome }.toLong()

    override suspend fun findAllByOutcome(outcome: DeliveryOutcome, page: Int, pageSize: Int): List<DeliveryAttempt> {
        val sorted = byId.values.filter { it.outcome == outcome }.sortedByDescending { it.attemptedAtEpochMillis }
        return sorted.drop((page - 1) * pageSize).take(pageSize)
    }
}
