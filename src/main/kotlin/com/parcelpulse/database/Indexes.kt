package com.parcelpulse.database

import com.mongodb.client.model.IndexOptions
import com.mongodb.client.model.Indexes
import com.parcelpulse.domain.model.DeliveryAssignment
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.LocationUpdate
import com.parcelpulse.domain.model.Notification
import com.parcelpulse.domain.model.OutboxEvent
import com.parcelpulse.domain.model.PasswordResetToken
import com.parcelpulse.domain.model.ProcessedKafkaEvent
import com.parcelpulse.domain.model.RefreshToken
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.Warehouse
import com.parcelpulse.domain.model.WarehouseShipmentRecord
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("com.parcelpulse.database.Indexes")

/**
 * Idempotent index setup, run once at startup. `createIndex` with the same
 * keys/options is a no-op on subsequent runs, so this is safe to call every
 * time the app boots rather than only on first deploy.
 */
suspend fun MongoDatabaseFactory.ensureIndexes() {
    val users = database.getCollection<User>("users")
    users.createIndex(Indexes.ascending("email"), IndexOptions().unique(true))
    users.createIndex(Indexes.ascending("role"))
    users.createIndex(Indexes.ascending("isActive"))

    val refreshTokens = database.getCollection<RefreshToken>("refresh_tokens")
    refreshTokens.createIndex(Indexes.ascending("tokenHash"), IndexOptions().unique(true))
    refreshTokens.createIndex(Indexes.ascending("userId"))

    val resetTokens = database.getCollection<PasswordResetToken>("password_reset_tokens")
    resetTokens.createIndex(Indexes.ascending("tokenHash"), IndexOptions().unique(true))
    resetTokens.createIndex(Indexes.ascending("userId"))

    val shipments = database.getCollection<Shipment>("shipments")
    shipments.createIndex(Indexes.ascending("trackingNumber"), IndexOptions().unique(true))
    shipments.createIndex(Indexes.ascending("customerId"))
    shipments.createIndex(Indexes.ascending("currentWarehouseId"))
    shipments.createIndex(Indexes.ascending("assignedDeliveryAgentId"))
    shipments.createIndex(Indexes.ascending("status"))

    val warehouses = database.getCollection<Warehouse>("warehouses")
    warehouses.createIndex(Indexes.ascending("code"), IndexOptions().unique(true))
    warehouses.createIndex(Indexes.ascending("managerIds"))

    val warehouseShipmentRecords = database.getCollection<WarehouseShipmentRecord>("warehouse_shipment_records")
    warehouseShipmentRecords.createIndex(Indexes.ascending("shipmentId"))
    warehouseShipmentRecords.createIndex(Indexes.ascending("warehouseId", "eventType"))

    val deliveryAssignments = database.getCollection<DeliveryAssignment>("delivery_assignments")
    deliveryAssignments.createIndex(Indexes.ascending("shipmentId"))
    deliveryAssignments.createIndex(Indexes.ascending("deliveryAgentId", "active"))

    val deliveryAttempts = database.getCollection<DeliveryAttempt>("delivery_attempts")
    deliveryAttempts.createIndex(Indexes.ascending("shipmentId"))
    deliveryAttempts.createIndex(Indexes.ascending("deliveryAgentId"))

    // --- Phase 7: tracking ---
    val locationUpdates = database.getCollection<LocationUpdate>("location_updates")
    locationUpdates.createIndex(Indexes.ascending("shipmentId", "recordedAtEpochMillis"))

    // --- Phase 8A: Kafka outbox / idempotent consumption ---
    val outboxEvents = database.getCollection<OutboxEvent>("outbox_events")
    outboxEvents.createIndex(Indexes.ascending("publishedAtEpochMillis", "createdAtEpochMillis"))
    outboxEvents.createIndex(Indexes.ascending("shipmentId"))

    // TTL-free on purpose: processed_kafka_events is small (one doc per event) and is the sole
    // guard against reprocessing a redelivered message, so it is never expired/pruned here.
    val processedKafkaEvents = database.getCollection<ProcessedKafkaEvent>("processed_kafka_events")
    processedKafkaEvents.createIndex(Indexes.ascending("processedAtEpochMillis"))

    // --- Phase 8D: notifications ---
    val notifications = database.getCollection<Notification>("notifications")
    notifications.createIndex(Indexes.ascending("dedupeKey"), IndexOptions().unique(true))
    notifications.createIndex(Indexes.ascending("recipientUserId", "createdAtEpochMillis"))
    notifications.createIndex(Indexes.ascending("recipientUserId", "read"))

    logger.info("MongoDB indexes verified.")
}
