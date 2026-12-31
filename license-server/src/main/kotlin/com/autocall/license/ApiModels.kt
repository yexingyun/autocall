package com.autocall.license

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class RegisterRequest(
    @field:Size(max = 128)
    val oaid: String? = null,
    @field:NotBlank @field:Pattern(regexp = "[0-9a-f]{16}")
    val trialDeviceId: String,
    @field:NotBlank
    @field:Size(min = 3, max = 80)
    @field:Pattern(regexp = "[A-Za-z0-9._@+-]+")
    val loginName: String,
    @field:Size(min = 8, max = 72)
    val password: String,
    @field:NotBlank
    @field:Size(max = 1024)
    val devicePublicKey: String,
    @field:Size(max = 120)
    val deviceLabel: String? = null,
)

data class DeviceRegisterRequest(
    @field:Size(max = 128)
    val oaid: String? = null,
    @field:NotBlank @field:Pattern(regexp = "[0-9a-f]{16}")
    val trialDeviceId: String,
    @field:NotBlank
    @field:Size(max = 1024)
    val devicePublicKey: String,
    @field:Size(max = 120)
    val deviceLabel: String? = null,
)

data class ChallengeRequest(
    @field:NotBlank
    @field:Size(min = 3, max = 80)
    val loginName: String,
    @field:NotBlank
    @field:Size(max = 1024)
    val devicePublicKey: String,
)

data class DeviceChallengeRequest(
    @field:NotBlank
    @field:Size(max = 1024)
    val devicePublicKey: String,
)

data class ChallengeResponse(
    val challengeId: UUID,
    val nonce: String,
    val expiresAt: Instant,
)

data class DeviceLoginRequest(
    val challengeId: UUID,
    @field:NotBlank
    @field:Size(max = 64)
    val nonce: String,
    @field:NotBlank
    val signature: String,
)

data class LoginRequest(
    @field:NotBlank
    @field:Size(min = 3, max = 80)
    val loginName: String,
    @field:Size(min = 8, max = 72)
    val password: String,
    val challengeId: UUID,
    @field:NotBlank
    @field:Size(max = 64)
    val nonce: String,
    @field:NotBlank
    val signature: String,
)

data class AdminLoginRequest(
    @field:NotBlank
    val loginName: String,
    @field:NotBlank
    val password: String,
)

data class RebindDeviceRequest(
    @field:Size(max = 128)
    val oaid: String? = null,
    @field:Pattern(regexp = "[0-9a-f]{16}")
    val trialDeviceId: String? = null,
    @field:NotBlank
    @field:Size(min = 3, max = 80)
    val loginName: String,
    @field:Size(min = 8, max = 72)
    val password: String,
    @field:NotBlank
    @field:Size(max = 1024)
    val devicePublicKey: String,
    @field:Size(max = 120)
    val deviceLabel: String? = null,
)

data class AuthResponse(
    val accessToken: String,
    val expiresAt: Instant,
    val userId: UUID,
    val role: String,
    val licenseExpiresAt: Instant?,
)

data class LicenseStatusResponse(
    val active: Boolean,
    val licenseType: String?,
    val expiresAt: Instant?,
    val serverTime: Instant,
)

data class RedeemRequest(
    @field:NotBlank
    @field:Size(min = 8, max = 80)
    val licenseKey: String,
)

data class RedeemResponse(
    val expiresAt: Instant,
    val serverTime: Instant,
)

data class CreateAgentRequest(
    @field:NotBlank
    @field:Size(max = 120)
    val name: String,
    @field:Size(max = 500)
    val contactNote: String? = null,
)

data class CreatePlanRequest(
    @field:NotBlank
    @field:Pattern(regexp = "[A-Z0-9_-]{2,32}")
    val code: String,
    @field:NotBlank
    @field:Size(max = 80)
    val name: String,
    @field:Min(1)
    @field:Max(315_360_000)
    val durationSeconds: Long,
    val active: Boolean = true,
)

data class CreateKeysRequest(
    val planId: UUID,
    val agentId: UUID? = null,
    @field:Min(1)
    @field:Max(500)
    val quantity: Int,
)

data class SetTrialDurationRequest(
    @field:Min(3600)
    @field:Max(31_536_000)
    val durationSeconds: Long,
)

data class CreatedKeysResponse(
    val batchId: UUID,
    val keys: List<String>,
)

data class AgentResponse(
    val id: UUID,
    val name: String,
    val contactNote: String?,
    val active: Boolean,
)

data class PlanResponse(
    val id: UUID,
    val code: String,
    val name: String,
    val durationSeconds: Long,
    val active: Boolean,
)

data class LicenseKeyResponse(
    val id: UUID,
    val planName: String,
    val agentName: String?,
    val status: String,
    val redeemedBy: String?,
    val redeemedAt: Instant?,
    val batchId: UUID,
    val createdAt: Instant,
)

data class UserResponse(
    val id: UUID,
    val loginName: String,
    val status: String,
    val boundAt: Instant?,
    val lastSeenAt: Instant?,
    val licenseExpiresAt: Instant?,
    val createdAt: Instant,
    val agentName: String? = null,
)

data class LicenseHistoryResponse(
    val source: String,
    val startsAt: Instant,
    val expiresAt: Instant,
    val createdAt: Instant,
)

data class AccountResponse(
    val userId: UUID,
    val loginName: String,
    val status: String,
    val role: String,
)

data class AuditLogResponse(
    val id: UUID,
    val actorLoginName: String,
    val action: String,
    val targetType: String,
    val targetId: String,
    val details: String,
    val createdAt: Instant,
)

data class PageResponse<T>(
    val items: List<T>,
    val page: Int,
    val pageSize: Int,
    val total: Long,
)

data class DashboardResponse(
    val totalUsers: Long,
    val activeUsers: Long,
    val activeLicenses: Long,
    val activeAgents: Long,
    val totalKeys: Long,
    val redeemedKeys: Long,
)


data class ReferralRegisterRequest(
    @field:NotBlank @field:Size(min = 3, max = 80) @field:Pattern(regexp = "[A-Za-z0-9._@+-]+") val loginName: String,
    @field:Size(min = 8, max = 72) val password: String,
    val agentId: UUID,
)

data class AgentAccountRequest(
    @field:NotBlank @field:Size(min = 3, max = 80) @field:Pattern(regexp = "[A-Za-z0-9._@+-]+") val loginName: String,
    @field:Size(min = 8, max = 72) val password: String,
)

data class TrialDeviceIdentityRequest(
    @field:Size(max = 128)
    val oaid: String? = null,
    @field:NotBlank @field:Pattern(regexp = "[0-9a-f]{16}")
    val trialDeviceId: String,
)
