package com.autocall.license

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AdminBootstrapPolicyTest {
    @Test
    fun `allows short password only in explicit local demo profile`() {
        assertDoesNotThrow {
            AdminBootstrapPolicy.validate("admin", "admin", allowWeakPassword = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AdminBootstrapPolicy.validate("admin", "admin", allowWeakPassword = false)
        }
    }

    @Test
    fun `requires an admin username and nonempty password`() {
        assertThrows(IllegalArgumentException::class.java) {
            AdminBootstrapPolicy.validate("", "admin", allowWeakPassword = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AdminBootstrapPolicy.validate("admin", "", allowWeakPassword = true)
        }
    }
}
