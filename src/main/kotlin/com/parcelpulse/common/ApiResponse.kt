package com.parcelpulse.common

import kotlinx.serialization.Serializable

/**
 * Every API response body uses this envelope so clients can rely on one
 * shape whether a call succeeded or failed.
 */
@Serializable
data class ApiResponse<T>(
    val success: Boolean,
    val data: T? = null,
    val error: ApiError? = null,
) {
    companion object {
        fun <T> ok(data: T): ApiResponse<T> = ApiResponse(success = true, data = data)

        fun ok(): ApiResponse<Unit> = ApiResponse(success = true, data = Unit)

        // Typed as ApiResponse<Unit> (not ApiResponse<Nothing>) on purpose: kotlinx.serialization
        // has no serializer for Nothing, and this value is always sent through
        // ContentNegotiation, which needs one even though `data` is always null here.
        fun fail(code: String, message: String, details: Map<String, String>? = null): ApiResponse<Unit> =
            ApiResponse(success = false, data = null, error = ApiError(code, message, details))
    }
}

@Serializable
data class ApiError(
    val code: String,
    val message: String,
    val details: Map<String, String>? = null,
)

@Serializable
data class PagedResult<T>(
    val items: List<T>,
    val page: Int,
    val pageSize: Int,
    val totalItems: Long,
    val totalPages: Int,
)
