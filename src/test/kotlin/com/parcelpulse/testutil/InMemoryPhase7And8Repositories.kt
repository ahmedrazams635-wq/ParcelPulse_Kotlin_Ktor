package com.parcelpulse.testutil

import com.parcelpulse.domain.model.LocationUpdate
import com.parcelpulse.domain.model.Notification
import com.parcelpulse.domain.model.OutboxEvent
import com.parcelpulse.repository.LocationUpdateRepository
import com.parcelpulse.repository.NotificationPage
import com.parcelpulse.repository.NotificationRepository
import com.parcelpulse.repository.OutboxEventRepository
import com.parcelpulse.repository.ProcessedKafkaEventRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory fakes for the Phase 7/8 collections, same style/purpose as
 * [InMemoryShipmentRepository] and siblings — real (if simplified) behaviour over a
 * ConcurrentHashMap so service tests exercise real control flow (including the
 * duplicate/idempotency checks) without a running MongoDB.
 */
class InMemoryLocationUpdateRepository : LocationUpdateRepository {
    private val byId = ConcurrentHashMap<String, LocationUpdate>()

    override suspend fun insert(update: LocationUpdate): LocationUpdate {
        byId[update.id] = update
        return update
    }

    override suspend fun findByShipmentId(shipmentId: String): List<LocationUpdate> =
        byId.values.filter { it.shipmentId == shipmentId }.sortedBy { it.recordedAtEpochMillis }

    override suspend fun findLatestForShipment(shipmentId: String): LocationUpdate? =
        byId.values.filter { it.shipmentId == shipmentId }.maxByOrNull { it.recordedAtEpochMillis }
}

/** Mirrors [com.parcelpulse.repository.MongoNotificationRepository]'s unique-`dedupeKey` rejection. */
class InMemoryNotificationRepository : NotificationRepository {
    private val byId = ConcurrentHashMap<String, Notification>()

    override suspend fun insertIfNew(notification: Notification): Notification? {
        val alreadyExists = byId.values.any { it.dedupeKey == notification.dedupeKey }
        if (alreadyExists) return null
        byId[notification.id] = notification
        return notification
    }

    override suspend fun findByRecipient(recipientUserId: String, page: Int, pageSize: Int): NotificationPage {
        val sorted = byId.values.filter { it.recipientUserId == recipientUserId }.sortedByDescending { it.createdAtEpochMillis }
        val paged = sorted.drop((page - 1) * pageSize).take(pageSize)
        return NotificationPage(notifications = paged, totalCount = sorted.size.toLong())
    }

    override suspend fun countUnread(recipientUserId: String): Long =
        byId.values.count { it.recipientUserId == recipientUserId && !it.read }.toLong()

    override suspend fun markRead(id: String, recipientUserId: String): Boolean {
        val existing = byId[id] ?: return false
        if (existing.recipientUserId != recipientUserId) return false
        if (existing.read) return false
        byId[id] = existing.copy(read = true)
        return true
    }

    override suspend fun countAll(): Long = byId.size.toLong()
}

class InMemoryOutboxEventRepository : OutboxEventRepository {
    private val byId = ConcurrentHashMap<String, OutboxEvent>()

    override suspend fun insert(event: OutboxEvent): OutboxEvent {
        byId[event.id] = event
        return event
    }

    override suspend fun findUnpublished(limit: Int): List<OutboxEvent> =
        byId.values.filter { it.publishedAtEpochMillis == null }
            .sortedBy { it.createdAtEpochMillis }
            .take(limit)

    override suspend fun markPublished(id: String, publishedAtEpochMillis: Long): Boolean {
        val existing = byId[id] ?: return false
        byId[id] = existing.copy(publishedAtEpochMillis = publishedAtEpochMillis)
        return true
    }

    override suspend fun incrementAttempts(id: String): Boolean {
        val existing = byId[id] ?: return false
        byId[id] = existing.copy(publishAttempts = existing.publishAttempts + 1)
        return true
    }

    /** Test-only helper — not on the interface — for asserting on everything written so far. */
    fun all(): List<OutboxEvent> = byId.values.sortedBy { it.createdAtEpochMillis }
}

/** Mirrors [com.parcelpulse.repository.MongoProcessedKafkaEventRepository]'s unique-`_id` rejection. */
class InMemoryProcessedKafkaEventRepository : ProcessedKafkaEventRepository {
    private val claimed = ConcurrentHashMap.newKeySet<String>()

    override suspend fun tryMarkProcessed(eventId: String): Boolean = claimed.add(eventId)
}
