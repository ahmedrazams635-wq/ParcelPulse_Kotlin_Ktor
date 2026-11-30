package com.parcelpulse.service

import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.cache.ShipmentCache
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.ShipmentStatusEvent
import com.parcelpulse.kafka.EventPublisher
import com.parcelpulse.kafka.NoopEventPublisher
import com.parcelpulse.repository.ShipmentRepository
import com.parcelpulse.repository.ShipmentSearchFilter
import com.parcelpulse.repository.ShipmentSearchResult
import com.parcelpulse.repository.WarehouseRepository
import com.parcelpulse.security.TrackingNumberGenerator
import com.parcelpulse.security.UserPrincipal
import kotlinx.serialization.json.Json

private const val MAX_TRACKING_NUMBER_ATTEMPTS = 5

/**
 * [eventPublisher] and [cache] both default to no-ops ([NoopEventPublisher], `null`) so every
 * existing Phase 4-6 call site — real wiring in `Application.kt` and every existing test fixture
 * alike — keeps compiling and behaving exactly as before without being touched. Only
 * `Application.module()` passes real implementations.
 */
class ShipmentService(
    private val shipmentRepository: ShipmentRepository,
    private val warehouseRepository: WarehouseRepository,
    private val eventPublisher: EventPublisher = NoopEventPublisher,
    private val cache: ShipmentCache? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Public self-service create always uses the caller's own id; an administrator may create on a customer's behalf. */
    suspend fun createShipment(principal: UserPrincipal, request: CreateShipmentRequest): Shipment {
        val customerId = when (principal.role) {
            Role.CUSTOMER -> principal.userId
            Role.ADMINISTRATOR -> request.customerId
                ?: throw ValidationException("customerId is required when an administrator creates a shipment")
            else -> throw ForbiddenException("Only customers (or an administrator on their behalf) can create shipments")
        }

        if (request.weightKg <= 0) throw ValidationException("weightKg must be a positive number")
        with(request.dimensions) {
            if (lengthCm <= 0 || widthCm <= 0 || heightCm <= 0) {
                throw ValidationException("Package dimensions must be positive numbers")
            }
        }
        if (request.pickupAddress.isBlank()) throw ValidationException("pickupAddress is required")
        if (request.destinationAddress.isBlank()) throw ValidationException("destinationAddress is required")
        if (request.packageDescription.isBlank()) throw ValidationException("packageDescription is required")

        val trackingNumber = generateUniqueTrackingNumber()
        val now = System.currentTimeMillis()
        val shipment = Shipment(
            trackingNumber = trackingNumber,
            customerId = customerId,
            sender = request.sender,
            recipient = request.recipient,
            pickupAddress = request.pickupAddress,
            destinationAddress = request.destinationAddress,
            packageDescription = request.packageDescription,
            weightKg = request.weightKg,
            dimensions = request.dimensions,
            priority = request.priority,
            status = ShipmentStatus.CREATED,
            statusHistory = listOf(
                ShipmentStatusEvent(status = ShipmentStatus.CREATED, actorUserId = principal.userId, atEpochMillis = now),
            ),
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val saved = shipmentRepository.insert(shipment)
        eventPublisher.publish(ShipmentEventType.CREATED, saved, actorUserId = principal.userId)
        return saved
    }

    suspend fun getByIdAuthorized(principal: UserPrincipal, id: String): Shipment {
        val shipment = getByIdOrThrow(id)
        assertCanView(principal, shipment)
        return shipment
    }

    suspend fun getByTrackingNumberAuthorized(principal: UserPrincipal, trackingNumber: String): Shipment {
        val shipment = fetchByTrackingNumber(trackingNumber) ?: throw NotFoundException("Shipment not found")
        assertCanView(principal, shipment)
        return shipment
    }

    /** Unauthenticated public tracking lookup — no role check, `null` (not an exception) on a miss. */
    suspend fun findByTrackingNumberPublic(trackingNumber: String): Shipment? = fetchByTrackingNumber(trackingNumber)

    /** Internal lookup with no authorization check, for other services that have already done their own. Cache-first — see [cache]. */
    suspend fun getByIdOrThrow(id: String): Shipment {
        cache?.getById(id)?.let { cached -> runCatching { json.decodeFromString(Shipment.serializer(), cached) }.getOrNull() }
            ?.let { return it }

        val shipment = shipmentRepository.findById(id) ?: throw NotFoundException("Shipment not found")
        cacheShipment(shipment)
        return shipment
    }

    private suspend fun fetchByTrackingNumber(trackingNumber: String): Shipment? {
        cache?.getByTrackingNumber(trackingNumber)?.let { cached ->
            runCatching { json.decodeFromString(Shipment.serializer(), cached) }.getOrNull()
        }?.let { return it }

        val shipment = shipmentRepository.findByTrackingNumber(trackingNumber) ?: return null
        cacheShipment(shipment)
        return shipment
    }

    private suspend fun cacheShipment(shipment: Shipment) {
        cache?.put(shipment.id, shipment.trackingNumber, json.encodeToString(Shipment.serializer(), shipment))
    }

    /**
     * Called after every successful shipment write — by this service's own mutators below, and
     * by [com.parcelpulse.service.DeliveryService] / [com.parcelpulse.service.WarehouseService],
     * which write to [ShipmentRepository] directly rather than through this class (same reasoning
     * as [com.parcelpulse.domain.model.Shipment.version] optimistic concurrency being shared
     * across all three — see PROJECT_STATUS.md "Concurrency approach"). Never throws: a cache
     * invalidation failure must not fail the request that triggered it.
     */
    suspend fun invalidateShipmentCache(shipmentId: String, trackingNumber: String) {
        cache?.invalidate(shipmentId, trackingNumber)
    }

    /** @throws ForbiddenException unless [principal] is allowed to see [shipment]. */
    suspend fun assertCanView(principal: UserPrincipal, shipment: Shipment) {
        val allowed = when (principal.role) {
            Role.ADMINISTRATOR -> true
            Role.CUSTOMER -> shipment.customerId == principal.userId
            Role.DELIVERY_AGENT -> shipment.assignedDeliveryAgentId == principal.userId
            Role.WAREHOUSE_MANAGER -> shipment.currentWarehouseId?.let { isManagerOfWarehouse(principal.userId, it) } ?: false
        }
        if (!allowed) throw ForbiddenException("You do not have access to this shipment")
    }

    suspend fun isManagerOfWarehouse(userId: String, warehouseId: String): Boolean {
        val warehouse = warehouseRepository.findById(warehouseId) ?: return false
        return userId in warehouse.managerIds
    }

    /** Customers see their own; delivery agents see their assigned shipments; admins see everything. */
    suspend fun listForPrincipal(
        principal: UserPrincipal,
        query: String?,
        status: ShipmentStatus?,
        priority: ShipmentPriority?,
        page: Int,
        pageSize: Int,
    ): ShipmentSearchResult {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)

        val filter = when (principal.role) {
            Role.CUSTOMER -> ShipmentSearchFilter(customerId = principal.userId, status = status, priority = priority, query = query)
            Role.DELIVERY_AGENT -> ShipmentSearchFilter(deliveryAgentId = principal.userId, status = status, priority = priority, query = query)
            Role.ADMINISTRATOR -> ShipmentSearchFilter(status = status, priority = priority, query = query)
            Role.WAREHOUSE_MANAGER -> throw ForbiddenException(
                "Warehouse managers should use GET /warehouses/{id}/inventory for a specific warehouse",
            )
        }

        return shipmentRepository.search(filter, safePage, safePageSize)
    }

    /**
     * The one generic status-transition endpoint, used for legs that aren't covered by a more
     * specific operation (pickup and delivery completion go through [com.parcelpulse.service.DeliveryService];
     * warehouse arrival/departure go through [com.parcelpulse.service.WarehouseService] — both call
     * [shipmentRepository] directly for the same optimistic-concurrency guarantee this gives).
     */
    suspend fun transitionStatus(
        principal: UserPrincipal,
        shipmentId: String,
        newStatus: ShipmentStatus,
        note: String?,
        expectedVersion: Long,
    ): Shipment {
        val shipment = shipmentRepository.findById(shipmentId) ?: throw NotFoundException("Shipment not found")
        assertCanTransitionGeneric(principal, shipment, newStatus)

        if (!ShipmentStatus.isAllowedTransition(shipment.status, newStatus)) {
            throw ValidationException("Cannot transition from ${shipment.status} to $newStatus")
        }

        val now = System.currentTimeMillis()
        val event = ShipmentStatusEvent(status = newStatus, note = note, actorUserId = principal.userId, atEpochMillis = now)
        val updated = shipment.copy(
            status = newStatus,
            statusHistory = shipment.statusHistory + event,
            updatedAtEpochMillis = now,
            // Leaving AT_WAREHOUSE (to any other status) clears the "currently at" marker. Arrival
            // back into AT_WAREHOUSE is only ever set by WarehouseService.recordArrival, never here.
            currentWarehouseId = if (newStatus == ShipmentStatus.AT_WAREHOUSE) shipment.currentWarehouseId else null,
        )

        val saved = shipmentRepository.replaceWithVersionCheck(updated, expectedVersion)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        invalidateShipmentCache(saved.id, saved.trackingNumber)
        eventPublisher.publish(ShipmentEventType.STATUS_CHANGED, saved, previousStatus = shipment.status, note = note, actorUserId = principal.userId)
        return saved
    }

    private suspend fun assertCanTransitionGeneric(principal: UserPrincipal, shipment: Shipment, newStatus: ShipmentStatus) {
        val allowed = when (principal.role) {
            Role.ADMINISTRATOR -> true
            Role.WAREHOUSE_MANAGER ->
                newStatus in setOf(ShipmentStatus.IN_TRANSIT, ShipmentStatus.OUT_FOR_DELIVERY) &&
                    shipment.currentWarehouseId?.let { isManagerOfWarehouse(principal.userId, it) } == true
            Role.DELIVERY_AGENT ->
                newStatus == ShipmentStatus.IN_TRANSIT && shipment.assignedDeliveryAgentId == principal.userId
            Role.CUSTOMER -> false
        }
        if (!allowed) throw ForbiddenException("You are not permitted to set this shipment to $newStatus")
    }

    suspend fun cancelShipment(principal: UserPrincipal, shipmentId: String, reason: String, expectedVersion: Long): Shipment {
        val shipment = shipmentRepository.findById(shipmentId) ?: throw NotFoundException("Shipment not found")

        val canCancel = when (principal.role) {
            Role.ADMINISTRATOR -> true
            Role.CUSTOMER ->
                shipment.customerId == principal.userId &&
                    shipment.status in setOf(ShipmentStatus.CREATED, ShipmentStatus.PENDING_PICKUP)
            Role.WAREHOUSE_MANAGER ->
                shipment.currentWarehouseId?.let { isManagerOfWarehouse(principal.userId, it) } == true
            Role.DELIVERY_AGENT -> false
        }
        if (!canCancel) throw ForbiddenException("You are not permitted to cancel this shipment")

        if (!ShipmentStatus.isAllowedTransition(shipment.status, ShipmentStatus.CANCELLED)) {
            throw ValidationException("A shipment in status ${shipment.status} can no longer be cancelled")
        }

        val now = System.currentTimeMillis()
        val event = ShipmentStatusEvent(
            status = ShipmentStatus.CANCELLED,
            note = reason,
            actorUserId = principal.userId,
            atEpochMillis = now,
        )
        val updated = shipment.copy(
            status = ShipmentStatus.CANCELLED,
            statusHistory = shipment.statusHistory + event,
            updatedAtEpochMillis = now,
        )

        val saved = shipmentRepository.replaceWithVersionCheck(updated, expectedVersion)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        invalidateShipmentCache(saved.id, saved.trackingNumber)
        eventPublisher.publish(ShipmentEventType.STATUS_CHANGED, saved, previousStatus = shipment.status, note = reason, actorUserId = principal.userId)
        return saved
    }

    private suspend fun generateUniqueTrackingNumber(): String {
        repeat(MAX_TRACKING_NUMBER_ATTEMPTS) {
            val candidate = TrackingNumberGenerator.generate()
            if (!shipmentRepository.existsByTrackingNumber(candidate)) return candidate
        }
        throw IllegalStateException("Could not generate a unique tracking number after $MAX_TRACKING_NUMBER_ATTEMPTS attempts")
    }
}
