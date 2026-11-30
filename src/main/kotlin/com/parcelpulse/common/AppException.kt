package com.parcelpulse.common

import io.ktor.http.HttpStatusCode

/**
 * Base for all expected, handled failures. [StatusPages] (see plugins/StatusPages.kt)
 * catches this hierarchy and turns it into a consistent [ApiResponse] — nothing
 * else should need to catch these by hand in a route.
 */
sealed class AppException(
    val status: HttpStatusCode,
    val code: String,
    message: String,
    val details: Map<String, String>? = null,
) : RuntimeException(message)

class ValidationException(message: String, details: Map<String, String>? = null) :
    AppException(HttpStatusCode.BadRequest, "VALIDATION_ERROR", message, details)

class NotFoundException(message: String) :
    AppException(HttpStatusCode.NotFound, "NOT_FOUND", message)

class UnauthorizedException(message: String = "Authentication required") :
    AppException(HttpStatusCode.Unauthorized, "UNAUTHORIZED", message)

class ForbiddenException(message: String = "You do not have permission to perform this action") :
    AppException(HttpStatusCode.Forbidden, "FORBIDDEN", message)

class ConflictException(message: String) :
    AppException(HttpStatusCode.Conflict, "CONFLICT", message)

class InvalidCredentialsException(message: String = "Invalid email or password") :
    AppException(HttpStatusCode.Unauthorized, "INVALID_CREDENTIALS", message)

class TooManyRequestsException(message: String = "Too many requests — please try again later") :
    AppException(HttpStatusCode.TooManyRequests, "TOO_MANY_REQUESTS", message)
