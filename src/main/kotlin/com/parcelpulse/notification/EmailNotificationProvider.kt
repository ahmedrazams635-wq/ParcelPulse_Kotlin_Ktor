package com.parcelpulse.notification

import org.slf4j.LoggerFactory

/**
 * Optional email delivery for a notification. Deliberately a thin abstraction with no real email
 * credentials required anywhere in this project (per the Phase 8 brief) — [ConsoleEmailProvider]
 * is the only implementation wired up, and it just logs. A real provider (SES, SendGrid, ...)
 * would implement this interface and be swapped in via environment-based configuration; nothing
 * else in the notification pipeline would need to change.
 */
interface EmailNotificationProvider {
    suspend fun send(toUserId: String, subject: String, body: String)
}

/**
 * Safe default for every environment, development included: logs what *would* have been sent
 * instead of sending anything. [com.parcelpulse.service.NotificationService] always persists the
 * in-app notification first and treats this as best-effort on top — a logging failure here must
 * never be treated as a failure to notify the user.
 */
class ConsoleEmailProvider : EmailNotificationProvider {
    private val logger = LoggerFactory.getLogger(ConsoleEmailProvider::class.java)

    override suspend fun send(toUserId: String, subject: String, body: String) {
        logger.info("[email-dev-mode] would send to user {}: subject='{}' body='{}'", toUserId, subject, body)
    }
}
