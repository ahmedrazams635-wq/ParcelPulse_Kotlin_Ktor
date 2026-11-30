package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.Notification
import com.parcelpulse.domain.model.NotificationType
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class NotificationResponse(
    val id: String,
    val type: NotificationType,
    val title: String,
    val message: String,
    val shipmentId: String?,
    val read: Boolean,
    val createdAt: String,
)

fun Notification.toResponse(): NotificationResponse = NotificationResponse(
    id = id,
    type = type,
    title = title,
    message = message,
    shipmentId = shipmentId,
    read = read,
    createdAt = Instant.ofEpochMilli(createdAtEpochMillis).toString(),
)

@Serializable
data class UnreadCountResponse(val unreadCount: Long)
