package com.autocall.license

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.security.SecureRandom
import java.util.Base64
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class AgentAccountStatus(val loginName: String?)
data class AgentPortal(val id: UUID, val name: String, val userCount: Long, val mustChangePassword: Boolean)
data class CreateAgentLoginRequest(@field:NotBlank @field:Size(min = 3, max = 80) @field:Pattern(regexp = "[A-Za-z0-9._@+-]+") val loginName: String)
data class AgentTemporaryPassword(val loginName: String, val temporaryPassword: String)
data class AgentChangePasswordRequest(@field:NotBlank val currentPassword: String, @field:Size(min = 8, max = 72) val newPassword: String)
data class ReferralUser(val loginName: String, val createdAt: Instant, val bound: Boolean)

@RestController
@RequestMapping("/api/v1")
class AgentController(private val jdbc: JdbcTemplate, private val encoder: PasswordEncoder, private val clock: Clock, private val random: SecureRandom) {
    @GetMapping("/admin/agents/{id}/account")
    @PreAuthorize("hasRole('ADMIN')")
    fun account(@PathVariable id: UUID): AgentAccountStatus = jdbc.query(
        "SELECT u.login_name FROM agents a LEFT JOIN app_users u ON u.id = a.account_user_id WHERE a.id = ?",
        { r, _ -> AgentAccountStatus(r.getString(1)) }, id,
    ).firstOrNull() ?: throw ApiException("AGENT_NOT_FOUND", HttpStatus.NOT_FOUND, "代理不存在。")

    @PutMapping("/admin/agents/{id}/account")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    fun configureAccount(@PathVariable id: UUID, @Valid @RequestBody request: AgentAccountRequest): AgentAccountStatus {
        if (request.password.toByteArray(Charsets.UTF_8).size > 72) throw ApiException("INVALID_PASSWORD", HttpStatus.BAD_REQUEST, "密码不能超过 72 字节。")
        val agent = jdbc.query("SELECT account_user_id, active FROM agents WHERE id = ? FOR UPDATE", { r, _ -> r.getObject(1, UUID::class.java) to r.getBoolean(2) }, id).firstOrNull() ?: throw ApiException("AGENT_NOT_FOUND", HttpStatus.NOT_FOUND, "代理不存在。")
        val login = request.loginName.trim().lowercase()
        val userId = agent.first ?: UUID.randomUUID()
        if (agent.first == null) {
            jdbc.update("INSERT INTO app_users(id, login_name, password_hash, role, status, created_at) VALUES (?, ?, ?, 'AGENT', ?, ?)", userId, login, encoder.encode(request.password), if (agent.second) "ACTIVE" else "SUSPENDED", Instant.now(clock).toDatabaseTime())
            jdbc.update("UPDATE agents SET account_user_id = ? WHERE id = ?", userId, id)
        } else {
            jdbc.update("UPDATE app_users SET login_name = ?, password_hash = ? WHERE id = ?", login, encoder.encode(request.password), userId)
            jdbc.update("UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL", Instant.now(clock).toDatabaseTime(), userId)
        }
        jdbc.update("UPDATE agents SET must_change_password = TRUE WHERE id = ?", id)
        jdbc.update("INSERT INTO audit_logs(id, actor_user_id, action, target_type, target_id, details, created_at) VALUES (?, ?, 'AGENT_ACCOUNT_UPDATED', 'agent', ?, '{}'::jsonb, ?)", UUID.randomUUID(), currentActor().userId, id.toString(), Instant.now(clock).toDatabaseTime())
        return AgentAccountStatus(login)
    }

    @PostMapping("/admin/agents/{id}/account")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    fun createAccount(@PathVariable id: UUID, @Valid @RequestBody request: CreateAgentLoginRequest): AgentTemporaryPassword {
        val agent = jdbc.query("SELECT account_user_id, active FROM agents WHERE id = ? FOR UPDATE", { r, _ -> r.getObject(1, UUID::class.java) to r.getBoolean(2) }, id).firstOrNull() ?: throw ApiException("AGENT_NOT_FOUND", HttpStatus.NOT_FOUND, "代理不存在。")
        if (agent.first != null) throw ApiException("ACCOUNT_EXISTS", HttpStatus.CONFLICT, "该代理已有登录账号，请使用重置密码。")
        val password = temporaryPassword()
        val userId = UUID.randomUUID()
        val login = request.loginName.trim().lowercase()
        jdbc.update("INSERT INTO app_users(id, login_name, password_hash, role, status, created_at) VALUES (?, ?, ?, 'AGENT', ?, ?)", userId, login, encoder.encode(password), if (agent.second) "ACTIVE" else "SUSPENDED", Instant.now(clock).toDatabaseTime())
        jdbc.update("UPDATE agents SET account_user_id = ?, must_change_password = TRUE WHERE id = ?", userId, id)
        audit("AGENT_ACCOUNT_CREATED", id)
        return AgentTemporaryPassword(login, password)
    }

