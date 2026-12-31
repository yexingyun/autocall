package com.autocall.license

import jakarta.validation.Valid
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class LicenseController(private val licenseService: LicenseService) {
    @GetMapping("/me")
    fun me(): AccountResponse {
        val actor = currentActor()
        return licenseService.account(actor)
    }

    @GetMapping("/license/status")
    fun status() = licenseService.status(currentActor())

    @GetMapping("/license/history")
    fun history() = licenseService.history(currentActor())

    @PostMapping("/license/redeem")
    fun redeem(@Valid @RequestBody request: RedeemRequest) =
        licenseService.redeem(currentActor(), request)
}
