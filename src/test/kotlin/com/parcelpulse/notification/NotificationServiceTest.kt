package com.parcelpulse.notification

import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.kafka.ShipmentEventPayload
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.NotificationService
import com.parcelpulse.testutil.InMemoryNotificationRepository
import com.parcelpulse.testutil.RecordingEmailProvider
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

private fun principal(userId: String, role: Role = Role.CUSTOMER) =
    UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

private fun payload(
    eventId: String = "event-1",
    eventType: ShipmentEventType = ShipmentEventType.CREATED,
    status: ShipmentStatus = ShipmentStatus.CREATED,
    customerId: String = "cust-1",
    assignedDeliveryAgentId: String? = null,
) = ShipmentEventPayload(
    eventId = eventId,
    eventType = eventType,
    shipmentId = "shipment-1",
    trackingNumber = "PP-TEST-0001",
    customerId = customerId,
    assignedDeliveryAgentId = assignedDeliveryAgentId,
    status = status,
    atEpochMillis = System.currentTimeMillis(),
)

class NotificationServiceTest : StringSpec({

    "a shipment-created event notifies the customer and attempts an email" {
        val repo = InMemoryNotificationRepository()
        val email = RecordingEmailProvider()
        val service = NotificationService(repo, email)

        service.createFromEvent(payload())

        val page = service.listForUser(principal("cust-1"), 1, 20)
        page.notifications shouldHaveSize 1
        page.notifications.first().recipientUserId shouldBe "cust-1"
        email.sent shouldHaveSize 1
    }

    "an assigned event notifies both the customer and the newly assigned agent" {
        val repo = InMemoryNotificationRepository()
        val service = NotificationService(repo, RecordingEmailProvider())

        service.createFromEvent(payload(eventType = ShipmentEventType.ASSIGNED, assignedDeliveryAgentId = "agent-1"))

        service.listForUser(principal("cust-1"), 1, 20).notifications shouldHaveSize 1
        service.listForUser(principal("agent-1"), 1, 20).notifications shouldHaveSize 1
    }

    "redelivering the same event id does not create a duplicate notification" {
        val repo = InMemoryNotificationRepository()
        val email = RecordingEmailProvider()
        val service = NotificationService(repo, email)
        val event = payload(eventId = "event-dup")

        service.createFromEvent(event)
        service.createFromEvent(event) // simulated Kafka redelivery of the exact same event

        service.listForUser(principal("cust-1"), 1, 20).notifications shouldHaveSize 1
        email.sent shouldHaveSize 1
    }

    "unread count reflects only unread notifications, and drops after marking read" {
        val repo = InMemoryNotificationRepository()
        val service = NotificationService(repo, RecordingEmailProvider())
        service.createFromEvent(payload(eventId = "e1"))
        service.createFromEvent(payload(eventId = "e2", eventType = ShipmentEventType.PICKED_UP))

        val customer = principal("cust-1")
        service.unreadCount(customer) shouldBe 2L

        val firstId = service.listForUser(customer, 1, 20).notifications.first().id
        service.markRead(customer, firstId)

        service.unreadCount(customer) shouldBe 1L
    }

    "marking another user's notification as read is a silent no-op, not an error" {
        val repo = InMemoryNotificationRepository()
        val service = NotificationService(repo, RecordingEmailProvider())
        service.createFromEvent(payload(eventId = "e1"))
        val notificationId = service.listForUser(principal("cust-1"), 1, 20).notifications.first().id

        // Should not throw, and should not affect the real owner's unread count.
        service.markRead(principal("someone-else"), notificationId)
        service.unreadCount(principal("cust-1")) shouldBe 1L
    }

    "listForUser pages results and reports the correct total count" {
        val repo = InMemoryNotificationRepository()
        val service = NotificationService(repo, RecordingEmailProvider())
        repeat(5) { i -> service.createFromEvent(payload(eventId = "e$i")) }

        val page = service.listForUser(principal("cust-1"), 1, 2)
        page.notifications shouldHaveSize 2
        page.totalCount shouldBe 5L
    }
})
