package com.parcelpulse.plugins

import com.parcelpulse.api.dto.AssignAgentRequest
import com.parcelpulse.api.dto.CancelShipmentRequest
import com.parcelpulse.api.dto.ChangePasswordRequest
import com.parcelpulse.api.dto.ConfirmPasswordResetRequest
import com.parcelpulse.api.dto.CreatePrivilegedUserRequest
import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.api.dto.CreateWarehouseRequest
import com.parcelpulse.api.dto.LoginRequest
import com.parcelpulse.api.dto.RecordDeliveryAttemptRequest
import com.parcelpulse.api.dto.RegisterRequest
import com.parcelpulse.api.dto.RequestPasswordResetRequest
import com.parcelpulse.api.dto.UpdateProfileRequest
import com.parcelpulse.api.dto.UpdateShipmentStatusRequest
import com.parcelpulse.api.dto.UpdateWarehouseRequest
import com.parcelpulse.api.dto.WarehouseDepartureRequest
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.domain.model.ShipmentStatus
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.requestvalidation.RequestValidation
import io.ktor.server.plugins.requestvalidation.ValidationResult

private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

/** 8+ chars, at least one letter and one digit. Deliberately not stricter than that. */
private fun isStrongEnoughPassword(password: String): Boolean =
    password.length >= 8 && password.any { it.isLetter() } && password.any { it.isDigit() }

private fun invalid(message: String) = ValidationResult.Invalid(message)

fun Application.configureRequestValidation() {
    install(RequestValidation) {
        validate<RegisterRequest> { body ->
            when {
                body.email.isBlank() || !EMAIL_REGEX.matches(body.email) -> invalid("A valid email address is required")
                !isStrongEnoughPassword(body.password) -> invalid("Password must be at least 8 characters and include a letter and a digit")
                body.fullName.isBlank() -> invalid("Full name is required")
                else -> ValidationResult.Valid
            }
        }

        validate<LoginRequest> { body ->
            when {
                body.email.isBlank() -> invalid("Email is required")
                body.password.isBlank() -> invalid("Password is required")
                else -> ValidationResult.Valid
            }
        }

        validate<ChangePasswordRequest> { body ->
            when {
                body.currentPassword.isBlank() -> invalid("Current password is required")
                !isStrongEnoughPassword(body.newPassword) -> invalid("New password must be at least 8 characters and include a letter and a digit")
                body.currentPassword == body.newPassword -> invalid("New password must be different from the current password")
                else -> ValidationResult.Valid
            }
        }

        validate<RequestPasswordResetRequest> { body ->
            if (body.email.isBlank() || !EMAIL_REGEX.matches(body.email)) {
                invalid("A valid email address is required")
            } else {
                ValidationResult.Valid
            }
        }

        validate<ConfirmPasswordResetRequest> { body ->
            when {
                body.token.isBlank() -> invalid("Reset token is required")
                !isStrongEnoughPassword(body.newPassword) -> invalid("New password must be at least 8 characters and include a letter and a digit")
                else -> ValidationResult.Valid
            }
        }

        validate<CreatePrivilegedUserRequest> { body ->
            when {
                body.email.isBlank() || !EMAIL_REGEX.matches(body.email) -> invalid("A valid email address is required")
                !isStrongEnoughPassword(body.password) -> invalid("Password must be at least 8 characters and include a letter and a digit")
                body.fullName.isBlank() -> invalid("Full name is required")
                else -> ValidationResult.Valid
            }
        }

        validate<UpdateProfileRequest> { body ->
            if (body.fullName != null && body.fullName.isBlank()) {
                invalid("Full name cannot be blank")
            } else {
                ValidationResult.Valid
            }
        }

        validate<CreateShipmentRequest> { body ->
            when {
                body.sender.name.isBlank() || body.sender.phoneNumber.isBlank() || body.sender.address.isBlank() ->
                    invalid("Sender name, phone number and address are required")
                body.recipient.name.isBlank() || body.recipient.phoneNumber.isBlank() || body.recipient.address.isBlank() ->
                    invalid("Recipient name, phone number and address are required")
                body.pickupAddress.isBlank() -> invalid("Pickup address is required")
                body.destinationAddress.isBlank() -> invalid("Destination address is required")
                body.packageDescription.isBlank() -> invalid("Package description is required")
                body.weightKg <= 0 -> invalid("weightKg must be a positive number")
                body.dimensions.lengthCm <= 0 || body.dimensions.widthCm <= 0 || body.dimensions.heightCm <= 0 ->
                    invalid("Package dimensions must be positive numbers")
                else -> ValidationResult.Valid
            }
        }

        validate<UpdateShipmentStatusRequest> { body ->
            if (body.expectedVersion < 0) invalid("expectedVersion cannot be negative") else ValidationResult.Valid
        }

        validate<CancelShipmentRequest> { body ->
            when {
                body.reason.isBlank() -> invalid("A cancellation reason is required")
                body.expectedVersion < 0 -> invalid("expectedVersion cannot be negative")
                else -> ValidationResult.Valid
            }
        }

        validate<CreateWarehouseRequest> { body ->
            when {
                body.name.isBlank() -> invalid("Warehouse name is required")
                body.code.isBlank() -> invalid("Warehouse code is required")
                body.address.isBlank() -> invalid("Warehouse address is required")
                else -> ValidationResult.Valid
            }
        }

        validate<UpdateWarehouseRequest> { body ->
            when {
                body.name != null && body.name.isBlank() -> invalid("Warehouse name cannot be blank")
                body.address != null && body.address.isBlank() -> invalid("Warehouse address cannot be blank")
                else -> ValidationResult.Valid
            }
        }

        validate<WarehouseDepartureRequest> { body ->
            when {
                body.targetStatus != ShipmentStatus.IN_TRANSIT && body.targetStatus != ShipmentStatus.OUT_FOR_DELIVERY ->
                    invalid("targetStatus must be IN_TRANSIT or OUT_FOR_DELIVERY")
                body.expectedVersion < 0 -> invalid("expectedVersion cannot be negative")
                else -> ValidationResult.Valid
            }
        }

        validate<AssignAgentRequest> { body ->
            if (body.agentId.isBlank()) invalid("agentId is required") else ValidationResult.Valid
        }

        validate<RecordDeliveryAttemptRequest> { body ->
            when {
                body.outcome == DeliveryOutcome.PICKUP -> invalid("Use the pickup endpoint to record a pickup")
                body.outcome == DeliveryOutcome.FAILED && body.failureReason.isNullOrBlank() ->
                    invalid("failureReason is required when outcome is FAILED")
                body.expectedVersion < 0 -> invalid("expectedVersion cannot be negative")
                else -> ValidationResult.Valid
            }
        }
    }
}
