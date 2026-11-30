package com.parcelpulse.api

import com.parcelpulse.api.dto.CreatePrivilegedUserRequest
import com.parcelpulse.api.dto.UpdateProfileRequest
import com.parcelpulse.api.dto.UpdateUserRoleRequest
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.PagedResult
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.plugins.requireRole
import com.parcelpulse.service.UserService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

private const val DEFAULT_PAGE_SIZE = 20

fun Route.userRoutes(userService: UserService) {
    authenticate(AUTH_JWT) {
        route("/users/me") {
            get {
                val principal = call.currentUser()
                val user = userService.getById(principal.userId)
                call.respond(ApiResponse.ok(user.toResponse()))
            }

            patch {
                val principal = call.currentUser()
                val request = call.receive<UpdateProfileRequest>()
                val updated = userService.updateOwnProfile(principal.userId, request)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }
        }

        route("/admin/users") {
            get {
                call.requireRole(Role.ADMINISTRATOR)
                val params = call.request.queryParameters
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                val query = params["query"]
                val role = params["role"]?.let {
                    runCatching { Role.valueOf(it) }.getOrElse {
                        throw ValidationException("Unknown role: ${params["role"]}")
                    }
                }
                val isActive = params["isActive"]?.toBooleanStrictOrNull()

                val result = userService.search(query, role, isActive, page, pageSize)
                val safePage = page.coerceAtLeast(1)
                val safePageSize = pageSize.coerceIn(1, 100)
                val totalPages = if (result.totalCount == 0L) 0 else ((result.totalCount - 1) / safePageSize + 1).toInt()

                call.respond(
                    ApiResponse.ok(
                        PagedResult(
                            items = result.users.map { it.toResponse() },
                            page = safePage,
                            pageSize = safePageSize,
                            totalItems = result.totalCount,
                            totalPages = totalPages,
                        ),
                    ),
                )
            }

            post {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val request = call.receive<CreatePrivilegedUserRequest>()
                if (request.role !in Role.PRIVILEGED) {
                    throw ValidationException("Use /auth/register for CUSTOMER accounts")
                }
                val actor = userService.getById(admin.userId)
                val user = userService.createPrivilegedUser(request, actor)
                call.respond(HttpStatusCode.Created, ApiResponse.ok(user.toResponse()))
            }

            // Phase 9: view a single user's details (list/search above already existed; this was
            // the one missing "view user details" operation from the brief).
            get("/{id}") {
                call.requireRole(Role.ADMINISTRATOR)
                val id = call.parameters["id"]!!
                val user = userService.getById(id)
                call.respond(ApiResponse.ok(user.toResponse()))
            }

            patch("/{id}/activate") {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val targetId = call.parameters["id"]!!
                val actor = userService.getById(admin.userId)
                val updated = userService.setActive(targetId, admin.userId, isActive = true, actor = actor)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            patch("/{id}/deactivate") {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val targetId = call.parameters["id"]!!
                val actor = userService.getById(admin.userId)
                val updated = userService.setActive(targetId, admin.userId, isActive = false, actor = actor)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            patch("/{id}/role") {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val targetId = call.parameters["id"]!!
                val request = call.receive<UpdateUserRoleRequest>()
                val actor = userService.getById(admin.userId)
                val updated = userService.assignRole(targetId, admin.userId, request.role, actor = actor)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }
        }
    }
}