    @PostMapping("/admin/agents/{id}/reset-password")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    fun resetPassword(@PathVariable id: UUID): AgentTemporaryPassword {
        val account = jdbc.query("SELECT u.id, u.login_name FROM agents a JOIN app_users u ON u.id = a.account_user_id WHERE a.id = ? FOR UPDATE OF a, u", { r, _ -> r.getObject(1, UUID::class.java) to r.getString(2) }, id).firstOrNull() ?: throw ApiException("AGENT_ACCOUNT_NOT_FOUND", HttpStatus.NOT_FOUND, "代理账号尚未开通。")
        val password = temporaryPassword()
        jdbc.update("UPDATE app_users SET password_hash = ? WHERE id = ?", encoder.encode(password), account.first)
        jdbc.update("UPDATE agents SET must_change_password = TRUE WHERE id = ?", id)
        jdbc.update("UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL", Instant.now(clock).toDatabaseTime(), account.first)
        audit("AGENT_PASSWORD_RESET", id)
        return AgentTemporaryPassword(account.second, password)
    }

    @PostMapping("/agent/change-password")
    @PreAuthorize("hasRole('AGENT')")
    @Transactional
    fun changePassword(@Valid @RequestBody request: AgentChangePasswordRequest): Map<String, String> {
        if (request.newPassword.toByteArray(Charsets.UTF_8).size > 72 || request.currentPassword.toByteArray(Charsets.UTF_8).size > 72) throw ApiException("INVALID_PASSWORD", HttpStatus.BAD_REQUEST, "密码不能超过 72 字节。")
        val actor = currentActor()
        val record = jdbc.query("SELECT u.password_hash, a.id FROM app_users u JOIN agents a ON a.account_user_id = u.id WHERE u.id = ? AND u.status = 'ACTIVE' AND a.active = TRUE FOR UPDATE OF a, u", { r, _ -> r.getString(1) to r.getObject(2, UUID::class.java) }, actor.userId).firstOrNull() ?: throw ApiException("AGENT_UNAVAILABLE", HttpStatus.FORBIDDEN, "代理已停用。")
        if (!encoder.matches(request.currentPassword, record.first)) throw ApiException("INVALID_CREDENTIALS", HttpStatus.BAD_REQUEST, "当前密码不正确。")
        if (encoder.matches(request.newPassword, record.first)) throw ApiException("PASSWORD_UNCHANGED", HttpStatus.BAD_REQUEST, "新密码不能与当前密码相同。")
        jdbc.update("UPDATE app_users SET password_hash = ? WHERE id = ?", encoder.encode(request.newPassword), actor.userId)
        jdbc.update("UPDATE agents SET must_change_password = FALSE WHERE id = ?", record.second)
        jdbc.update("UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND token_hash <> ? AND revoked_at IS NULL", Instant.now(clock).toDatabaseTime(), actor.userId, actor.tokenHash)
        audit("AGENT_PASSWORD_CHANGED", record.second)
        return mapOf("status" to "updated")
    }

    private fun temporaryPassword(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(12).also(random::nextBytes))

    private fun audit(action: String, id: UUID) {
        jdbc.update("INSERT INTO audit_logs(id, actor_user_id, action, target_type, target_id, details, created_at) VALUES (?, ?, ?, 'agent', ?, '{}'::jsonb, ?)", UUID.randomUUID(), currentActor().userId, action, id.toString(), Instant.now(clock).toDatabaseTime())
    }

    @GetMapping("/agent/me")
    @PreAuthorize("hasRole('AGENT')")
    fun me(): AgentPortal = jdbc.query("SELECT a.id, a.name, a.must_change_password, (SELECT COUNT(*) FROM app_users u WHERE u.referred_by_agent_id = a.id) AS user_count FROM agents a WHERE a.account_user_id = ? AND a.active = TRUE", { r, _ -> AgentPortal(r.getObject("id", UUID::class.java), r.getString("name"), r.getLong("user_count"), r.getBoolean("must_change_password")) }, currentActor().userId).firstOrNull() ?: throw ApiException("AGENT_UNAVAILABLE", HttpStatus.FORBIDDEN, "代理已停用。")

    @GetMapping("/agent/users")
    @PreAuthorize("hasRole('AGENT')")
    fun users(): List<ReferralUser> = jdbc.query("SELECT u.login_name, u.created_at, EXISTS(SELECT 1 FROM devices d WHERE d.user_id = u.id AND d.status = 'ACTIVE') AS bound FROM app_users u JOIN agents a ON a.id = u.referred_by_agent_id WHERE a.account_user_id = ? AND a.active = TRUE ORDER BY u.created_at DESC LIMIT 200", { r, _ -> ReferralUser(r.getString("login_name"), r.getTimestamp("created_at").toInstant(), r.getBoolean("bound")) }, currentActor().userId)

    @GetMapping("/referral/{id}")
    fun referral(@PathVariable id: UUID): Map<String, String> = jdbc.query("SELECT name FROM agents WHERE id = ? AND active = TRUE AND account_user_id IS NOT NULL", { r, _ -> mapOf("agentName" to r.getString(1)) }, id).firstOrNull() ?: throw ApiException("AGENT_UNAVAILABLE", HttpStatus.NOT_FOUND, "推广链接无效或已停用。")
}
