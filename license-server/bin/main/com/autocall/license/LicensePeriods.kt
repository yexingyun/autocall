package com.autocall.license

import java.time.Instant

data class LicensePeriod(
    val startsAt: Instant,
    val expiresAt: Instant,
)

object LicensePeriods {
    fun extend(currentExpiry: Instant?, serverTime: Instant, durationSeconds: Long): LicensePeriod {
        require(durationSeconds > 0) { "License duration must be positive." }
        val startsAt = currentExpiry?.takeIf { it.isAfter(serverTime) } ?: serverTime
        return LicensePeriod(startsAt, startsAt.plusSeconds(durationSeconds))
    }
}
