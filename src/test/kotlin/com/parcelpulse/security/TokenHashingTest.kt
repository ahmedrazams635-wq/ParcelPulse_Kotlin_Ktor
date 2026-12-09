package com.parcelpulse.security

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class TokenHashingTest : StringSpec({

    "sha256Hex matches the published SHA-256 test vectors" {
        sha256Hex("") shouldBe "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        sha256Hex("abc") shouldBe "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }

    "sha256Hex is deterministic" {
        sha256Hex("refresh-token") shouldBe sha256Hex("refresh-token")
    }

    "sha256Hex changes when the input changes by one character" {
        (sha256Hex("refresh-token") == sha256Hex("refresh-tokeN")) shouldBe false
    }

    "sha256Hex is always 64 lower-case hex characters" {
        listOf("a", "some longer token value", "ünïcödé-tøken").forEach { input ->
            Regex("^[0-9a-f]{64}$").matches(sha256Hex(input)) shouldBe true
        }
    }

    "sha256Hex hashes the UTF-8 encoding of non-ASCII input" {
        // SHA-256 of the UTF-8 bytes of "é" (0xC3 0xA9).
        sha256Hex("é") shouldBe "4a99557e4033c3539de2eb65472017cad5f9557f7a0625a09f1c3f6e2ba69c4c"
    }
})
