package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.AuditLog
import kotlinx.coroutines.flow.toList
import org.bson.conversions.Bson

class MongoAuditLogRepository(database: MongoDatabase) : AuditLogRepository {

    private val collection = database.getCollection<AuditLog>("audit_logs")

    override suspend fun insert(log: AuditLog): AuditLog {
        collection.insertOne(log)
        return log
    }

    override suspend fun search(
        actorUserId: String?,
        targetType: String?,
        targetId: String?,
        action: String?,
        page: Int,
        pageSize: Int,
    ): AuditLogSearchResult {
        val filters = mutableListOf<Bson>()
        actorUserId?.let { filters += Filters.eq("actorUserId", it) }
        targetType?.let { filters += Filters.eq("targetType", it) }
        targetId?.let { filters += Filters.eq("targetId", it) }
        action?.let { filters += Filters.eq("action", it) }

        val filter: Bson = if (filters.isEmpty()) Filters.empty() else Filters.and(filters)

        val totalCount = collection.countDocuments(filter)
        val logs = collection.find(filter)
            .sort(Sorts.descending("atEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()

        return AuditLogSearchResult(logs = logs, totalCount = totalCount)
    }
}
