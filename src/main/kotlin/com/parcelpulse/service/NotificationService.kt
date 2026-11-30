package com.parcelpulse.service

import com.parcelpulse.domain.model.Notification
import com.parcelpulse.domain.model.NotificationType
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.kafka.ShipmentEventPayload
import com.parcelpulse.notification.EmailNotificationProvider
import com.parcelpulse.repository.NotificationPage
import com.parcelpulse.repository.NotificationRepository
import com.parcelpulse.security.UserPrincipal
import org.slf4j.LoggerFactory

/**
 * Turns a [ShipmentEventPayload] (delivered by [com.parcelpulse.kafka.ShipmentEventConsumer])
 * into one persisted [Notification] per interested recipient. [createFromEvent] is the only
 * entry point that creates notifications — nothing calls [NotificationRepository.insertIfNew]
 * directly — so every notification in the system traces back to a real shipment event.
 */
class NotificationService(
    private val notificationRepository: NotificationRepository,
    private val emailProvider: EmailNotificationProvider,
) {
    private val logger = LoggerFactory.getLogger(NotificationService::class.java)

    suspend fun createFromEvent(payload: ShipmentEventPayload) {
        for (recipient in recipientsFor(payload)) {
            val notification = Notification(
                recipientUserId = recipient.userId,
                type = recipient.type,
                title = recipient.title,
                message = recipient.message,
                shipmentId = payload.shipmentId,
                dedupeKey = "${payload.eventId}:${recipient.userId}",
                createdAtEpochMillis = System.currentTimeMillis(),
            )
            // insertIfNew returns null on a duplicate dedupeKey (a redelivered event) — that is the
            // expected, non-error outcome of at-least-once delivery, not logged as a failure.
            val saved = notificationRepository.insertIfNew(notification)
            if (saved != null) {
                runCatching { emailProvider.send(recipient.userId, recipient.title, recipient.message) }
                    .onFailure { logger.warn("Email provider failed for notification {}: {}", saved.id, it.message) }
            }
        }
    }

    suspend fun listForUser(principal: UserPrincipal, page: Int, pageSize: Int): NotificationPage {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        return notificationRepository.findByRecipient(principal.userId, safePage, safePageSize)
    }

    suspend fun unreadCount(principal: UserPrincipal): Long = notificationRepository.countUnread(principal.userId)

    suspend fun markRead(principal: UserPrincipal, notificationId: String) {
        val marked = notificationRepository.markRead(notificationId, principal.userId)
        if (!marked) {
            // Either it doesn't exist, isn't this user's, or was already read — any of those is
            // "nothing to forbid here", not a 404: the recipient can't distinguish those cases
            // from the outside, and there's no information to leak either way. A customer marking
            // someone else's notification read is a no-op, not an error, which is why this throws
            // nothing rather than a NotFoundException/ForbiddenException.
        }
    }

    private data class Recipient(val userId: String, val type: NotificationType, val title: String, val message: String)

    private fun recipientsFor(payload: ShipmentEventPayload): List<Recipient> {
        val recipients = mutableListOf<Recipient>()
        val tracking = payload.trackingNumber

        val (customerType, customerTitle, customerMessage) = when (payload.eventType) {
            ShipmentEventType.CREATED -> Triple(NotificationType.SHIPMENT_CREATED, "Shipment created", "Your shipment $tracking has been created.")
            ShipmentEventType.PICKED_UP -> Triple(NotificationType.SHIPMENT_PICKED_UP, "Shipment picked up", "Your shipment $tracking has been picked up.")
            ShipmentEventType.STATUS_CHANGED -> when (payload.status) {
                com.parcelpulse.domain.model.ShipmentStatus.IN_TRANSIT ->
                    Triple(NotificationType.SHIPMENT_IN_TRANSIT, "Shipment in transit", "Your shipment $tracking is in transit.")
                com.parcelpulse.domain.model.ShipmentStatus.OUT_FOR_DELIVERY ->
                    Triple(NotificationType.SHIPMENT_OUT_FOR_DELIVERY, "Out for delivery", "Your shipment $tracking is out for delivery.")
                else ->
                    Triple(NotificationType.SHIPMENT_IN_TRANSIT, "Shipment status updated", "Your shipment $tracking is now ${payload.status}.")
            }
            ShipmentEventType.ASSIGNED -> Triple(NotificationType.SHIPMENT_REASSIGNED, "Delivery agent assigned", "A delivery agent has been assigned to your shipment $tracking.")
            ShipmentEventType.DELIVERED -> Triple(NotificationType.SHIPMENT_DELIVERED, "Shipment delivered", "Your shipment $tracking has been delivered.")
            ShipmentEventType.DELIVERY_FAILED -> Triple(NotificationType.SHIPMENT_DELIVERY_FAILED, "Delivery attempt failed", "A delivery attempt for your shipment $tracking failed.")
        }
        recipients += Recipient(payload.customerId, customerType, customerTitle, customerMessage)

        if (payload.eventType == ShipmentEventType.ASSIGNED && payload.assignedDeliveryAgentId != null) {
            recipients += Recipient(
                payload.assignedDeliveryAgentId,
                NotificationType.SHIPMENT_REASSIGNED,
                "New delivery assignment",
                "You have been assigned shipment $tracking.",
            )
        }

        return recipients
    }
}
