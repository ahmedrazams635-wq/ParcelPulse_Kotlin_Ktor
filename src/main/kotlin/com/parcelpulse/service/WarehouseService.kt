package com.parcelpulse.service

import com.parcelpulse.api.dto.CreateWarehouseRequest
import com.parcelpulse.api.dto.UpdateWarehouseRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.AuditLog
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.ShipmentStatusEvent
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.Warehouse
import com.parcelpulse.domain.model.WarehouseEventType
import com.parcelpulse.domain.model.WarehouseShipmentRecord
import com.parcelpulse.kafka.EventPublisher
import com.parcelpulse.kafka.NoopEventPublisher
import com.parcelpulse.repository.AuditLogRepository
import com.parcelpulse.repository.ShipmentRepository
import com.parcelpulse.repository.ShipmentSearchFilter
import com.parcelpulse.repository.ShipmentSearchResult
import com.parcelpulse.repository.WarehouseRepository
import com.parcelpulse.repository.WarehouseSearchResult
import com.parcelpulse.repository.WarehouseShipmentRecordRepository
import com.parcelpulse.security.UserPrincipal
import org.bson.types.ObjectId

data class WarehouseStatistics(
    val warehouseId: String,
    val currentShipmentCount: Long,
    val totalArrivals: Long,
    val totalDepartures: Long,
)

