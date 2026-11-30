package com.parcelpulse.database

import com.mongodb.ConnectionString
import com.mongodb.MongoClientSettings
import com.mongodb.kotlin.coroutine.client.MongoClient
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.config.MongoSettings
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.bson.Document
import org.bson.codecs.configuration.CodecRegistries
import org.bson.codecs.kotlinx.KotlinSerializerCodecProvider
import org.slf4j.LoggerFactory

/**
 * Owns the single [MongoClient] for the process. Created once at startup
 * (see Databases.kt plugin) and closed on shutdown.
 */
class MongoDatabaseFactory(settings: MongoSettings) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(MongoDatabaseFactory::class.java)

    private val codecRegistry = CodecRegistries.fromRegistries(
        CodecRegistries.fromProviders(KotlinSerializerCodecProvider()),
        MongoClientSettings.getDefaultCodecRegistry(),
    )

    private val clientSettings = MongoClientSettings.builder()
        .applyConnectionString(ConnectionString(settings.connectionString))
        .codecRegistry(codecRegistry)
        .build()

    val client: MongoClient = MongoClient.create(clientSettings)

    val database: MongoDatabase = client.getDatabase(settings.databaseName)

    /**
     * Runs the server's `ping` command with a short timeout. Used by the
     * `/health/ready` endpoint — a readiness probe must not hang forever if
     * Mongo is unreachable.
     */
    suspend fun ping(): Boolean = try {
        withTimeoutOrNull(2_000) {
            database.runCommand(Document("ping", 1))
            true
        } ?: false
    } catch (e: TimeoutCancellationException) {
        false
    } catch (e: Exception) {
        logger.warn("Mongo ping failed: {}", e.message)
        false
    }

    override fun close() {
        client.close()
    }
}
