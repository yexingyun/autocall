package com.autocall.license

import com.fasterxml.jackson.databind.ObjectMapper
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
class AdminService(
    private val jdbc: JdbcTemplate,
    private val random: SecureRandom,
    private val clock: Clock,
    private val objectMapper: ObjectMapper,
    @param:Value("\${app.license-key-pepper}") private val licenseKeyPepper: String,
) {
    fun listAgents(): List<AgentResponse> = jdbc.query(
        "SELECT id, name, contact_note, active FROM agents ORDER BY created_at DESC",
    ) { result, _ ->
        AgentResponse(
            result.getObject("id", UUID::class.java),
            result.getString("name"),
            result.getString("contact_note"),
            result.getBoolean("active"),
        )
    }

    fun dashboard(): DashboardResponse {
        val users = jdbc.query(
            """
            SELECT COUNT(*) AS total_users,
                   COUNT(*) FILTER (WHERE u.status = 'ACTIVE') AS active_users,
                   COUNT(*) FILTER (WHERE u.status = 'ACTIVE' AND l.expires_at > ?) AS active_licenses
            FROM app_users u
            LEFT JOIN license_state l ON l.user_id = u.id
            WHERE u.role = 'USER'
            """.trimIndent(),
            { result, _ ->
                Triple(
                    result.getLong("total_users"),
                    result.getLong("active_users"),
                    result.getLong("active_licenses"),
                )
            },
            Instant.now(clock).toDatabaseTime(),
        ).single()
        val activeAgents = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agents WHERE active = TRUE",
            Long::class.java,
        ) ?: 0L
        val keys = jdbc.query(
            """
            SELECT COUNT(*) AS total_keys,
                   COUNT(*) FILTER (WHERE status = 'REDEEMED') AS redeemed_keys
            FROM license_keys
            """.trimIndent(),
            { result, _ -> result.getLong("total_keys") to result.getLong("redeemed_keys") },
        ).single()
        return DashboardResponse(users.first, users.second, users.third, activeAgents, keys.first, keys.second)
    }

    @Transactional
    fun createAgent(actor: ActorPrincipal, request: CreateAgentRequest): AgentResponse {
        val id = UUID.randomUUID()
        val now = Instant.now(clock)
        jdbc.update(
            "INSERT INTO agents(id, name, contact_note, active, created_at) VALUES (?, ?, ?, TRUE, ?)",
            id,
            request.name.trim(),
            request.contactNote?.trim()?.takeIf(String::isNotEmpty),
            now.toDatabaseTime(),
        )
        audit(actor, "AGENT_CREATED", "agent", id.toString(), mapOf("name" to request.name.trim()))
        return AgentResponse(id, request.name.trim(), request.contactNote?.trim(), true)
    }

    @Transactional
    fun setAgentActive(actor: ActorPrincipal, id: UUID, active: Boolean): AgentResponse {
        val changed = jdbc.update("UPDATE agents SET active = ? WHERE id = ?", active, id)
        if (changed != 1) throw notFound("AGENT_NOT_FOUND", "Agent record was not found.")
        jdbc.update("UPDATE app_users SET status = ? WHERE id = (SELECT account_user_id FROM agents WHERE id = ?)", if (active) "ACTIVE" else "SUSPENDED", id)
        if (!active) jdbc.update("UPDATE sessions SET revoked_at = ? WHERE user_id = (SELECT account_user_id FROM agents WHERE id = ?) AND revoked_at IS NULL", Instant.now(clock).toDatabaseTime(), id)
        audit(actor, if (active) "AGENT_ACTIVATED" else "AGENT_DEACTIVATED", "agent", id.toString())
        return jdbc.query(
            "SELECT id, name, contact_note, active FROM agents WHERE id = ?",
            { result, _ ->
                AgentResponse(
                    result.getObject("id", UUID::class.java),
                    result.getString("name"),
                    result.getString("contact_note"),
                    result.getBoolean("active"),
                )
            },
            id,
        ).single()
    }

    fun listPlans(): List<PlanResponse> = jdbc.query(
        "SELECT id, code, name, duration_seconds, active FROM plans ORDER BY name",
    ) { result, _ ->
        PlanResponse(
            result.getObject("id", UUID::class.java),
            result.getString("code"),
            result.getString("name"),
            result.getLong("duration_seconds"),
            result.getBoolean("active"),
        )
    }

    @Transactional
    fun createPlan(actor: ActorPrincipal, request: CreatePlanRequest): PlanResponse {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO plans(id, code, name, duration_seconds, active, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            request.code.trim().uppercase(),
            request.name.trim(),
            request.durationSeconds,
            request.active,
            Instant.now(clock).toDatabaseTime(),
        )
        audit(actor, "PLAN_CREATED", "plan", id.toString(), mapOf("code" to request.code.trim().uppercase()))
        return PlanResponse(id, request.code.trim().uppercase(), request.name.trim(), request.durationSeconds, request.active)
    }

    fun trialDurationSeconds(): Long = jdbc.query(
        "SELECT config_value FROM system_config WHERE config_key = 'trial_duration_seconds'",
        { result, _ -> result.getString(1).toLong() },
    ).firstOrNull() ?: throw IllegalStateException("Trial duration configuration is missing.")

    @Transactional
    fun setTrialDuration(actor: ActorPrincipal, seconds: Long): Map<String, Long> {
        jdbc.update(
            """
            UPDATE system_config
            SET config_value = ?, updated_at = ?
            WHERE config_key = 'trial_duration_seconds'
            """.trimIndent(),
            seconds.toString(),
            Instant.now(clock).toDatabaseTime(),
        )
        audit(actor, "TRIAL_DURATION_CHANGED", "system_config", "trial_duration_seconds", mapOf("seconds" to seconds))
        return mapOf("durationSeconds" to seconds)
    }

    @Transactional
    fun createKeys(actor: ActorPrincipal, request: CreateKeysRequest): CreatedKeysResponse {
        val plan = jdbc.query(
            "SELECT id FROM plans WHERE id = ? AND active = TRUE",
            { result, _ -> result.getObject("id", UUID::class.java) },
            request.planId,
        ).firstOrNull() ?: throw notFound("PLAN_NOT_FOUND", "Active plan was not found.")
        if (request.agentId != null) {
            val activeAgent = jdbc.query(
                "SELECT 1 FROM agents WHERE id = ? AND active = TRUE",
                { result, _ -> result.getInt(1) },
                request.agentId,
            ).isNotEmpty()
            if (!activeAgent) throw notFound("AGENT_NOT_FOUND", "Active agent record was not found.")
        }

        val now = Instant.now(clock)
        val batchId = UUID.randomUUID()
        val keys = (1..request.quantity).map { createCardKey() }
        keys.forEach { key ->
            jdbc.update(
                """
                INSERT INTO license_keys(
                    id, key_hash, plan_id, assigned_agent_id, status,
                    created_by_admin_id, batch_id, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                Crypto.cardHash(licenseKeyPepper, key.replace("-", "")),
                plan,
                request.agentId,
                if (request.agentId == null) "AVAILABLE" else "ASSIGNED",
                actor.userId,
                batchId,
                now.toDatabaseTime(),
            )
        }
        audit(
            actor,
            "LICENSE_KEYS_CREATED",
            "license_key_batch",
            batchId.toString(),
            mapOf("quantity" to keys.size, "planId" to plan.toString(), "agentId" to request.agentId),
        )
        return CreatedKeysResponse(batchId, keys)
    }

    fun listUsers(page: Int, pageSize: Int): PageResponse<UserResponse> {
        validatePage(page, pageSize)
        val total = jdbc.queryForObject(
            "SELECT COUNT(*) FROM app_users WHERE role = 'USER'",
            Long::class.java,
        ) ?: 0L
        val users = jdbc.query(
        """
        SELECT u.id, u.login_name, u.status, u.created_at,
               d.bound_at, d.last_seen_at, s.expires_at AS license_expires_at, a.name AS agent_name
        FROM app_users u
        LEFT JOIN agents a ON a.id = u.referred_by_agent_id
        LEFT JOIN devices d ON d.user_id = u.id AND d.status = 'ACTIVE'
        LEFT JOIN license_state s ON s.user_id = u.id
        WHERE u.role = 'USER'
        ORDER BY u.created_at DESC
        LIMIT ? OFFSET ?
        """.trimIndent(),
        { result, _ ->
            UserResponse(
                result.getObject("id", UUID::class.java),
                result.getString("login_name"),
                result.getString("status"),
                result.getTimestamp("bound_at")?.toInstant(),
                result.getTimestamp("last_seen_at")?.toInstant(),
                result.getTimestamp("license_expires_at")?.toInstant(),
                result.getTimestamp("created_at").toInstant(),
                result.getString("agent_name"),
            )
        },
        pageSize,
        page.toLong() * pageSize,
        )
        return PageResponse(users, page, pageSize, total)
    }

    fun listAuditLogs(): List<AuditLogResponse> = jdbc.query(
        """
        SELECT l.id, u.login_name AS actor_login_name, l.action, l.target_type,
               l.target_id, l.details::text AS details, l.created_at
        FROM audit_logs l
        JOIN app_users u ON u.id = l.actor_user_id
        ORDER BY l.created_at DESC, l.id DESC
        LIMIT 100
        """.trimIndent(),
    ) { result, _ ->
        AuditLogResponse(
            result.getObject("id", UUID::class.java),
            result.getString("actor_login_name"),
            result.getString("action"),
            result.getString("target_type"),
            result.getString("target_id"),
            result.getString("details"),
            result.getTimestamp("created_at").toInstant(),
        )
    }

    fun listKeys(status: String?, batchId: UUID?, page: Int, pageSize: Int): PageResponse<LicenseKeyResponse> {
        validatePage(page, pageSize)
        val validStatuses = setOf("AVAILABLE", "ASSIGNED", "REDEEMED", "FROZEN", "EXPIRED")
        if (status != null && status !in validStatuses) {
            throw ApiException("INVALID_STATUS", HttpStatus.BAD_REQUEST, "The requested card status is invalid.")
        }
        val total = jdbc.queryForObject(
            """
            SELECT COUNT(*) FROM license_keys k
            WHERE (CAST(? AS VARCHAR) IS NULL OR k.status = CAST(? AS VARCHAR))
              AND (CAST(? AS UUID) IS NULL OR k.batch_id = CAST(? AS UUID))
            """.trimIndent(),
            Long::class.java,
            status,
            status,
            batchId,
            batchId,
        ) ?: 0L
        val keys = jdbc.query(
            """
            SELECT k.id, p.name AS plan_name, a.name AS agent_name, k.status,
                   u.login_name AS redeemed_by, k.redeemed_at, k.batch_id, k.created_at
            FROM license_keys k
            JOIN plans p ON p.id = k.plan_id
            LEFT JOIN agents a ON a.id = k.assigned_agent_id
            LEFT JOIN app_users u ON u.id = k.redeemed_by_user_id
            WHERE (CAST(? AS VARCHAR) IS NULL OR k.status = CAST(? AS VARCHAR))
              AND (CAST(? AS UUID) IS NULL OR k.batch_id = CAST(? AS UUID))
            ORDER BY k.created_at DESC
            LIMIT ? OFFSET ?
            """.trimIndent(),
            { result, _ ->
                LicenseKeyResponse(
                    result.getObject("id", UUID::class.java),
                    result.getString("plan_name"),
                    result.getString("agent_name"),
                    result.getString("status"),
                    result.getString("redeemed_by"),
                    result.getTimestamp("redeemed_at")?.toInstant(),
                    result.getObject("batch_id", UUID::class.java),
                    result.getTimestamp("created_at").toInstant(),
                )
            },
            status,
            status,
            batchId,
            batchId,
            pageSize,
            page.toLong() * pageSize,
        )
        return PageResponse(keys, page, pageSize, total)
    }

    @Transactional
    fun assignKey(actor: ActorPrincipal, keyId: UUID, agentId: UUID): Map<String, String> {
        val activeAgent = jdbc.query(
            "SELECT 1 FROM agents WHERE id = ? AND active = TRUE",
            { result, _ -> result.getInt(1) },
            agentId,
        ).isNotEmpty()
        if (!activeAgent) throw notFound("AGENT_NOT_FOUND", "Active agent record was not found.")

        val changed = jdbc.update(
            """
            UPDATE license_keys
            SET assigned_agent_id = ?, status = 'ASSIGNED'
            WHERE id = ? AND status IN ('AVAILABLE', 'ASSIGNED')
            """.trimIndent(),
            agentId,
            keyId,
        )
        if (changed != 1) throw ApiException("KEY_UNAVAILABLE", HttpStatus.CONFLICT, "This card cannot be assigned.")
        audit(actor, "LICENSE_KEY_ASSIGNED", "license_key", keyId.toString(), mapOf("agentId" to agentId))
        return mapOf("status" to "ASSIGNED")
    }

    @Transactional
    fun freezeKey(actor: ActorPrincipal, keyId: UUID): Map<String, String> {
        val changed = jdbc.update(
            """
            UPDATE license_keys SET status = 'FROZEN'
            WHERE id = ? AND status IN ('AVAILABLE', 'ASSIGNED')
            """.trimIndent(),
            keyId,
        )
        if (changed != 1) throw ApiException("KEY_UNAVAILABLE", HttpStatus.CONFLICT, "This card cannot be frozen.")
        audit(actor, "LICENSE_KEY_FROZEN", "license_key", keyId.toString())
        return mapOf("status" to "FROZEN")
    }

    @Transactional
    fun setUserStatus(actor: ActorPrincipal, userId: UUID, status: String): UserResponse {
        if (status !in setOf("ACTIVE", "SUSPENDED", "CLOSED")) {
            throw ApiException("INVALID_STATUS", HttpStatus.BAD_REQUEST, "The requested account status is invalid.")
        }
        val changed = jdbc.update(
            "UPDATE app_users SET status = ? WHERE id = ? AND role = 'USER'",
            status,
            userId,
        )
        if (changed != 1) throw notFound("USER_NOT_FOUND", "User was not found.")
        if (status != "ACTIVE") {
            jdbc.update(
                "UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Instant.now(clock).toDatabaseTime(),
                userId,
            )
        }
        audit(actor, "USER_STATUS_CHANGED", "user", userId.toString(), mapOf("status" to status))
        val user = jdbc.query(
            """
            SELECT u.id, u.login_name, u.status, u.created_at,
                   d.bound_at, d.last_seen_at, s.expires_at AS license_expires_at
            FROM app_users u
            LEFT JOIN devices d ON d.user_id = u.id AND d.status = 'ACTIVE'
            LEFT JOIN license_state s ON s.user_id = u.id
            WHERE u.id = ? AND u.role = 'USER'
            """.trimIndent(),
            { result, _ ->
                UserResponse(
                    result.getObject("id", UUID::class.java),
                    result.getString("login_name"),
                    result.getString("status"),
                    result.getTimestamp("bound_at")?.toInstant(),
                    result.getTimestamp("last_seen_at")?.toInstant(),
                    result.getTimestamp("license_expires_at")?.toInstant(),
                    result.getTimestamp("created_at").toInstant(),
                )
            },
            userId,
        ).firstOrNull() ?: throw notFound("USER_NOT_FOUND", "User was not found.")
        return user
    }

    @Transactional
    fun unbindDevice(actor: ActorPrincipal, userId: UUID): Map<String, String> {
        val now = Instant.now(clock)
        val changed = jdbc.update(
            "UPDATE devices SET status = 'REVOKED' WHERE user_id = ? AND status = 'ACTIVE'",
            userId,
        )
        if (changed != 1) throw notFound("ACTIVE_DEVICE_NOT_FOUND", "An active device was not found for this user.")
        jdbc.update(
            "UPDATE app_users SET device_binding_required = TRUE WHERE id = ? AND role = 'USER'",
            userId,
        )
        jdbc.update(
            "UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
            now.toDatabaseTime(),
            userId,
        )
        audit(actor, "DEVICE_UNBOUND", "user", userId.toString())
        return mapOf("status" to "UNBOUND")
    }

    private fun createCardKey(): String {
        val bytes = ByteArray(20).also(random::nextBytes)
        val hex = bytes.joinToString("") { "%02X".format(it) }
        return "AC-${hex.chunked(5).joinToString("-")}"
    }

    private fun validatePage(page: Int, pageSize: Int) {
        if (page < 0 || pageSize !in 1..100) {
            throw ApiException("INVALID_PAGE", HttpStatus.BAD_REQUEST, "Page must be non-negative and page size must be between 1 and 100.")
        }
    }

    private fun audit(
        actor: ActorPrincipal,
        action: String,
        targetType: String,
        targetId: String,
        details: Map<String, Any?> = emptyMap(),
    ) {
        jdbc.update(
            """
            INSERT INTO audit_logs(id, actor_user_id, action, target_type, target_id, details, created_at)
            VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            actor.userId,
            action,
            targetType,
            targetId,
            objectMapper.writeValueAsString(details),
            Instant.now(clock).toDatabaseTime(),
        )
    }

    private fun notFound(code: String, message: String) =
        ApiException(code, HttpStatus.NOT_FOUND, message)
}
