package com.autocall.license

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.security.Signature
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

@Service
class AuthService(
    private val jdbc: JdbcTemplate,
    private val passwordEncoder: PasswordEncoder,
    private val random: SecureRandom,
    private val clock: Clock,
    private val userSessionDuration: Duration,
    private val adminSessionDuration: Duration,
    @param:Value("\${app.license-key-pepper}") private val licenseKeyPepper: String,
) {
    init {
        require(licenseKeyPepper.toByteArray(Charsets.UTF_8).size >= 32) {
            "LICENSE_KEY_PEPPER must contain at least 32 bytes."
        }
    }

    @Transactional
    fun register(request: RegisterRequest): AuthResponse {
        requirePasswordSupported(request.password)
        val loginName = normalizeLoginName(request.loginName)
        val publicKey = Crypto.parseDevicePublicKey(request.devicePublicKey)
        val fingerprint = Crypto.deviceFingerprint(publicKey)
        if (exists("SELECT 1 FROM app_users WHERE login_name = ?", loginName)) {
            throw ApiException("ACCOUNT_EXISTS", HttpStatus.CONFLICT, "This account name is already registered.")
        }
        if (exists("SELECT 1 FROM devices WHERE fingerprint = ?", fingerprint)) {
            throw ApiException("DEVICE_ALREADY_USED", HttpStatus.CONFLICT, "This device has already been registered.")
        }

        return createUserWithTrial(
            loginName,
            passwordEncoder.encode(request.password),
            request.devicePublicKey,
            fingerprint,
            request.deviceLabel,
            request.trialDeviceId,
            request.oaid,
        )
    }

    @Transactional
    fun registerDevice(request: DeviceRegisterRequest): AuthResponse {
        val publicKey = Crypto.parseDevicePublicKey(request.devicePublicKey)
        val fingerprint = Crypto.deviceFingerprint(publicKey)
        if (exists("SELECT 1 FROM devices WHERE fingerprint = ?", fingerprint)) {
            throw ApiException("DEVICE_ALREADY_USED", HttpStatus.CONFLICT, "This device has already been registered.")
        }

        val generatedLoginName = "device_${UUID.randomUUID().toString().replace("-", "")}"
        val generatedPassword = ByteArray(32).also(random::nextBytes)
        val password = Base64.getUrlEncoder().withoutPadding().encodeToString(generatedPassword)
        return createUserWithTrial(
            generatedLoginName,
            passwordEncoder.encode(password),
            request.devicePublicKey,
            fingerprint,
            request.deviceLabel,
            request.trialDeviceId,
            request.oaid,
        )
    }

    private fun createUserWithTrial(
        loginName: String,
        passwordHash: String,
        devicePublicKey: String,
        fingerprint: String,
        deviceLabel: String?,
        trialDeviceId: String,
        oaid: String?,
    ): AuthResponse {
        val now = Instant.now(clock)
        val userId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO app_users(id, login_name, password_hash, role, status, created_at)
            VALUES (?, ?, ?, 'USER', 'ACTIVE', ?)
            """.trimIndent(),
            userId,
            loginName,
            passwordHash,
            now.toDatabaseTime(),
        )
        val deviceInserted = jdbc.update(
            """
            INSERT INTO devices(id, user_id, fingerprint, public_key, device_label, status, bound_at, last_seen_at)
            VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?)
            ON CONFLICT (fingerprint) DO NOTHING
            """.trimIndent(),
            deviceId,
            userId,
            fingerprint,
            devicePublicKey,
            deviceLabel?.trim()?.takeIf(String::isNotEmpty),
            now.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        if (deviceInserted != 1) {
            throw ApiException("DEVICE_ALREADY_USED", HttpStatus.CONFLICT, "This device has already been registered.")
        }

        val eligible = claimTrialIdentities(userId, trialDeviceId, oaid, now)
        val expiresAt = if (eligible) grantTrial(userId, now) else null
        return createSession(userId, "USER", expiresAt)
    }

    private fun grantTrial(userId: UUID, now: Instant): Instant {
        val trialSeconds = jdbc.query(
            "SELECT config_value FROM system_config WHERE config_key = 'trial_duration_seconds'",
            { result, _ -> result.getString(1).toLong() },
        ).firstOrNull() ?: throw IllegalStateException("Trial duration configuration is missing.")
        val expiresAt = now.plusSeconds(trialSeconds)
        jdbc.update(
            "INSERT INTO license_state(user_id, source, expires_at, updated_at) VALUES (?, 'TRIAL', ?, ?)",
            userId,
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        jdbc.update(
            """
            INSERT INTO license_events(id, user_id, source, starts_at, expires_at, created_at)
            VALUES (?, ?, 'TRIAL', ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            userId,
            now.toDatabaseTime(),
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        jdbc.update("UPDATE app_users SET trial_granted_at = ? WHERE id = ?", now.toDatabaseTime(), userId)
        return expiresAt
    }

    @Transactional
    fun registerReferral(request: ReferralRegisterRequest): Map<String, String> {
        requirePasswordSupported(request.password)
        val agent = jdbc.query("SELECT id FROM agents WHERE id = ? AND active = TRUE AND account_user_id IS NOT NULL FOR SHARE", { r, _ -> r.getObject(1, UUID::class.java) }, request.agentId).firstOrNull()
            ?: throw ApiException("AGENT_UNAVAILABLE", HttpStatus.BAD_REQUEST, "推广链接无效或已停用。")
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO app_users(id, login_name, password_hash, role, status, referred_by_agent_id, first_device_pending, created_at) VALUES (?, ?, ?, 'USER', 'ACTIVE', ?, TRUE, ?)", id, normalizeLoginName(request.loginName), passwordEncoder.encode(request.password), agent, Instant.now(clock).toDatabaseTime())
        return mapOf("status" to "registered")
    }

    @Transactional
    fun firstBind(request: RebindDeviceRequest): AuthResponse {
        requirePasswordSupported(request.password)
        val user = jdbc.query("SELECT id, password_hash, first_device_pending FROM app_users WHERE login_name = ? AND role = 'USER' AND status = 'ACTIVE' FOR UPDATE", { r, _ -> Triple(r.getObject(1, UUID::class.java), r.getString(2), r.getBoolean(3)) }, normalizeLoginName(request.loginName)).firstOrNull()
            ?: throw unauthorized()
        if (!user.third) throw ApiException("FIRST_BIND_NOT_PENDING", HttpStatus.CONFLICT, "Account already has a device.")
        if (!passwordEncoder.matches(request.password, user.second)) throw unauthorized()
        val fingerprint = Crypto.deviceFingerprint(Crypto.parseDevicePublicKey(request.devicePublicKey))
        val now = Instant.now(clock)
        val inserted = jdbc.update("INSERT INTO devices(id, user_id, fingerprint, public_key, device_label, status, bound_at, last_seen_at) VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?) ON CONFLICT (fingerprint) DO NOTHING", UUID.randomUUID(), user.first, fingerprint, request.devicePublicKey, request.deviceLabel?.trim()?.takeIf(String::isNotEmpty), now.toDatabaseTime(), now.toDatabaseTime())
        if (inserted != 1) throw ApiException("DEVICE_ALREADY_USED", HttpStatus.CONFLICT, "This device has already been registered.")
        jdbc.update("UPDATE app_users SET first_device_pending = FALSE WHERE id = ?", user.first)
        val trialDeviceId = request.trialDeviceId ?: throw ApiException("DEVICE_ID_REQUIRED", HttpStatus.BAD_REQUEST, "请更新应用后重试。")
        val eligible = claimTrialIdentities(user.first, trialDeviceId, request.oaid, now)
        return createSession(user.first, "USER", if (eligible) grantTrial(user.first, now) else null)
    }

    @Transactional
    fun rememberTrialIdentity(actor: ActorPrincipal, trialDeviceId: String, oaid: String?) {
        if (actor.role != "USER") throw ApiException("FORBIDDEN", HttpStatus.FORBIDDEN, "User account required.")
        // Only accounts that actually received a trial may add migration identifiers.
        val trialGranted = jdbc.queryForObject(
            "SELECT trial_granted_at IS NOT NULL FROM app_users WHERE id = ?", Boolean::class.java, actor.userId,
        ) == true
        if (trialGranted) claimTrialIdentities(actor.userId, trialDeviceId, oaid, Instant.now(clock), migration = true)
    }

    private fun claimTrialIdentities(userId: UUID, androidId: String, oaid: String?, now: Instant, migration: Boolean = false): Boolean {
        // Preserve the original Android ID digest so V5 records remain effective.
        val ids = mutableListOf(Crypto.cardHash(licenseKeyPepper, "trial-device:v1:$androidId"))
        val normalizedOaid = oaid?.trim()?.lowercase()?.takeIf {
            it.length in 8..128 && it.matches(Regex("[a-z0-9-]+")) && it.any { ch -> ch != '0' && ch != '-' }
        }
        if (normalizedOaid != null) ids.add(Crypto.cardHash(licenseKeyPepper, "trial-oaid:v1:$normalizedOaid"))
        val hashes = ids.distinct().sorted()
        // Lock absent as well as existing identifiers to serialize overlapping registration requests.
        hashes.forEach { jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", it) }
        val priorOwners = hashes.mapNotNull { hash ->
            jdbc.query("SELECT user_id FROM trial_device_identities WHERE identity_hash = ?", { row, _ -> row.getObject(1, UUID::class.java) }, hash).firstOrNull()
        }
        if (!migration && priorOwners.isNotEmpty()) return false
        // Never associate a new identifier with an unrelated existing account during migration.
        if (migration && priorOwners.any { it != userId }) return false
        hashes.forEach { hash ->
            jdbc.update("INSERT INTO trial_device_identities(identity_hash, user_id, created_at) VALUES (?, ?, ?) ON CONFLICT (identity_hash) DO NOTHING", hash, userId, now.toDatabaseTime())
        }
        return true
    }

    @Transactional
    fun agentLogin(request: AdminLoginRequest): AuthResponse {
        val user = jdbc.query("SELECT u.id, u.password_hash FROM app_users u JOIN agents a ON a.account_user_id = u.id WHERE u.login_name = ? AND u.role = 'AGENT' AND u.status = 'ACTIVE' AND a.active = TRUE", { r, _ -> r.getObject(1, UUID::class.java) to r.getString(2) }, normalizeLoginName(request.loginName)).firstOrNull() ?: throw unauthorized()
        if (!passwordEncoder.matches(request.password, user.second)) throw unauthorized()
        return createSession(user.first, "AGENT", null)
    }

    @Transactional
    fun createDeviceChallenge(request: DeviceChallengeRequest): ChallengeResponse {
        val publicKey = Crypto.parseDevicePublicKey(request.devicePublicKey)
        val fingerprint = Crypto.deviceFingerprint(publicKey)
        val deviceId = jdbc.query(
            """
            SELECT d.id
            FROM devices d
            JOIN app_users u ON u.id = d.user_id
            WHERE d.fingerprint = ? AND d.status = 'ACTIVE' AND u.status = 'ACTIVE'
            """.trimIndent(),
            { result, _ -> result.getObject("id", UUID::class.java) },
            fingerprint,
        ).firstOrNull() ?: throw ApiException(
            "DEVICE_NOT_REGISTERED",
            HttpStatus.NOT_FOUND,
            "This device is not registered.",
        )

        val now = Instant.now(clock)
        val nonceBytes = ByteArray(32).also(random::nextBytes)
        val challengeId = UUID.randomUUID()
        val expiresAt = now.plusSeconds(180)
        jdbc.update(
            """
            INSERT INTO device_challenges(id, device_id, challenge_hash, expires_at, created_at)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            challengeId,
            deviceId,
            Crypto.sha256Hex(nonceBytes),
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        return ChallengeResponse(
            challengeId,
            Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes),
            expiresAt,
        )
    }

    @Transactional
    fun deviceLogin(request: DeviceLoginRequest): AuthResponse {
        val challenge = jdbc.query(
            """
            SELECT c.id, c.challenge_hash, c.expires_at, d.id AS device_id,
                   d.public_key, d.user_id
            FROM device_challenges c
            JOIN devices d ON d.id = c.device_id
            JOIN app_users u ON u.id = d.user_id
            WHERE c.id = ? AND d.status = 'ACTIVE' AND u.status = 'ACTIVE'
              AND c.consumed_at IS NULL
            FOR UPDATE OF c
            """.trimIndent(),
            { result, _ ->
                ChallengeRecord(
                    result.getObject("id", UUID::class.java),
                    result.getString("challenge_hash"),
                    result.getTimestamp("expires_at").toInstant(),
                    result.getObject("device_id", UUID::class.java),
                    result.getString("public_key"),
                    result.getObject("user_id", UUID::class.java),
                )
            },
            request.challengeId,
        ).firstOrNull() ?: throw unauthorized()

        val verifiedAt = verifyAndConsumeChallenge(challenge, request.nonce, request.signature)
        jdbc.update("UPDATE devices SET last_seen_at = ? WHERE id = ?", verifiedAt.toDatabaseTime(), challenge.deviceId)
        val licenseExpiresAt = jdbc.query(
            "SELECT expires_at FROM license_state WHERE user_id = ?",
            { result, _ -> result.getTimestamp(1).toInstant() },
            challenge.userId,
        ).firstOrNull()
        return createSession(challenge.userId, "USER", licenseExpiresAt)
    }

    @Transactional
    fun createChallenge(request: ChallengeRequest): ChallengeResponse {
        val publicKey = Crypto.parseDevicePublicKey(request.devicePublicKey)
        val fingerprint = Crypto.deviceFingerprint(publicKey)
        val loginName = normalizeLoginName(request.loginName)
        val device = jdbc.query(
            """
            SELECT d.id
            FROM devices d
            JOIN app_users u ON u.id = d.user_id
            WHERE u.login_name = ? AND u.status = 'ACTIVE'
              AND d.fingerprint = ? AND d.status = 'ACTIVE'
            """.trimIndent(),
            { result, _ -> result.getObject("id", UUID::class.java) },
            loginName,
            fingerprint,
        ).firstOrNull() ?: throw unauthorized()

        val now = Instant.now(clock)
        val nonceBytes = ByteArray(32).also(random::nextBytes)
        val challengeId = UUID.randomUUID()
        val expiresAt = now.plusSeconds(180)
        jdbc.update(
            """
            INSERT INTO device_challenges(id, device_id, challenge_hash, expires_at, created_at)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            challengeId,
            device,
            Crypto.sha256Hex(nonceBytes),
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        return ChallengeResponse(
            challengeId,
            Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes),
            expiresAt,
        )
    }

    @Transactional
    fun login(request: LoginRequest): AuthResponse {
        requirePasswordSupported(request.password)
        val loginName = normalizeLoginName(request.loginName)
        val user = jdbc.query(
            """
            SELECT id, password_hash
            FROM app_users
            WHERE login_name = ? AND role = 'USER' AND status = 'ACTIVE'
            """.trimIndent(),
            { result, _ ->
                result.getObject("id", UUID::class.java) to result.getString("password_hash")
            },
            loginName,
        ).firstOrNull() ?: throw unauthorized()
        if (!passwordEncoder.matches(request.password, user.second)) throw unauthorized()

        val challenge = jdbc.query(
            """
            SELECT c.id, c.challenge_hash, c.expires_at, d.id AS device_id, d.public_key
            FROM device_challenges c
            JOIN devices d ON d.id = c.device_id
            WHERE c.id = ? AND d.user_id = ? AND d.status = 'ACTIVE'
              AND c.consumed_at IS NULL
            FOR UPDATE OF c
            """.trimIndent(),
            { result, _ ->
                ChallengeRecord(
                    result.getObject("id", UUID::class.java),
                    result.getString("challenge_hash"),
                    result.getTimestamp("expires_at").toInstant(),
                    result.getObject("device_id", UUID::class.java),
                    result.getString("public_key"),
                    user.first,
                )
            },
            request.challengeId,
            user.first,
        ).firstOrNull() ?: throw unauthorized()
        val verifiedAt = verifyAndConsumeChallenge(challenge, request.nonce, request.signature)
        jdbc.update("UPDATE devices SET last_seen_at = ? WHERE id = ?", verifiedAt.toDatabaseTime(), challenge.deviceId)
        val licenseExpiresAt = jdbc.query(
            "SELECT expires_at FROM license_state WHERE user_id = ?",
            { result, _ -> result.getTimestamp(1).toInstant() },
            user.first,
        ).firstOrNull()
        return createSession(user.first, "USER", licenseExpiresAt)
    }

    private fun verifyAndConsumeChallenge(
        challenge: ChallengeRecord,
        encodedNonce: String,
        encodedSignature: String,
    ): Instant {
        val now = Instant.now(clock)
        if (!challenge.expiresAt.isAfter(now)) throw unauthorized()
        val signatureBytes = try {
            Base64.getDecoder().decode(encodedSignature)
        } catch (_: IllegalArgumentException) {
            throw unauthorized()
        }
        val nonceBytes = try {
            Base64.getUrlDecoder().decode(encodedNonce)
        } catch (_: IllegalArgumentException) {
            throw unauthorized()
        }
        if (Crypto.sha256Hex(nonceBytes) != challenge.challengeHash) throw unauthorized()
        val devicePublicKey = Crypto.parseDevicePublicKey(challenge.publicKey)
        val verified = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(devicePublicKey)
                update(nonceBytes)
                verify(signatureBytes)
            }
        } catch (_: Exception) {
            false
        }
        if (!verified) throw unauthorized()
        val updated = jdbc.update(
            "UPDATE device_challenges SET consumed_at = ? WHERE id = ? AND consumed_at IS NULL",
            now.toDatabaseTime(),
            challenge.id,
        )
        if (updated != 1) throw unauthorized()
        return now
    }

    @Transactional
    fun adminLogin(request: AdminLoginRequest): AuthResponse {
        val user = jdbc.query(
            """
            SELECT id, password_hash
            FROM app_users
            WHERE login_name = ? AND role = 'ADMIN' AND status = 'ACTIVE'
            """.trimIndent(),
            { result, _ ->
                result.getObject("id", UUID::class.java) to result.getString("password_hash")
            },
            normalizeLoginName(request.loginName),
        ).firstOrNull() ?: throw unauthorized()
        if (!passwordEncoder.matches(request.password, user.second)) throw unauthorized()
        return createSession(user.first, "ADMIN", null)
    }

    @Transactional
    fun rebindDevice(request: RebindDeviceRequest): AuthResponse {
        requirePasswordSupported(request.password)
        val loginName = normalizeLoginName(request.loginName)
        val user = jdbc.query(
            """
            SELECT id, password_hash
            FROM app_users
            WHERE login_name = ? AND role = 'USER' AND status = 'ACTIVE'
              AND device_binding_required = TRUE
            FOR UPDATE
            """.trimIndent(),
            { result, _ ->
                result.getObject("id", UUID::class.java) to result.getString("password_hash")
            },
            loginName,
        ).firstOrNull() ?: throw unauthorized()
        if (!passwordEncoder.matches(request.password, user.second)) throw unauthorized()

        val publicKey = Crypto.parseDevicePublicKey(request.devicePublicKey)
        val fingerprint = Crypto.deviceFingerprint(publicKey)
        if (exists("SELECT 1 FROM devices WHERE fingerprint = ?", fingerprint)) {
            throw ApiException("DEVICE_ALREADY_USED", HttpStatus.CONFLICT, "This device has already been registered.")
        }
        val now = Instant.now(clock)
        jdbc.update(
            """
            INSERT INTO devices(id, user_id, fingerprint, public_key, device_label, status, bound_at, last_seen_at)
            VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            user.first,
            fingerprint,
            request.devicePublicKey,
            request.deviceLabel?.trim()?.takeIf(String::isNotEmpty),
            now.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        jdbc.update(
            "UPDATE app_users SET device_binding_required = FALSE WHERE id = ?",
            user.first,
        )
        val licenseExpiresAt = jdbc.query(
            "SELECT expires_at FROM license_state WHERE user_id = ?",
            { result, _ -> result.getTimestamp(1).toInstant() },
            user.first,
        ).firstOrNull()
        return createSession(user.first, "USER", licenseExpiresAt)
    }

    @Transactional
    fun logout(actor: ActorPrincipal) {
        jdbc.update(
            "UPDATE sessions SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL",
            Instant.now(clock).toDatabaseTime(),
            actor.tokenHash,
        )
    }

    @Transactional
    fun refresh(actor: ActorPrincipal): AuthResponse {
        val now = Instant.now(clock)
        jdbc.update(
            "UPDATE sessions SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL",
            now.toDatabaseTime(),
            actor.tokenHash,
        )
        val licenseExpiresAt = jdbc.query(
            "SELECT expires_at FROM license_state WHERE user_id = ?",
            { result, _ -> result.getTimestamp(1).toInstant() },
            actor.userId,
        ).firstOrNull()
        return createSession(actor.userId, actor.role, licenseExpiresAt)
    }

    private fun createSession(userId: UUID, role: String, licenseExpiresAt: Instant?): AuthResponse {
        val now = Instant.now(clock)
        val duration = if (role == "ADMIN" || role == "AGENT") adminSessionDuration else userSessionDuration
        val expiresAt = now.plus(duration)
        val rawToken = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(rawToken)
        jdbc.update(
            "INSERT INTO sessions(token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
            Crypto.sha256Hex(token),
            userId,
            expiresAt.toDatabaseTime(),
            now.toDatabaseTime(),
        )
        return AuthResponse(token, expiresAt, userId, role, licenseExpiresAt)
    }

    private fun exists(sql: String, value: String): Boolean =
        jdbc.query(sql, { result, _ -> result.getInt(1) }, value).isNotEmpty()

    private fun requirePasswordSupported(password: String) {
        if (password.toByteArray(Charsets.UTF_8).size > 72) {
            throw ApiException("INVALID_PASSWORD", HttpStatus.BAD_REQUEST, "Password must be at most 72 UTF-8 bytes.")
        }
    }

    private fun normalizeLoginName(value: String): String = value.trim().lowercase()

    private fun unauthorized() =
        ApiException("INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED, "The account, password, or device could not be verified.")

    private data class ChallengeRecord(
        val id: UUID,
        val challengeHash: String,
        val expiresAt: Instant,
        val deviceId: UUID,
        val publicKey: String,
        val userId: UUID,
    )
}
