package com.parcelpulse.repository

import com.parcelpulse.config.MongoSettings
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.database.ensureIndexes
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.testcontainers.containers.MongoDBContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName

/**
 * Exercises [MongoUserRepository] against a real, ephemeral MongoDB instead of
 * the in-memory fake — specifically to verify the unique-email index actually
 * rejects a duplicate at the database level, and that the case-insensitive
 * search regex behaves against real BSON documents.
 *
 * Requires Docker. NOT executed in the sandbox this project was scaffolded in
 * (no Docker network access there) — see PROJECT_STATUS.md. Run normally with
 * `./gradlew test` on a machine with Docker available.
 */
@Testcontainers
class MongoUserRepositoryIntegrationTest {

    companion object {
        @Container
        private val mongoContainer = MongoDBContainer(DockerImageName.parse("mongo:7.0"))

        private lateinit var factory: MongoDatabaseFactory
        private lateinit var repository: MongoUserRepository

        @BeforeAll
        @JvmStatic
        fun setUp() {
            mongoContainer.start()
            factory = MongoDatabaseFactory(MongoSettings(mongoContainer.connectionString, "parcelpulse_it"))
            repository = MongoUserRepository(factory.database)
            runBlocking { factory.ensureIndexes() }
        }

        @AfterAll
        @JvmStatic
        fun tearDown() {
            factory.close()
            mongoContainer.stop()
        }
    }

    private fun sampleUser(email: String, role: Role = Role.CUSTOMER) = User(
        email = email,
        passwordHash = "irrelevant-for-this-test",
        role = role,
        profile = UserProfile(fullName = email.substringBefore("@")),
        createdAtEpochMillis = System.currentTimeMillis(),
        updatedAtEpochMillis = System.currentTimeMillis(),
    )

    @Test
    fun `insert then findByEmail round-trips the document`() = runBlocking {
        val user = repository.insert(sampleUser("roundtrip@example.com"))
        val found = repository.findById(user.id)
        assertNotNull(found)
        assertEquals("roundtrip@example.com", found!!.email)
    }

    @Test
    fun `the unique index on email rejects a duplicate at the database level`() = runBlocking {
        repository.insert(sampleUser("dup-db@example.com"))

        var threw = false
        try {
            // Bypasses the application-level existsByEmail check on purpose —
            // this is specifically testing the database constraint, which is the
            // last line of defense against a race between two concurrent registrations.
            repository.insert(sampleUser("dup-db@example.com"))
        } catch (e: com.mongodb.MongoWriteException) {
            threw = true
        }
        assertTrue(threw, "expected a duplicate-key write exception from the unique index")
    }

    @Test
    fun `search matches case-insensitively and respects pagination`() = runBlocking {
        repository.insert(sampleUser("searchable.alpha@example.com"))
        repository.insert(sampleUser("searchable.beta@example.com"))

        val result = repository.search(query = "SEARCHABLE", role = null, isActive = null, page = 1, pageSize = 1)
        assertEquals(1, result.users.size)
        assertTrue(result.totalCount >= 2)
    }

    @Test
    fun `findByEmail is case-insensitive via lowercase normalization`() = runBlocking {
        repository.insert(sampleUser("CaseTest@Example.com".lowercase()))
        val found = repository.findByEmail("CASETEST@EXAMPLE.COM")
        assertNotNull(found)
    }

    @Test
    fun `an unknown id returns null rather than throwing`() = runBlocking {
        assertNull(repository.findById("000000000000000000000000"))
    }
}
