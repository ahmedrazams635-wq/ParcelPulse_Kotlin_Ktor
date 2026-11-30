package com.parcelpulse.service

import com.parcelpulse.api.dto.RecordDeliveryAttemptRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.DeliveryAssignment
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.ShipmentStatusEvent
import com.parcelpulse.kafka.EventPublisher
import com.parcelpulse.kafka.NoopEventPublisher
import com.parcelpulse.repository.DeliveryAssignmentRepository
import com.parcelpulse.repository.DeliveryAttemptRepository
import com.parcelpulse.repository.ShipmentRepository
import com.parcelpulse.repository.ShipmentSearchFilter
import com.parcelpulse.repository.ShipmentSearchResult
import com.parcelpulse.repository.UserRepository
import com.parcelpulse.security.UserPrincipal

data class AgentStatistics(
    val agentId: String,
    val activeAssignments: Long,
    val totalPickups: Long,
    val totalDelivered: Long,
    val totalFailed: Long,
)

/** [eventPublisher] defaults to a no-op — see [ShipmentService]'s matching doc comment for why. */
class DeliveryService(
    private val shipmentRepository: ShipmentRepository,
    private val shipmentService: ShipmentService,
    private val deliveryAssignmentRepository: DeliveryAssignmentRepository,
    private val deliveryAttemptRepository: DeliveryAttemptRepository,
    private val userRepository: UserRepository,
    private val eventPublisher: EventPublisher = NoopEventPublisher,
) {

    private fun assertCanManageAssignments(principal: UserPrincipal) {
        if (principal.role != Role.ADMINISTRATOR && principal.role != Role.WAREHOUSE_MANAGER) {
            throw ForbiddenException("Only administrators or warehouse managers can manage delivery assignments")
        }
    }

    /** Assigns (or reassigns) a delivery agent. Reassignment is the same operation: the previous active row is simply deactivated first. */
    suspend fun assignAgent(principal: UserPrincipal, shipmentId: String, agentUserId: String): Shipment {
        assertCanManageAssignments(principal)

        val agent = userRepository.findById(agentUserId) ?: throw NotFoundException("Delivery agent not found")
        if (agent.role != Role.DELIVERY_AGENT) throw ValidationException("The target user is not a delivery agent")
        if (!agent.isActive) throw ValidationException("The target delivery agent's account is deactivated")

        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        if (shipment.status.isTerminal) {
            throw ValidationException("Cannot assign an agent to a shipment in a terminal status (${shipment.status})")
        }

        val now = System.currentTimeMillis()

        // Deactivate any currently-active assignment first, so a shipment never has two active
        // assignment rows at once — this is what makes reassignment auditable.
        deliveryAssignmentRepository.findActiveByShipmentId(shipmentId)?.let {
            deliveryAssignmentRepository.deactivate(it.id, now)
        }
        deliveryAssignmentRepository.insert(
            DeliveryAssignment(
                shipmentId = shipmentId,
                deliveryAgentId = agentUserId,
                assignedByUserId = principal.userId,
                assignedAtEpochMillis = now,
            ),
        )

        val updated = shipment.copy(assignedDeliveryAgentId = agentUserId, updatedAtEpochMillis = now)
        val saved = shipmentRepository.replaceWithVersionCheck(updated, shipment.version)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        shipmentService.invalidateShipmentCache(saved.id, saved.trackingNumber)
        eventPublisher.publish(ShipmentEventType.ASSIGNED, saved, actorUserId = principal.userId)
        return saved
    }

    suspend fun getAssignmentHistory(principal: UserPrincipal, shipmentId: String): List<DeliveryAssignment> {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        shipmentService.assertCanView(principal, shipment)
        return deliveryAssignmentRepository.findByShipmentId(shipmentId)
    }

    suspend fun getAssignmentsForAgent(
        principal: UserPrincipal,
        agentUserId: String,
        activeOnly: Boolean,
        page: Int,
        pageSize: Int,
    ): List<DeliveryAssignment> {
        assertSelfOrManager(principal, agentUserId)
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        return deliveryAssignmentRepository.findByAgentId(agentUserId, activeOnly, safePage, safePageSize)
    }

    private fun assertSelfOrManager(principal: UserPrincipal, agentUserId: String) {
        if (principal.role == Role.DELIVERY_AGENT) {
            if (principal.userId != agentUserId) throw ForbiddenException("You can only view your own information")
        } else {
            assertCanManageAssignments(principal)
        }
    }

    private fun assertAssignedAgent(principal: UserPrincipal, shipment: Shipment) {
        if (principal.role != Role.DELIVERY_AGENT || shipment.assignedDeliveryAgentId != principal.userId) {
            throw ForbiddenException("You are not the delivery agent assigned to this shipment")
        }
    }

    suspend fun recordPickup(principal: UserPrincipal, shipmentId: String, expectedVersion: Long, notes: String?): Shipment {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        assertAssignedAgent(principal, shipment)

        if (!ShipmentStatus.isAllowedTransition(shipment.status, ShipmentStatus.PICKED_UP)) {
            throw ValidationException("Cannot record a pickup for a shipment in status ${shipment.status}")
        }

        val now = System.currentTimeMillis()
        val event = ShipmentStatusEvent(
            status = ShipmentStatus.PICKED_UP,
            note = notes,
            actorUserId = principal.userId,
            atEpochMillis = now,
        )
        val updated = shipment.copy(
            status = ShipmentStatus.PICKED_UP,
            statusHistory = shipment.statusHistory + event,
            updatedAtEpochMillis = now,
        )
        val saved = shipmentRepository.replaceWithVersionCheck(updated, expectedVersion)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        shipmentService.invalidateShipmentCache(saved.id, saved.trackingNumber)

        deliveryAttemptRepository.insert(
            DeliveryAttempt(
                shipmentId = shipmentId,
                deliveryAgentId = principal.userId,
                outcome = DeliveryOutcome.PICKUP,
                notes = notes,
                attemptedAtEpochMillis = now,
            ),
        )
        eventPublisher.publish(ShipmentEventType.PICKED_UP, saved, previousStatus = shipment.status, note = notes, actorUserId = principal.userId)
        return saved
    }

    /**
     * Records a successful delivery or a failed attempt. DELIVERED and DELIVERY_FAILED are only
     * reachable from OUT_FOR_DELIVERY, and DELIVERED is terminal (see [ShipmentStatus.ALLOWED_TRANSITIONS]),
     * so a duplicate completion — a genuine double-submit, or two requests racing — either fails the
     * status check below outright, or, if it raced past that, fails the version check inside
     * [ShipmentRepository.replaceWithVersionCheck]. Either way it cannot silently succeed twice.
     */
    suspend fun recordDeliveryAttempt(principal: UserPrincipal, shipmentId: String, request: RecordDeliveryAttemptRequest): Shipment {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        assertAssignedAgent(principal, shipment)

        if (request.outcome == DeliveryOutcome.PICKUP) {
            throw ValidationException("Use the pickup endpoint to record a pickup")
        }
        if (request.outcome == DeliveryOutcome.FAILED && request.failureReason.isNullOrBlank()) {
            throw ValidationException("failureReason is required when outcome is FAILED")
        }
        val newStatus = if (request.outcome == DeliveryOutcome.DELIVERED) {
            ShipmentStatus.DELIVERED
        } else {
            ShipmentStatus.DELIVERY_FAILED
        }

        if (!ShipmentStatus.isAllowedTransition(shipment.status, newStatus)) {
            throw ValidationException("Cannot record a delivery outcome for a shipment in status ${shipment.status}")
        }

        val now = System.currentTimeMillis()
        val event = ShipmentStatusEvent(status = newStatus, note = request.notes, actorUserId = principal.userId, atEpochMillis = now)
        val updated = shipment.copy(
            status = newStatus,
            statusHistory = shipment.statusHistory + event,
            updatedAtEpochMillis = now,
        )
        val saved = shipmentRepository.replaceWithVersionCheck(updated, request.expectedVersion)
            ?: throw ConflictException("This shipment was modified by someone else — reload and retry")
        shipmentService.invalidateShipmentCache(saved.id, saved.trackingNumber)

        deliveryAttemptRepository.insert(
            DeliveryAttempt(
                shipmentId = shipmentId,
                deliveryAgentId = principal.userId,
                outcome = request.outcome,
                failureReason = request.failureReason,
                recipientName = request.recipientName,
                recipientSignature = request.recipientSignature,
                notes = request.notes,
                attemptedAtEpochMillis = now,
            ),
        )

        val eventType = if (request.outcome == DeliveryOutcome.DELIVERED) ShipmentEventType.DELIVERED else ShipmentEventType.DELIVERY_FAILED
        eventPublisher.publish(eventType, saved, previousStatus = shipment.status, note = request.notes ?: request.failureReason, actorUserId = principal.userId)
        return saved
    }

    suspend fun getAttemptHistory(principal: UserPrincipal, shipmentId: String): List<DeliveryAttempt> {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        shipmentService.assertCanView(principal, shipment)
        return deliveryAttemptRepository.findByShipmentId(shipmentId)
    }

    /** An agent's current (non-terminal) workload — the closest fit to "today's deliveries" without a separate scheduling field. */
    suspend fun getDailyAssignedShipments(principal: UserPrincipal, agentUserId: String): ShipmentSearchResult {
        assertSelfOrManager(principal, agentUserId)
        val result = shipmentRepository.search(ShipmentSearchFilter(deliveryAgentId = agentUserId), 1, 200)
        return result.copy(shipments = result.shipments.filterNot { it.status.isTerminal })
    }

    suspend fun getAgentStatistics(principal: UserPrincipal, agentUserId: String): AgentStatistics {
        assertSelfOrManager(principal, agentUserId)
        return getAgentStatisticsUnchecked(agentUserId)
    }

    /** No authorization check — only for callers (e.g. [AnalyticsService]) that have already done their own. */
    suspend fun getAgentStatisticsUnchecked(agentUserId: String): AgentStatistics = AgentStatistics(
        agentId = agentUserId,
        activeAssignments = deliveryAssignmentRepository.countActiveByAgentId(agentUserId),
        totalPickups = deliveryAttemptRepository.countByAgentAndOutcome(agentUserId, DeliveryOutcome.PICKUP),
        totalDelivered = deliveryAttemptRepository.countByAgentAndOutcome(agentUserId, DeliveryOutcome.DELIVERED),
        totalFailed = deliveryAttemptRepository.countByAgentAndOutcome(agentUserId, DeliveryOutcome.FAILED),
    )
}