/** [eventPublisher] defaults to a no-op — see [ShipmentService]'s matching doc comment for why. */
class WarehouseService(
    private val warehouseRepository: WarehouseRepository,
    private val shipmentRepository: ShipmentRepository,
    private val warehouseShipmentRecordRepository: WarehouseShipmentRecordRepository,
    private val shipmentService: ShipmentService,
    private val eventPublisher: EventPublisher = NoopEventPublisher,
    private val auditLogRepository: AuditLogRepository? = null,
) {

    private suspend fun audit(actor: User, action: String, targetId: String, metadata: Map<String, String> = emptyMap()) {
        auditLogRepository?.insert(
            AuditLog(
                id = ObjectId().toHexString(),
                actorUserId = actor.id,
                actorEmail = actor.email,
                action = action,
                targetType = "Warehouse",
                targetId = targetId,
                metadata = metadata,
                atEpochMillis = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun createWarehouse(request: CreateWarehouseRequest): Warehouse {
        val code = request.code.trim().uppercase()
        if (warehouseRepository.existsByCode(code)) {
            throw ConflictException("A warehouse with this code already exists")
        }
        val now = System.currentTimeMillis()
        val warehouse = Warehouse(
            name = request.name.trim(),
            code = code,
            address = request.address.trim(),
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        return warehouseRepository.insert(warehouse)
    }

    suspend fun getById(id: String): Warehouse =
        warehouseRepository.findById(id) ?: throw NotFoundException("Warehouse not found")

    suspend fun search(query: String?, isActive: Boolean?, managerId: String?, page: Int, pageSize: Int): WarehouseSearchResult {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        return warehouseRepository.search(query, isActive, managerId, safePage, safePageSize)
    }

    suspend fun updateWarehouse(id: String, request: UpdateWarehouseRequest): Warehouse {
        val warehouse = getById(id)
        val updated = warehouse.copy(
            name = request.name?.trim() ?: warehouse.name,
            address = request.address?.trim() ?: warehouse.address,
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
        warehouseRepository.update(updated)
        return updated
    }

    suspend fun setActive(id: String, isActive: Boolean, actor: User? = null): Warehouse {
        val warehouse = getById(id)
        val updated = warehouse.copy(isActive = isActive, updatedAtEpochMillis = System.currentTimeMillis())
        warehouseRepository.update(updated)
        actor?.let { audit(it, if (isActive) "WAREHOUSE_ACTIVATED" else "WAREHOUSE_DEACTIVATED", id) }
        return updated
    }

    suspend fun assignManagers(id: String, managerIds: Set<String>): Warehouse {
        val warehouse = getById(id)
        val updated = warehouse.copy(managerIds = managerIds, updatedAtEpochMillis = System.currentTimeMillis())
        warehouseRepository.update(updated)
        return updated
    }

    private fun assertAdminOrAssignedManager(principal: UserPrincipal, warehouse: Warehouse) {
        val allowed = principal.role == Role.ADMINISTRATOR ||
            (principal.role == Role.WAREHOUSE_MANAGER && principal.userId in warehouse.managerIds)
        if (!allowed) throw ForbiddenException("You are not assigned to this warehouse")
    }

    suspend fun recordArrival(
        principal: UserPrincipal,
        warehouseId: String,
        shipmentId: String,
        expectedVersion: Long,
        notes: String?,
    ): Shipment {
        val warehouse = getById(warehouseId)
        assertAdminOrAssignedManager(principal, warehouse)
        if (!warehouse.isActive) throw ValidationException("This warehouse is not active")

        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        if (!ShipmentStatus.isAllowedTransition(shipment.status, ShipmentStatus.AT_WAREHOUSE)) {
            throw ValidationException("Cannot mark a shipment in status ${shipment.status} as arrived at a warehouse")
        }

        val now = System.currentTimeMillis()
        val event = ShipmentStatusEvent(
            status = ShipmentStatus.AT_WAREHOUSE,
            note = notes,
            actorUserId = principal.userId,
            warehouseId = warehouseId,
            atEpochMillis = now,
        )
        val updated = shipment.copy(
            status = ShipmentStatus.AT_WAREHOUSE,
            currentWarehouseId = warehouseId,
            statusHistory = shipment.statusHistory + event,
            updatedAtEpochMillis = now,
        )
        val saved = shipmentRepository.replaceWithVersionCheck(updated, expectedVersion)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        shipmentService.invalidateShipmentCache(saved.id, saved.trackingNumber)

        // The shipment's own state (the thing that matters for correctness) is already committed
        // above; this audit-log insert is secondary and intentionally not part of a transaction —
        // see PROJECT_STATUS.md for why multi-document transactions were not used here.
        warehouseShipmentRecordRepository.insert(
            WarehouseShipmentRecord(
                shipmentId = shipmentId,
                warehouseId = warehouseId,
                eventType = WarehouseEventType.ARRIVAL,
                recordedByUserId = principal.userId,
                notes = notes,
                atEpochMillis = now,
            ),
        )
        eventPublisher.publish(ShipmentEventType.STATUS_CHANGED, saved, previousStatus = shipment.status, note = notes, actorUserId = principal.userId)
        return saved
    }

    suspend fun recordDeparture(
        principal: UserPrincipal,
        warehouseId: String,
        shipmentId: String,
        targetStatus: ShipmentStatus,
        expectedVersion: Long,
        notes: String?,
    ): Shipment {
        val warehouse = getById(warehouseId)
        assertAdminOrAssignedManager(principal, warehouse)

        if (targetStatus != ShipmentStatus.IN_TRANSIT && targetStatus != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw ValidationException("targetStatus must be IN_TRANSIT or OUT_FOR_DELIVERY")
        }

        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        if (shipment.currentWarehouseId != warehouseId) {
            throw ValidationException("This shipment is not currently at this warehouse")
        }
        if (!ShipmentStatus.isAllowedTransition(shipment.status, targetStatus)) {
            throw ValidationException("Cannot transition from ${shipment.status} to $targetStatus")
        }

        val now = System.currentTimeMillis()
        val event = ShipmentStatusEvent(
            status = targetStatus,
            note = notes,
            actorUserId = principal.userId,
            warehouseId = warehouseId,
            atEpochMillis = now,
        )
        val updated = shipment.copy(
            status = targetStatus,
            currentWarehouseId = null,
            statusHistory = shipment.statusHistory + event,
            updatedAtEpochMillis = now,
        )
        val saved = shipmentRepository.replaceWithVersionCheck(updated, expectedVersion)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        shipmentService.invalidateShipmentCache(saved.id, saved.trackingNumber)

        warehouseShipmentRecordRepository.insert(
            WarehouseShipmentRecord(
                shipmentId = shipmentId,
                warehouseId = warehouseId,
                eventType = WarehouseEventType.DEPARTURE,
                recordedByUserId = principal.userId,
                notes = notes,
                atEpochMillis = now,
            ),
        )
        eventPublisher.publish(ShipmentEventType.STATUS_CHANGED, saved, previousStatus = shipment.status, note = notes, actorUserId = principal.userId)
        return saved
    }

    suspend fun getShipmentWarehouseHistory(principal: UserPrincipal, shipmentId: String): List<WarehouseShipmentRecord> {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        shipmentService.assertCanView(principal, shipment)
        return warehouseShipmentRecordRepository.findByShipmentId(shipmentId)
    }

    suspend fun getInventory(
        principal: UserPrincipal,
        warehouseId: String,
        incoming: Boolean,
        page: Int,
        pageSize: Int,
    ): ShipmentSearchResult {
        val warehouse = getById(warehouseId)
        assertAdminOrAssignedManager(principal, warehouse)
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)

        return if (incoming) {
            // "Incoming" = physically present at this warehouse right now.
            shipmentRepository.search(ShipmentSearchFilter(warehouseId = warehouseId), safePage, safePageSize)
        } else {
            // "Outgoing" = shipments with a DEPARTURE record from this warehouse. Looked up via the
            // audit log (not a shipment-side field) since a shipment can depart more than one
            // warehouse over its life.
            val records = warehouseShipmentRecordRepository.findByWarehouseId(
                warehouseId,
                WarehouseEventType.DEPARTURE,
                safePage,
                safePageSize,
            )
            val shipments = records.mapNotNull { shipmentRepository.findById(it.shipmentId) }
            val total = warehouseShipmentRecordRepository.countByWarehouseId(warehouseId, WarehouseEventType.DEPARTURE)
            ShipmentSearchResult(shipments = shipments, totalCount = total)
        }
    }

    suspend fun getStatistics(principal: UserPrincipal, warehouseId: String): WarehouseStatistics {
        val warehouse = getById(warehouseId)
        assertAdminOrAssignedManager(principal, warehouse)

        val current = shipmentRepository.search(ShipmentSearchFilter(warehouseId = warehouseId), 1, 1).totalCount
        val arrivals = warehouseShipmentRecordRepository.countByWarehouseId(warehouseId, WarehouseEventType.ARRIVAL)
        val departures = warehouseShipmentRecordRepository.countByWarehouseId(warehouseId, WarehouseEventType.DEPARTURE)
        return WarehouseStatistics(warehouseId, current, arrivals, departures)
    }
}
