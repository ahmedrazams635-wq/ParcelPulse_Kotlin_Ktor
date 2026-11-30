package com.parcelpulse.testutil

import com.parcelpulse.domain.model.AuditLog
import com.parcelpulse.repository.AuditLogRepository
import com.parcelpulse.repository.AuditLogSearchResult
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory fake for [AuditLogRepository], same style/purpose as [InMemoryUserRepository] and
 * siblings — added in Phase 9 alongside the audit-logging feature itself.
 */
class InMemoryAuditLogRepository : AuditLogRepository {
    private val byId = ConcurrentHashMap<String, AuditLog>()

    override suspend fun insert(log: AuditLog): AuditLog {
        byId[log.id] = log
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
        var results = byId.values.toList()
        actorUserId?.let { id -> results = results.filter { it.actorUserId == id } }
        targetType?.let { t -> results = results.filter { it.targetType == t } }
        targetId?.let { id -> results = results.filter { it.targetId == id } }
        action?.let { a -> results = results.filter { it.action == a } }

        val sorted = results.sortedByDescending { it.atEpochMillis }
        val paged = sorted.drop((page - 1) * pageSize).take(pageSize)
        return AuditLogSearchResult(logs = paged, totalCount = sorted.size.toLong())
    }
}
