package com.parcelpulse.repository

import com.parcelpulse.domain.model.Notification

data class NotificationPage(
    val notifications: List<Notification>,
    val totalCount: Long,
)

interface NotificationRepository {
    /** Returns the inserted notification, or `null` if [Notification.dedupeKey] already exists (a redelivered event). */
    suspend fun insertIfNew(notification: Notification): Notification?

    suspend fun findByRecipient(recipientUserId: String, page: Int, pageSize: Int): NotificationPage

    suspend fun countUnread(recipientUserId: String): Long

    /** Returns `true` only if the notification existed, belonged to [recipientUserId], and was unread. */
    suspend fun markRead(id: String, recipientUserId: String): Boolean

    /** Platform-wide total — used by the admin dashboard. */
    suspend fun countAll(): Long
}
