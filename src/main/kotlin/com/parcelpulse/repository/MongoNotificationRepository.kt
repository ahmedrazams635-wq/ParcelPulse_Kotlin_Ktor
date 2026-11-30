package com.parcelpulse.repository

import com.mongodb.MongoWriteException
import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.Notification
import kotlinx.coroutines.flow.toList

class MongoNotificationRepository(database: MongoDatabase) : NotificationRepository {

    private val collection = database.getCollection<Notification>("notifications")

    override suspend fun insertIfNew(notification: Notification): Notification? = try {
        collection.insertOne(notification)
        notification
    } catch (e: MongoWriteException) {
        if (e.error.code == 11000) null else throw e
    }

    override suspend fun findByRecipient(recipientUserId: String, page: Int, pageSize: Int): NotificationPage {
        val filter = Filters.eq("recipientUserId", recipientUserId)
        val totalCount = collection.countDocuments(filter)
        val notifications = collection.find(filter)
            .sort(Sorts.descending("createdAtEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()
        return NotificationPage(notifications = notifications, totalCount = totalCount)
    }

    override suspend fun countUnread(recipientUserId: String): Long =
        collection.countDocuments(Filters.and(Filters.eq("recipientUserId", recipientUserId), Filters.eq("read", false)))

    override suspend fun markRead(id: String, recipientUserId: String): Boolean {
        val result = collection.updateOne(
            Filters.and(Filters.eq("_id", id), Filters.eq("recipientUserId", recipientUserId)),
            Updates.set("read", true),
        )
        return result.modifiedCount > 0
    }

    override suspend fun countAll(): Long =
        collection.countDocuments()
}
