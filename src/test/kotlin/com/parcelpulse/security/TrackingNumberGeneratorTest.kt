package com.parcelpulse.security

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class TrackingNumberGeneratorTest : StringSpec({

    val format = Regex("^PP-[A-HJ-NP-Z2-9]{10}$")

    "a tracking number is the PP- prefix followed by ten unambiguous characters" {
        format.matches(TrackingNumberGenerator.generate()) shouldBe true
    }

    "tracking numbers never contain the ambiguous characters 0, O, 1 or I" {
        repeat(2_000) {
            val randomPart = TrackingNumberGenerator.generate().removePrefix("PP-")
            randomPart.none { it in "0O1I" } shouldBe true
        }
    }

    "generated tracking numbers do not repeat" {
        val numbers = List(5_000) { TrackingNumberGenerator.generate() }
        numbers.toSet().size shouldBe numbers.size
    }
})
