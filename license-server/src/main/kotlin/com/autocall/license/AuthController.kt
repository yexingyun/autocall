package com.autocall.license

import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class AuthController(private val authService: AuthService) {
    @PostMapping("/auth/register")
    fun register(@Valid @RequestBody request: RegisterRequest) =
        authService.register(request)

    @PostMapping("/auth/referral-register")
    fun referralRegister(@Valid @RequestBody request: ReferralRegisterRequest) = authService.registerReferral(request)

    @PostMapping("/auth/first-bind")
    fun firstBind(@Valid @RequestBody request: RebindDeviceRequest) = authService.firstBind(request)

    @PostMapping("/agent/auth/login")
    fun agentLogin(@Valid @RequestBody request: AdminLoginRequest) = authService.agentLogin(request)

    @PostMapping("/auth/register/device")
    fun registerDevice(@Valid @RequestBody request: DeviceRegisterRequest) =
        authService.registerDevice(request)

    @PostMapping("/auth/challenge")
    fun challenge(@Valid @RequestBody request: ChallengeRequest) =
        authService.createChallenge(request)

    @PostMapping("/auth/device/challenge")
    fun deviceChallenge(@Valid @RequestBody request: DeviceChallengeRequest) =
        authService.createDeviceChallenge(request)

    @PostMapping("/auth/device/login")
    fun deviceLogin(@Valid @RequestBody request: DeviceLoginRequest) =
        authService.deviceLogin(request)

    @PostMapping("/auth/login")
    fun login(@Valid @RequestBody request: LoginRequest) =
        authService.login(request)

    @PostMapping("/auth/rebind-device")
    fun rebindDevice(@Valid @RequestBody request: RebindDeviceRequest) =
        authService.rebindDevice(request)

    @PostMapping("/auth/device/trial-identity")
    fun rememberTrialIdentity(@Valid @RequestBody request: TrialDeviceIdentityRequest): Map<String, String> {
        authService.rememberTrialIdentity(currentActor(), request.trialDeviceId, request.oaid)
        return mapOf("status" to "recorded")
    }

    @PostMapping("/auth/logout")
    fun logout(): Map<String, String> {
        authService.logout(currentActor())
        return mapOf("status" to "logged_out")
    }

    @PostMapping("/auth/refresh")
    fun refresh() = authService.refresh(currentActor())

    @PostMapping("/admin/auth/login")
    fun adminLogin(@Valid @RequestBody request: AdminLoginRequest) =
        authService.adminLogin(request)
}
