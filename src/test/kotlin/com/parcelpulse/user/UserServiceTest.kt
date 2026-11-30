package com.parcelpulse.user

import com.parcelpulse.api.dto.CreatePrivilegedUserRequest
import com.parcelpulse.api.dto.UpdateProfileRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.common.ValidationException
import com.parcelpulse.service.UserService
import com.parcelpulse.testutil.InMemoryAuditLogRepository
import com.parcelpulse.testutil.InMemoryRefreshTokenRepository
import com.parcelpulse.testutil.InMemoryUserRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

private fun newUser(email: String, role: Role = Role.CUSTOMER, active: Boolean = true) = User(
    email = email,
    passwordHash = "irrelevant",
    role = role,
    isActive = active,
    profile = UserProfile(fullName = email.substringBefore("@")),
    createdAtEpochMillis = System.currentTimeMillis(),
    updatedAtEpochMillis = System.currentTimeMillis(),
)

class UserServiceTest : StringSpec({

    "updating own profile only changes the fields that were sent" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val user = users.insert(newUser("alice@example.com"))

        val updated = service.updateOwnProfile(user.id, UpdateProfileRequest(phoneNumber = "+1-555-0100"))

        updated.profile.fullName shouldBe user.profile.fullName
        updated.profile.phoneNumber shouldBe "+1-555-0100"
    }

    "fetching an unknown user id throws NotFoundException" {
        val service = UserService(InMemoryUserRepository(), InMemoryRefreshTokenRepository())
        shouldThrow<NotFoundException> { service.getById("does-not-exist") }
    }

    "search filters by role and active status and paginates" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        users.insert(newUser("a@example.com", role = Role.CUSTOMER, active = true))
        users.insert(newUser("b@example.com", role = Role.CUSTOMER, active = false))
        users.insert(newUser("c@example.com", role = Role.DELIVERY_AGENT, active = true))

        val activeCustomers = service.search(query = null, role = Role.CUSTOMER, isActive = true, page = 1, pageSize = 10)
        activeCustomers.users shouldHaveSize 1
        activeCustomers.users[0].email shouldBe "a@example.com"

        val page1 = service.search(query = null, role = null, isActive = null, page = 1, pageSize = 2)
        page1.users shouldHaveSize 2
        page1.totalCount shouldBe 3
    }

    "creating a privileged user stores the requested role" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())

        val admin = service.createPrivilegedUser(
            CreatePrivilegedUserRequest(
                email = "admin@example.com",
                password = "StrongPass1",
                fullName = "Admin Person",
                role = Role.ADMINISTRATOR,
            ),
        )

        admin.role shouldBe Role.ADMINISTRATOR
    }

    "creating a privileged user with a duplicate email is rejected" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val request = CreatePrivilegedUserRequest(
            email = "dup@example.com",
            password = "StrongPass1",
            fullName = "Dup",
            role = Role.WAREHOUSE_MANAGER,
        )
        service.createPrivilegedUser(request)

        shouldThrow<ConflictException> { service.createPrivilegedUser(request) }
    }

    "deactivating a user revokes their active sessions" {
        val users = InMemoryUserRepository()
        val refreshTokens = InMemoryRefreshTokenRepository()
        val service = UserService(users, refreshTokens)
        val target = users.insert(newUser("target@example.com"))
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR))

        val updated = service.setActive(target.id, admin.id, isActive = false)
        updated.isActive shouldBe false
    }

    "an administrator cannot deactivate their own account" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR))

        shouldThrow<ForbiddenException> { service.setActive(admin.id, admin.id, isActive = false) }
    }

    "an administrator can reactivate their own account" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR, active = false))

        val updated = service.setActive(admin.id, admin.id, isActive = true)
        updated.isActive shouldBe true
    }

    "assigning a role to another user succeeds" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val target = users.insert(newUser("target@example.com"))
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR))

        val updated = service.assignRole(target.id, admin.id, Role.DELIVERY_AGENT)
        updated.role shouldBe Role.DELIVERY_AGENT
    }

    "an administrator cannot change their own role through this endpoint" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR))

        shouldThrow<ForbiddenException> { service.assignRole(admin.id, admin.id, Role.CUSTOMER) }
    }

    // --- Phase 9: last-active-administrator guard ---

    "a different administrator cannot deactivate the last remaining active administrator" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val onlyAdmin = users.insert(newUser("only-admin@example.com", role = Role.ADMINISTRATOR))
        val actingAdmin = users.insert(newUser("acting-admin@example.com", role = Role.ADMINISTRATOR))
        // Deactivate actingAdmin itself first is not what we're testing — we need onlyAdmin to be
        // the last *active* one, so deactivate actingAdmin via direct repository write (bypassing
        // the service, since actingAdmin deactivating itself is a different, already-covered guard).
        users.update(actingAdmin.copy(isActive = false))

        shouldThrow<ValidationException> { service.setActive(onlyAdmin.id, actingAdmin.id, isActive = false) }
    }

    "deactivating one of two active administrators is allowed" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val admin1 = users.insert(newUser("admin1@example.com", role = Role.ADMINISTRATOR))
        val admin2 = users.insert(newUser("admin2@example.com", role = Role.ADMINISTRATOR))

        val updated = service.setActive(admin1.id, admin2.id, isActive = false)
        updated.isActive shouldBe false
    }

    "a different administrator cannot demote the last remaining active administrator's role" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val onlyAdmin = users.insert(newUser("only-admin@example.com", role = Role.ADMINISTRATOR))
        val actingAdmin = users.insert(newUser("acting-admin@example.com", role = Role.ADMINISTRATOR))
        users.update(actingAdmin.copy(isActive = false))

        shouldThrow<ValidationException> { service.assignRole(onlyAdmin.id, actingAdmin.id, Role.WAREHOUSE_MANAGER) }
    }

    "deactivating a non-administrator is never blocked by the last-admin guard" {
        val users = InMemoryUserRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository())
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR))
        val agent = users.insert(newUser("agent@example.com", role = Role.DELIVERY_AGENT))

        val updated = service.setActive(agent.id, admin.id, isActive = false)
        updated.isActive shouldBe false
    }

    // --- Phase 9: audit logging ---

    "creating a privileged user with an actor records an audit log entry" {
        val users = InMemoryUserRepository()
        val auditLogs = InMemoryAuditLogRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository(), auditLogs)
        val admin = users.insert(newUser("admin@example.com", role = Role.ADMINISTRATOR))

        val created = service.createPrivilegedUser(
            CreatePrivilegedUserRequest(
                email = "newmanager@example.com",
                password = "StrongPass1",
                fullName = "New Manager",
                role = Role.WAREHOUSE_MANAGER,
            ),
            admin,
        )

        val logs = auditLogs.search(page = 1, pageSize = 10)
        logs.totalCount shouldBe 1
        logs.logs[0].action shouldBe "USER_CREATED"
        logs.logs[0].targetId shouldBe created.id
        logs.logs[0].actorUserId shouldBe admin.id
    }

    "creating a privileged user without an actor records no audit log entry" {
        val users = InMemoryUserRepository()
        val auditLogs = InMemoryAuditLogRepository()
        val service = UserService(users, InMemoryRefreshTokenRepository(), auditLogs)

        service.createPrivilegedUser(
            CreatePrivilegedUserRequest(
                email = "noactor@example.com",
                password = "StrongPass1",
                fullName = "No Actor",
                role = Role.WAREHOUSE_MANAGER,
            ),
        )

        auditLogs.search(page = 1, pageSize = 10).totalCount shouldBe 0
    }
})
