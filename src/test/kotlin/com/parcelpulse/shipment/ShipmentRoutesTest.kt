package com.parcelpulse.shipment

import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.security.PasswordHasher
import com.parcelpulse.testutil.TestAppDependencies
import com.parcelpulse.testutil.testApp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication

private const val SAMPLE_SHIPMENT_BODY = """
    {
      "sender": {"name":"Alice","phoneNumber":"+1-555-0100","address":"1 Sender St"},
      "recipient": {"name":"Bob","phoneNumber":"+1-555-0200","address":"2 Recipient Ave"},
      "pickupAddress": "1 Sender St",
      "destinationAddress": "2 Recipient Ave",
      "packageDescription": "A box of widgets",
      "weightKg": 2.5,
      "dimensions": {"lengthCm": 10, "widthCm": 10, "heightCm": 10}
    }
"""

private suspend fun HttpClient.registerAndLogin(email: String, password: String = "StrongPass1"): String {
    post("/auth/register") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"$password","fullName":"$email"}""")
    }
    val loginResponse = post("/auth/login") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"$password"}""")
    }
    return Regex(""""accessToken":"([^"]+)"""").find(loginResponse.bodyAsText())!!.groupValues[1]
}

private suspend fun HttpClient.loginAs(email: String, password: String): String {
    val loginResponse = post("/auth/login") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"$password"}""")
    }
    return Regex(""""accessToken":"([^"]+)"""").find(loginResponse.bodyAsText())!!.groupValues[1]
}

private fun extractId(json: String): String = Regex(""""id":"([^"]+)"""").find(json)!!.groupValues[1]

class ShipmentRoutesTest : StringSpec({

    "a customer can create a shipment and fetch it back" {
        val deps = TestAppDependencies()
        testApplication {
            application { testApp(deps) }
            val token = client.registerAndLogin("alice@example.com")

            val createResponse = client.post("/shipments") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $token")
                setBody(SAMPLE_SHIPMENT_BODY)
            }
            createResponse.status shouldBe HttpStatusCode.Created
            val body = createResponse.bodyAsText()
            body shouldContain "trackingNumber"

            val getResponse = client.get("/shipments/${extractId(body)}") {
                header("Authorization", "Bearer $token")
            }
            getResponse.status shouldBe HttpStatusCode.OK
        }
    }

    "a customer cannot view another customer's shipment" {
        val deps = TestAppDependencies()
        testApplication {
            application { testApp(deps) }
            val aliceToken = client.registerAndLogin("alice2@example.com")
            val bobToken = client.registerAndLogin("bob2@example.com")

            val createResponse = client.post("/shipments") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $aliceToken")
                setBody(SAMPLE_SHIPMENT_BODY)
            }
            val id = extractId(createResponse.bodyAsText())

            val response = client.get("/shipments/$id") {
                header("Authorization", "Bearer $bobToken")
            }
            response.status shouldBe HttpStatusCode.Forbidden
        }
    }

    "a customer cannot change a shipment's status" {
        val deps = TestAppDependencies()
        testApplication {
            application { testApp(deps) }
            val token = client.registerAndLogin("carol@example.com")

            val createResponse = client.post("/shipments") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $token")
                setBody(SAMPLE_SHIPMENT_BODY)
            }
            val id = extractId(createResponse.bodyAsText())

            val response = client.patch("/shipments/$id/status") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $token")
                setBody("""{"status":"PENDING_PICKUP","expectedVersion":0}""")
            }
            response.status shouldBe HttpStatusCode.Forbidden
        }
    }

    "an administrator can transition a shipment, and a stale version is rejected as a conflict" {
        val deps = TestAppDependencies()
        testApplication {
            application { testApp(deps) }
            val customerToken = client.registerAndLogin("dave@example.com")

            val now = System.currentTimeMillis()
            deps.userRepository.insert(
                User(
                    email = "admin3@example.com",
                    passwordHash = PasswordHasher.hash("AdminPass1"),
                    role = Role.ADMINISTRATOR,
                    profile = UserProfile(fullName = "Admin"),
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                ),
            )
            val adminToken = client.loginAs("admin3@example.com", "AdminPass1")

            val createResponse = client.post("/shipments") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $customerToken")
                setBody(SAMPLE_SHIPMENT_BODY)
            }
            val id = extractId(createResponse.bodyAsText())

            val firstTransition = client.patch("/shipments/$id/status") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $adminToken")
                setBody("""{"status":"PENDING_PICKUP","expectedVersion":0}""")
            }
            firstTransition.status shouldBe HttpStatusCode.OK

            // Same stale expectedVersion again — the shipment has already moved on to version 1.
            val staleTransition = client.patch("/shipments/$id/status") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $adminToken")
                setBody("""{"status":"PICKED_UP","expectedVersion":0}""")
            }
            staleTransition.status shouldBe HttpStatusCode.Conflict
        }
    }

    "an invalid status transition is rejected with 400" {
        val deps = TestAppDependencies()
        testApplication {
            application { testApp(deps) }
            val now = System.currentTimeMillis()
            deps.userRepository.insert(
                User(
                    email = "admin4@example.com",
                    passwordHash = PasswordHasher.hash("AdminPass1"),
                    role = Role.ADMINISTRATOR,
                    profile = UserProfile(fullName = "Admin"),
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                ),
            )
            val adminToken = client.loginAs("admin4@example.com", "AdminPass1")
            val customerToken = client.registerAndLogin("erin@example.com")

            val createResponse = client.post("/shipments") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $customerToken")
                setBody(SAMPLE_SHIPMENT_BODY)
            }
            val id = extractId(createResponse.bodyAsText())

            // CREATED -> DELIVERED is never a legal transition.
            val response = client.patch("/shipments/$id/status") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $adminToken")
                setBody("""{"status":"DELIVERED","expectedVersion":0}""")
            }
            response.status shouldBe HttpStatusCode.BadRequest
        }
    }

    "a customer can cancel their own shipment before pickup" {
        val deps = TestAppDependencies()
        testApplication {
            application { testApp(deps) }
            val token = client.registerAndLogin("frank@example.com")

            val createResponse = client.post("/shipments") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $token")
                setBody(SAMPLE_SHIPMENT_BODY)
            }
            val id = extractId(createResponse.bodyAsText())

            val response = client.post("/shipments/$id/cancel") {
                contentType(ContentType.Application.Json)
                header("Authorization", "Bearer $token")
                setBody("""{"reason":"changed my mind","expectedVersion":0}""")
            }
            response.status shouldBe HttpStatusCode.OK
            response.bodyAsText() shouldContain "CANCELLED"
        }
    }
})
