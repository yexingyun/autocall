package com.autocall.license

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.Instant

class LicensePeriodsTest {
    private val now = Instant.parse("2026-12-21T04:00:00Z")

    @Test
    fun `renewal starts at current expiry when license is still active`() {
        val currentExpiry = now.plusSeconds(3600)

        val period = LicensePeriods.extend(currentExpiry, now, 7 * 86400L)

        assertEquals(currentExpiry, period.startsAt)
        assertEquals(currentExpiry.plusSeconds(7 * 86400L), period.expiresAt)
    }

    @Test
    fun `renewal starts at server time when current license is expired`() {
        val period = LicensePeriods.extend(now.minusSeconds(1), now, 30 * 86400L)

        assertEquals(now, period.startsAt)
        assertEquals(now.plusSeconds(30 * 86400L), period.expiresAt)
    }

    @Test
    fun `zero or negative plan duration is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            LicensePeriods.extend(null, now, 0)
        }
    }
}
