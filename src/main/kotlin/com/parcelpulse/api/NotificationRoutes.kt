package com.parcelpulse.api

import com.parcelpulse.api.dto.UnreadCountResponse
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.PagedResult
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.service.NotificationService
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.route

private const val DEFAULT_PAGE_SIZE = 20

/** Every endpoint here is implicitly "my own notifications" — there is no cross-user notification read. */
fun Route.notificationRoutes(notificationService: NotificationService) {
    authenticate(AUTH_JWT) {
        route("/notifications") {
            get {
                val principal = call.currentUser()
                val params = call.request.queryParameters
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE

                val result = notificationService.listForUser(principal, page, pageSize)
                val safePage = page.coerceAtLeast(1)
                val safePageSize = pageSize.coerceIn(1, 100)
                val totalPages = if (result.totalCount == 0L) 0 else ((result.totalCount - 1) / safePageSize + 1).toInt()

                call.respond(
                    ApiResponse.ok(
                        PagedResult(
                            items = result.notifications.map { it.toResponse() },
                            page = safePage,
                            pageSize = safePageSize,
                            totalItems = result.totalCount,
                            totalPages = totalPages,
                        ),
                    ),
                )
            }

            get("/unread-count") {
                val principal = call.currentUser()
                call.respond(ApiResponse.ok(UnreadCountResponse(notificationService.unreadCount(principal))))
            }

            patch("/{id}/read") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                notificationService.markRead(principal, id)
                call.respond(ApiResponse.ok())
            }
        }
    }
}
