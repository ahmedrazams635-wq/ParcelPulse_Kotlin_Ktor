package com.parcelpulse.auth

import com.parcelpulse.config.AppConfig
import com.parcelpulse.configureApp
import com.parcelpulse.config.JwtSettings
import com.parcelpulse.config.MongoSettings
import com.parcelpulse.config.ServerSettings
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.security.JwtService
import com.parcelpulse.service.AuthService
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.UserService
import com.parcelpulse.service.WarehouseService
import com.parcelpulse.testutil.InMemoryDeliveryAssignmentRepository
import com.parcelpulse.testutil.InMemoryDeliveryAttemptRepository
import com.parcelpulse.testutil.InMemoryPasswordResetTokenRepository
import com.parcelpulse.testutil.InMemoryRefreshTokenRepository
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryUserRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import com.parcelpulse.testutil.InMemoryWarehouseShipmentRecordRepository
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication

/**
 * End-to-end through the real Ktor pipeline (serialization, request validation,
 * status pages, JWT auth, RBAC) with in-memory repositories standing in for
 * MongoDB. [MongoDatabaseFactory] is still constructed (routing needs an
 * instance for `/health/ready`) but never exercised here, so it never needs an
 * actual MongoDB connection.
 */
private fun Application.testApp(isDevelopment: Boolean = true) {
    val appConfig = AppConfig(
        mongo = MongoSettings("mongodb://localhost:27017", "parcelpulse-test"),
        jwt = JwtSettings(
            secret = "test-secret-only-used-in-route-tests-not-for-real-use",
            issuer = "parcelpulse-test",
            audience = "parcelpulse-test-clients",
            realm = "ParcelPulse Test",
            accessTokenExpiryMinutes = 15,
            refreshTokenExpiryDays = 30,
        ),
        server = ServerSettings(isDevelopment = isDevelopment),
    )

    val mongoDatabaseFactory = MongoDatabaseFactory(appConfig.mongo)
    val userRepository = InMemoryUserRepository()
    val refreshTokenRepository = InMemoryRefreshTokenRepository()
    val resetTokenRepository = InMemoryPasswordResetTokenRepository()
    val jwtService = JwtService(appConfig.jwt)

    val authService = AuthService(userRepository, refreshTokenRepository, resetTokenRepository, jwtService)
    val userService = UserService(userRepository, refreshTokenRepository)

    val shipmentRepository = InMemoryShipmentRepository()
    val warehouseRepository = InMemoryWarehouseRepository()
    val warehouseShipmentRecordRepository = InMemoryWarehouseShipmentRecordRepository()
    val deliveryAssignmentRepository = InMemoryDeliveryAssignmentRepository()
    val deliveryAttemptRepository = InMemoryDeliveryAttemptRepository()
    val shipmentService = ShipmentService(shipmentRepository, warehouseRepository)
    val warehouseService = WarehouseService(warehouseRepository, shipmentRepository, warehouseShipmentRecordRepository, shipmentService)
    val deliveryService = DeliveryService(
        shipmentRepository,
        shipmentService,
        deliveryAssignmentRepository,
        deliveryAttemptRepository,
        userRepository,
    )

    configureApp(appConfig, mongoDatabaseFactory, authService, userService, shipmentService, warehouseService, deliveryService)
}

class AuthRoutesTest : StringSpec({

    "registering then fetching /auth/me with the returned access token works" {
        testApplication {
            application { testApp() }

            client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"jane@example.com","password":"StrongPass1","fullName":"Jane Doe"}""")
            }

            val loginResponse = client.post("/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"jane@example.com","password":"StrongPass1"}""")
            }
            loginResponse.status shouldBe HttpStatusCode.OK
            val accessToken = Regex(""""accessToken":"([^"]+)"""").find(loginResponse.bodyAsText())!!.groupValues[1]

            val meResponse = client.get("/auth/me") {
                header("Authorization", "Bearer $accessToken")
            }
            meResponse.status shouldBe HttpStatusCode.OK
            meResponse.bodyAsText() shouldContain "jane@example.com"
        }
    }

    "a request with no Authorization header is rejected as unauthorized" {
        testApplication {
            application { testApp() }
            val response = client.get("/auth/me")
            response.status shouldBe HttpStatusCode.Unauthorized
        }
    }

    "a request with a malformed bearer token is rejected as unauthorized" {
        testApplication {
            application { testApp() }
            val response = client.get("/auth/me") {
                header("Authorization", "Bearer not-a-real-jwt")
            }
            response.status shouldBe HttpStatusCode.Unauthorized
        }
    }

    "registering the same email twice returns 409 Conflict" {
        testApplication {
            application { testApp() }
            val body = """{"email":"dup@example.com","password":"StrongPass1","fullName":"Dup"}"""

            client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            val second = client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            second.status shouldBe HttpStatusCode.Conflict
        }
    }

    "registering with a weak password is rejected with 400 before touching the database" {
        testApplication {
            application { testApp() }
            val response = client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"weak@example.com","password":"short","fullName":"Weak"}""")
            }
            response.status shouldBe HttpStatusCode.BadRequest
        }
    }

    "a customer cannot access an admin-only route" {
        testApplication {
            application { testApp() }

            client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"customer@example.com","password":"StrongPass1","fullName":"Cust"}""")
            }
            val loginResponse = client.post("/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"customer@example.com","password":"StrongPass1"}""")
            }
            val accessToken = Regex(""""accessToken":"([^"]+)"""").find(loginResponse.bodyAsText())!!.groupValues[1]

            val response = client.get("/admin/users") {
                header("Authorization", "Bearer $accessToken")
            }
            response.status shouldBe HttpStatusCode.Forbidden
        }
    }

    "wrong login credentials return 401, not 404 or 500" {
        testApplication {
            application { testApp() }
            val response = client.post("/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"nobody@example.com","password":"whatever1"}""")
            }
            response.status shouldBe HttpStatusCode.Unauthorized
        }
    }
})
