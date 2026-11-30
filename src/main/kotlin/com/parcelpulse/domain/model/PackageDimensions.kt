package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class PackageDimensions(
    val lengthCm: Double,
    val widthCm: Double,
    val heightCm: Double,
)
