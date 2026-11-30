package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `audit_logs` collection — an append-only record of administrative actions, per the Phase 9
 * brief ("Record important administrative actions: Actor, Action, Target, Timestamp, Relevant
 * safe metadata"). Constructed only from [com.parcelpulse.service.UserService] and
 * [com.parcelpulse.service.WarehouseService]'s own mutating methods (the only two places a
 * privileged write happens today) — never from a route handler directly, so an entry can never be
 * forged by a caller supplying arbitrary metadata.
 *
 * [metadata] must never contain a password, JWT secret, access token, or reset token — see the
 * call sites, which only ever pass already-public identifiers (role names, ids, before/after
 * booleans). This is a hand-maintained invariant (there is no runtime scrubber), the same way
 * [com.parcelpulse.plugins.StatusPages] already relies on handlers never leaking internals in an
 * error message — reviewed as part of the Phase 10 security pass (see docs/security.md).
 */
@Serializable
data class AuditLog(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val actorUserId: String,
    val actorEmail: String,
    val action: String,
    val targetType: String,
    val targetId: String,
    val metadata: Map<String, String> = emptyMap(),
    val atEpochMillis: Long,
)
