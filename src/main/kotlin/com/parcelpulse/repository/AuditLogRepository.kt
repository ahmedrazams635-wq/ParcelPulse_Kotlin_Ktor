package com.parcelpulse.repository

import com.parcelpulse.domain.model.AuditLog

data class AuditLogSearchResult(
    val logs: List<AuditLog>,
    val totalCount: Long,
)

interface AuditLogRepository {
    suspend fun insert(log: AuditLog): AuditLog

    /** Any filter left `null` is not applied. Always sorted newest-first. */
    suspend fun search(
        actorUserId: String? = null,
        targetType: String? = null,
        targetId: String? = null,
        action: String? = null,
        page: Int,
        pageSize: Int,
    ): AuditLogSearchResult
}
