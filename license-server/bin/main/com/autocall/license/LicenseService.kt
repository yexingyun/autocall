package com.autocall.license

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Service
class LicenseService(
    private val jdbc: JdbcTemplate,
    private val random: SecureRandom,
    private val clock: Clock,
    @param:Value("\${app.license-key-pepper}") private val licenseKeyPepper: String,
) {
    fun account(actor: ActorPrincipal): AccountResponse = jdbc.query(
        "SELECT id, login_name, status, role FROM app_users WHERE id = ?",
        { result, _ ->
            AccountResponse(
                result.getObject("id", UUID::class.java),
                result.getString("login_name"),
                result.getString("status"),
                result.getString("role"),
            )
        },
        actor.userId,
    ).firstOrNull() ?: throw ApiException(
        "USER_NOT_FOUND",
        HttpStatus.NOT_FOUND,
        "The signed-in account was not found.",
    )

    fun status(actor: ActorPrincipal): LicenseStatusResponse {
        val now = Instant.now(clock)
        val state = jdbc.query(
            """
            SELECT s.expires_at, s.source AS license_type
            FROM license_state s
            WHERE s.user_id = ?
            """.trimIndent(),
            { result, _ ->
                result.getTimestamp("expires_at").toInstant() to result.getString("license_type")
            },
            actor.userId,
        ).firstOrNull()
        return LicenseStatusResponse(
            active = state?.first?.isAfter(now) == true,
            licenseType = state?.second,
            expiresAt = state?.first,
            serverTime = now,
        )
    }

    fun history(actor: ActorPrincipal): List<LicenseHistoryResponse> = jdbc.query(
        """
        SELECT source, starts_at, expires_at, created_at
        FROM license_events
        WHERE user_id = ?
        ORDER BY created_at DESC, id DESC
        """.trimIndent(),
        { result, _ ->
            LicenseHistoryResponse(
                result.getString("source"),
                result.getTimestamp("starts_at").toInstant(),
                result.getTimestamp("expires_at").toInstant(),
                result.getTimestamp("created_at").toInstant(),
            )
        },
        actor.userId,
    )

    @Transactional
    fun redeem(actor: ActorPrincipal, request: RedeemRequest): RedeemResponse {
        val key = normalizeKey(request.licenseKey)
        val keyHash = Crypto.cardHash(licenseKeyPepper, key)
        val card = jdbc.query(
            """
            SELECT k.id, k.status, k.redeemed_by_user_id, p.duration_seconds
            FROM license_keys k
            JOIN plans p ON p.id = k.plan_id
            WHERE k.key_hash = ?
            FOR UPDATE OF k
            """.trimIndent(),
            { result, _ ->
                RedeemableKey(
                    result.getObject("id", UUID::class.java),
                    result.getString("status"),
                    result.getObject("redeemed_by_user_id", UUID::class.java),
                    result.getLong("duration_seconds"),
                )
            },
            keyHash,
        ).firstOrNull() ?: throw ApiException("KEY_INVALID", HttpStatus.NOT_FOUND, "This card key is invalid.")

        if (card.status == "REDEEMED") {
            if (card.redeemedByUserId == actor.userId) {
                val expiry = jdbc.query(
                    "SELECT expires_at FROM license_state WHERE user_id = ?",
                    { result, _ -> result.getTimestamp(1).toInstant() },
                    actor.userId,
                ).firstOrNull()
                if (expiry != null) return RedeemResponse(expiry, Instant.now(clock))
            }
            throw ApiException("KEY_ALREADY_REDEEMED", HttpStatus.CONFLICT, "This card key has already been redeemed.")
        }
        if (card.status == "FROZEN" || card.status == "EXPIRED") {
            throw ApiException("KEY_UNAVAILABLE", HttpStatus.CONFLICT, "This card key is not available.")
        }
        val now = Instant.now(clock)
        val currentExpiry = jdbc.query(
            "SELECT expires_at FROM license_state WHERE user_id = ? FOR UPDATE",
            { result, _ -> result.getTimestamp(1).toInstant() },
            actor.userId,
        ).firstOrNull()
        val period = LicensePeriods.extend(currentExpiry, now, card.durationSeconds)
        val startsAt = period.startsAt
        val expiresAt = period.expiresAt

        jdbc.update(
            """
            INSERT INTO license_state(user_id, source, expires_at, updated_at)
            VALUES (?, 'CARD', ?, ?)
            ON CONFLICT (user_id) DO UPDATE SET
                source = EXCLUDED.source,
                expires_at = EXCLUDED.expires_at,
                updated_at = EXCLUDED.updated_at
            """.trimIndent(),
            actor.userId,
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        jdbc.update(
            """
            INSERT INTO license_events(id, user_id, source, source_id, starts_at, expires_at, created_at)
            VALUES (?, ?, 'CARD', ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            actor.userId,
            card.id,
            startsAt.toDatabaseTime(),
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        val changed = jdbc.update(
            """
            UPDATE license_keys
            SET status = 'REDEEMED', redeemed_by_user_id = ?, redeemed_at = ?
            WHERE id = ? AND status IN ('AVAILABLE', 'ASSIGNED')
            """.trimIndent(),
            actor.userId,
            now.toDatabaseTime(),
            card.id,
        )
        check(changed == 1) { "Locked license key changed unexpectedly." }
        return RedeemResponse(expiresAt, now)
    }

    private fun normalizeKey(value: String): String {
        val normalized = value.trim().uppercase().replace("-", "")
        if (!normalized.matches(Regex("AC[0-9A-F]{40}"))) {
            throw ApiException("KEY_INVALID", HttpStatus.NOT_FOUND, "This card key is invalid.")
        }
        return normalized
    }

    private data class RedeemableKey(
        val id: UUID,
        val status: String,
        val redeemedByUserId: UUID?,
        val durationSeconds: Long,
    )
}
