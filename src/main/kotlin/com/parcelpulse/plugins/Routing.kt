package com.parcelpulse.plugins

import com.parcelpulse.api.adminRoutes
import com.parcelpulse.api.analyticsRoutes
import com.parcelpulse.api.authRoutes
import com.parcelpulse.api.deliveryRoutes
import com.parcelpulse.api.healthRoutes
import com.parcelpulse.api.notificationRoutes
import com.parcelpulse.api.shipmentRoutes
import com.parcelpulse.api.trackingRoutes
import com.parcelpulse.api.userRoutes
import com.parcelpulse.api.warehouseRoutes
import com.parcelpulse.config.AppConfig
import com.parcelpulse.config.RateLimitSettings
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.ratelimit.RateLimiter
import com.parcelpulse.service.AdminService
import com.parcelpulse.service.AnalyticsService
import com.parcelpulse.service.AuthService
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.NotificationService
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.TrackingService
import com.parcelpulse.service.UserService
import com.parcelpulse.service.WarehouseService
import io.ktor.server.application.Application
import io.ktor.server.routing.routing

/**
 * [trackingService]/[notificationService]/[analyticsService]/[adminService] are nullable: a
 * `null` means the caller (see [com.parcelpulse.configureApp]) didn't build one — true for every
 * existing test fixture — in which case that feature's routes are simply not registered, rather
 * than registered with a handler that would NPE on first request. Production startup
 * (`Application.module()`) always passes all four.
 */
fun Application.configureRouting(
    appConfig: AppConfig,
    mongoDatabaseFactory: MongoDatabaseFactory,
    authService: AuthService,
    userService: UserService,
    shipmentService: ShipmentService,
    warehouseService: WarehouseService,
    deliveryService: DeliveryService,
    trackingService: TrackingService? = null,
    notificationService: NotificationService? = null,
    analyticsService: AnalyticsService? = null,
    rateLimiter: RateLimiter? = null,
    rateLimitSettings: RateLimitSettings = RateLimitSettings(),
    adminService: AdminService? = null,
) {
    routing {
        healthRoutes(mongoDatabaseFactory)
        authRoutes(authService, appConfig.server.isDevelopment, rateLimiter, rateLimitSettings)
        userRoutes(userService)
        shipmentRoutes(shipmentService, warehouseService, deliveryService, rateLimiter, rateLimitSettings)
        warehouseRoutes(warehouseService, userService)
        deliveryRoutes(deliveryService)
        if (trackingService != null) {
            trackingRoutes(trackingService, rateLimiter, rateLimitSettings)
        }
        if (notificationService != null) {
            notificationRoutes(notificationService)
        }
        if (analyticsService != null) {
            analyticsRoutes(analyticsService)
        }
        if (adminService != null) {
            adminRoutes(adminService)
        }
    }
}
