package com.autocall.license

import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

@SpringBootApplication
class LicenseServerApplication {
    @Bean
    fun applicationClock(): Clock = Clock.systemUTC()

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder(12)

    @Bean
    fun secureRandom(): SecureRandom = SecureRandom()

    @Bean
    fun bootstrapAdmin(
        jdbc: JdbcTemplate,
        passwordEncoder: PasswordEncoder,
        clock: Clock,
        @org.springframework.beans.factory.annotation.Value("\${app.initial-admin-username}")
        username: String,
        @org.springframework.beans.factory.annotation.Value("\${app.initial-admin-password}")
        password: String,
        @org.springframework.beans.factory.annotation.Value("\${app.allow-weak-admin-password:false}")
        allowWeakPassword: Boolean,
    ) = ApplicationRunner {
        val admins = jdbc.queryForObject(
            "SELECT COUNT(*) FROM app_users WHERE role = 'ADMIN'",
            Long::class.java,
        ) ?: 0L
        if (admins > 0) return@ApplicationRunner
        AdminBootstrapPolicy.validate(username, password, allowWeakPassword)
        jdbc.update(
            """
            INSERT INTO app_users(id, login_name, password_hash, role, status, created_at)
            VALUES (?, ?, ?, 'ADMIN', 'ACTIVE', ?)
            """.trimIndent(),
            UUID.randomUUID(),
            username.trim().lowercase(),
            passwordEncoder.encode(password),
            Instant.now(clock).toDatabaseTime(),
        )
    }
}

internal object AdminBootstrapPolicy {
    fun validate(username: String, password: String, allowWeakPassword: Boolean) {
        require(username.isNotBlank()) { "INITIAL_ADMIN_USERNAME must not be blank." }
        require(
            if (allowWeakPassword) password.isNotBlank() else password.length >= 12,
        ) {
            if (allowWeakPassword) {
                "INITIAL_ADMIN_PASSWORD must not be blank."
            } else {
                "INITIAL_ADMIN_PASSWORD must contain at least 12 characters."
            }
        }
    }
}

fun main(args: Array<String>) {
    runApplication<LicenseServerApplication>(*args)
}

@Configuration
class TokenConfiguration {
    @Bean
    fun userSessionDuration(
        @org.springframework.beans.factory.annotation.Value("\${app.user-session-duration}") value: String,
    ): Duration = Duration.parse(value)

    @Bean
    fun adminSessionDuration(
        @org.springframework.beans.factory.annotation.Value("\${app.session-duration}") value: String,
    ): Duration = Duration.parse(value)
}
