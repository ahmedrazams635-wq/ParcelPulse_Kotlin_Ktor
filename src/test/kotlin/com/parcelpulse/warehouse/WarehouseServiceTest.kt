package com.parcelpulse.warehouse

import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.api.dto.CreateWarehouseRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.WarehouseService
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import com.parcelpulse.testutil.InMemoryWarehouseShipmentRecordRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

private fun principal(userId: String, role: Role) = UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

private fun sampleShipmentRequest() = CreateShipmentRequest(
    sender = ContactInfo(name = "Alice", phoneNumber = "+1-555-0100", address = "1 Sender St"),
    recipient = ContactInfo(name = "Bob", phoneNumber = "+1-555-0200", address = "2 Recipient Ave"),
    pickupAddress = "1 Sender St",
    destinationAddress = "2 Recipient Ave",
    packageDescription = "A box of widgets",
    weightKg = 2.5,
    dimensions = PackageDimensions(lengthCm = 10.0, widthCm = 10.0, heightCm = 10.0),
)

private class Fixture {
    val shipmentRepository = InMemoryShipmentRepository()
    val warehouseRepository = InMemoryWarehouseRepository()
    val recordRepository = InMemoryWarehouseShipmentRecordRepository()
    val shipmentService = ShipmentService(shipmentRepository, warehouseRepository)
    val warehouseService = WarehouseService(warehouseRepository, shipmentRepository, recordRepository, shipmentService)
}

class WarehouseServiceTest : StringSpec({

    "creating a warehouse with a duplicate code is rejected" {
        val f = Fixture()
        f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-01", "1 Main St"))
        shouldThrow<ConflictException> {
            f.warehouseService.createWarehouse(CreateWarehouseRequest("Other", "wh-01", "2 Other St"))
        }
    }

    "an assigned manager, but not an unassigned one, can record an arrival" {
        val f = Fixture()
        val warehouse = f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-02", "1 Main St"))
        val assigned = f.warehouseService.assignManagers(warehouse.id, setOf("mgr-1"))
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())

        shouldThrow<ForbiddenException> {
            f.warehouseService.recordArrival(principal("mgr-2", Role.WAREHOUSE_MANAGER), assigned.id, shipment.id, shipment.version, null)
        }

        val updated = f.warehouseService.recordArrival(
            principal("mgr-1", Role.WAREHOUSE_MANAGER),
            assigned.id,
            shipment.id,
            shipment.version,
            "arrived safely",
        )
        updated.status shouldBe ShipmentStatus.AT_WAREHOUSE
        updated.currentWarehouseId shouldBe assigned.id
    }

    "arrival at an inactive warehouse is rejected" {
        val f = Fixture()
        val warehouse = f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-03", "1 Main St"))
        f.warehouseService.setActive(warehouse.id, isActive = false)
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())

        shouldThrow<ValidationException> {
            f.warehouseService.recordArrival(principal("admin-1", Role.ADMINISTRATOR), warehouse.id, shipment.id, shipment.version, null)
        }
    }

    "departure moves a shipment out of the warehouse and into the outgoing log" {
        val f = Fixture()
        val warehouse = f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-04", "1 Main St"))
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)

        val arrived = f.warehouseService.recordArrival(admin, warehouse.id, shipment.id, shipment.version, null)
        val departed = f.warehouseService.recordDeparture(
            admin,
            warehouse.id,
            shipment.id,
            ShipmentStatus.IN_TRANSIT,
            arrived.version,
            "on the truck",
        )

        departed.status shouldBe ShipmentStatus.IN_TRANSIT
        departed.currentWarehouseId shouldBe null

        val outgoing = f.warehouseService.getInventory(admin, warehouse.id, incoming = false, 1, 10)
        outgoing.shipments.map { it.id } shouldHaveSize 1
    }

    "departure is rejected for a shipment that is not currently at this warehouse" {
        val f = Fixture()
        val warehouse = f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-05", "1 Main St"))
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)

        shouldThrow<ValidationException> {
            f.warehouseService.recordDeparture(admin, warehouse.id, shipment.id, ShipmentStatus.IN_TRANSIT, shipment.version, null)
        }
    }

    "warehouse statistics reflect arrivals and departures" {
        val f = Fixture()
        val warehouse = f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-06", "1 Main St"))
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)

        val arrived = f.warehouseService.recordArrival(admin, warehouse.id, shipment.id, shipment.version, null)
        f.warehouseService.recordDeparture(admin, warehouse.id, shipment.id, ShipmentStatus.OUT_FOR_DELIVERY, arrived.version, null)

        val stats = f.warehouseService.getStatistics(admin, warehouse.id)
        stats.totalArrivals shouldBe 1
        stats.totalDepartures shouldBe 1
        stats.currentShipmentCount shouldBe 0
    }

    "a shipment's full warehouse history is visible to its owning customer" {
        val f = Fixture()
        val warehouse = f.warehouseService.createWarehouse(CreateWarehouseRequest("Main", "WH-07", "1 Main St"))
        val customer = principal("cust-1", Role.CUSTOMER)
        val shipment = f.shipmentService.createShipment(customer, sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        f.warehouseService.recordArrival(admin, warehouse.id, shipment.id, shipment.version, null)

        val history = f.warehouseService.getShipmentWarehouseHistory(customer, shipment.id)
        history shouldHaveSize 1
    }
})
