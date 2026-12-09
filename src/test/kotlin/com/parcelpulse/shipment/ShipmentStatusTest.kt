package com.parcelpulse.shipment

import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.ShipmentStatus.AT_WAREHOUSE
import com.parcelpulse.domain.model.ShipmentStatus.CANCELLED
import com.parcelpulse.domain.model.ShipmentStatus.CREATED
import com.parcelpulse.domain.model.ShipmentStatus.DELIVERED
import com.parcelpulse.domain.model.ShipmentStatus.DELIVERY_FAILED
import com.parcelpulse.domain.model.ShipmentStatus.IN_TRANSIT
import com.parcelpulse.domain.model.ShipmentStatus.OUT_FOR_DELIVERY
import com.parcelpulse.domain.model.ShipmentStatus.PENDING_PICKUP
import com.parcelpulse.domain.model.ShipmentStatus.PICKED_UP
import com.parcelpulse.domain.model.ShipmentStatus.RETURNED
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class ShipmentStatusTest : StringSpec({

    "every status has an entry in the transition table" {
        ShipmentStatus.ALLOWED_TRANSITIONS.keys shouldBe ShipmentStatus.entries.toSet()
    }

    "the happy path from CREATED to DELIVERED is allowed step by step" {
        val happyPath = listOf(CREATED, PENDING_PICKUP, PICKED_UP, IN_TRANSIT, OUT_FOR_DELIVERY, DELIVERED)
        happyPath.zipWithNext().forEach { (from, to) ->
            ShipmentStatus.isAllowedTransition(from, to) shouldBe true
        }
    }

    "skipping steps is rejected" {
        ShipmentStatus.isAllowedTransition(CREATED, DELIVERED) shouldBe false
        ShipmentStatus.isAllowedTransition(CREATED, IN_TRANSIT) shouldBe false
        ShipmentStatus.isAllowedTransition(PENDING_PICKUP, OUT_FOR_DELIVERY) shouldBe false
    }

    "a shipment cannot move to its own current status" {
        ShipmentStatus.entries.forEach { status ->
            ShipmentStatus.isAllowedTransition(status, status) shouldBe false
        }
    }

    "a failed delivery can be retried, returned or cancelled" {
        ShipmentStatus.isAllowedTransition(DELIVERY_FAILED, OUT_FOR_DELIVERY) shouldBe true
        ShipmentStatus.isAllowedTransition(DELIVERY_FAILED, RETURNED) shouldBe true
        ShipmentStatus.isAllowedTransition(DELIVERY_FAILED, CANCELLED) shouldBe true
    }

    "a shipment out for delivery can no longer be cancelled directly" {
        ShipmentStatus.isAllowedTransition(OUT_FOR_DELIVERY, CANCELLED) shouldBe false
    }

    "goods can move back and forth between transit and warehouse" {
        ShipmentStatus.isAllowedTransition(IN_TRANSIT, AT_WAREHOUSE) shouldBe true
        ShipmentStatus.isAllowedTransition(AT_WAREHOUSE, IN_TRANSIT) shouldBe true
    }

    "terminal statuses are exactly DELIVERED, RETURNED and CANCELLED" {
        ShipmentStatus.entries.filter { it.isTerminal }.toSet() shouldBe setOf(DELIVERED, RETURNED, CANCELLED)
    }

    "no transition leaves a terminal status" {
        listOf(DELIVERED, RETURNED, CANCELLED).forEach { terminal ->
            ShipmentStatus.entries.forEach { target ->
                ShipmentStatus.isAllowedTransition(terminal, target) shouldBe false
            }
        }
    }

    "every non-terminal status can eventually reach a terminal status" {
        ShipmentStatus.entries.filterNot { it.isTerminal }.forEach { start ->
            val seen = mutableSetOf(start)
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                ShipmentStatus.ALLOWED_TRANSITIONS.getValue(current).forEach { next ->
                    if (seen.add(next)) queue.addLast(next)
                }
            }
            seen.any { it.isTerminal } shouldBe true
        }
    }
})
