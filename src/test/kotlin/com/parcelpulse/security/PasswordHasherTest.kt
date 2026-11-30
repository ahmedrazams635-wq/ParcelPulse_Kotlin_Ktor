package com.parcelpulse.security

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PasswordHasherTest : StringSpec({

    "hashing the same password twice produces different hashes (random salt)" {
        val first = PasswordHasher.hash("correct-horse-battery-staple1")
        val second = PasswordHasher.hash("correct-horse-battery-staple1")
        (first == second) shouldBe false
    }

    "a hash verifies against the password that produced it" {
        val hash = PasswordHasher.hash("correct-horse-battery-staple1")
        PasswordHasher.verify("correct-horse-battery-staple1", hash) shouldBe true
    }

    "a hash does not verify against a different password" {
        val hash = PasswordHasher.hash("correct-horse-battery-staple1")
        PasswordHasher.verify("wrong-password-123", hash) shouldBe false
    }

    "verify against a malformed stored hash returns false instead of throwing" {
        PasswordHasher.verify("anything", "not-a-real-bcrypt-hash") shouldBe false
    }
})
