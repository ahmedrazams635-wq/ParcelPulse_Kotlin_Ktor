package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `warehouses` collection. [code] is a short, unique, human-assigned identifier
 * (e.g. "WH-NYC-01") — unique-indexed the same way [User.email] is.
 * [managerIds] holds [User.id] values for users with role [Role.WAREHOUSE_MANAGER]
 * who are assigned to this warehouse; a manager may be assigned to more than one.
 */
@Serializable
data class Warehouse(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val name: String,
    val code: String,
    val address: String,
    val isActive: Boolean = true,
    val managerIds: Set<String> = emptySet(),
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)
