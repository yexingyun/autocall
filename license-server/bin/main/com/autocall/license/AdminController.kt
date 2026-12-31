package com.autocall.license

import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

data class AgentStatusRequest(val active: Boolean)
data class UserStatusRequest(val status: String)
data class AssignKeyRequest(val agentId: UUID)

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
class AdminController(private val adminService: AdminService) {
    @GetMapping("/dashboard")
    fun dashboard() = adminService.dashboard()

    @GetMapping("/agents")
    fun agents() = adminService.listAgents()

    @PostMapping("/agents")
    fun createAgent(@Valid @RequestBody request: CreateAgentRequest) =
        adminService.createAgent(currentActor(), request)

    @PatchMapping("/agents/{agentId}")
    fun setAgentStatus(
        @PathVariable agentId: UUID,
        @RequestBody request: AgentStatusRequest,
    ) = adminService.setAgentActive(currentActor(), agentId, request.active)

    @GetMapping("/plans")
    fun plans() = adminService.listPlans()

    @PostMapping("/plans")
    fun createPlan(@Valid @RequestBody request: CreatePlanRequest) =
        adminService.createPlan(currentActor(), request)

    @GetMapping("/trial-duration")
    fun trialDuration() = mapOf("durationSeconds" to adminService.trialDurationSeconds())

    @PutMapping("/trial-duration")
    fun setTrialDuration(@Valid @RequestBody request: SetTrialDurationRequest) =
        adminService.setTrialDuration(currentActor(), request.durationSeconds)

    @PostMapping("/license-keys")
    fun createKeys(@Valid @RequestBody request: CreateKeysRequest) =
        adminService.createKeys(currentActor(), request)

    @GetMapping("/license-keys")
    fun licenseKeys(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) batchId: UUID?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "100") pageSize: Int,
    ) = adminService.listKeys(status, batchId, page, pageSize)

    @PostMapping("/license-keys/{keyId}/assign")
    fun assignKey(
        @PathVariable keyId: UUID,
        @Valid @RequestBody request: AssignKeyRequest,
    ) = adminService.assignKey(currentActor(), keyId, request.agentId)

    @PostMapping("/license-keys/{keyId}/freeze")
    fun freezeKey(@PathVariable keyId: UUID) =
        adminService.freezeKey(currentActor(), keyId)

    @GetMapping("/users")
    fun users(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "100") pageSize: Int,
    ) = adminService.listUsers(page, pageSize)

    @GetMapping("/audit-logs")
    fun auditLogs() = adminService.listAuditLogs()

    @PatchMapping("/users/{userId}/status")
    fun setUserStatus(
        @PathVariable userId: UUID,
        @RequestBody request: UserStatusRequest,
    ) = adminService.setUserStatus(currentActor(), userId, request.status)

    @PostMapping("/users/{userId}/unbind-device")
    fun unbindDevice(@PathVariable userId: UUID) =
        adminService.unbindDevice(currentActor(), userId)
}
