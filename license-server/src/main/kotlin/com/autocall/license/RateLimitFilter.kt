package com.autocall.license

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
class RateLimitFilter(
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
) : OncePerRequestFilter() {
    private val lastCleanupEpochSecond = AtomicLong(0)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val rule = ruleFor(request.requestURI)
        if (rule == null) {
            filterChain.doFilter(request, response)
            return
        }

        val now = Instant.now(clock)
        cleanupOldBuckets(now)
        val bucketKey = "${clientAddress(request)}:${rule.name}"
        val windowStart = now.truncatedTo(ChronoUnit.MINUTES)
        val count = jdbc.queryForObject(
            """
            INSERT INTO api_rate_limit_buckets(bucket_key, window_start, request_count)
            VALUES (?, ?, 1)
            ON CONFLICT (bucket_key, window_start)
            DO UPDATE SET request_count = api_rate_limit_buckets.request_count + 1
            RETURNING request_count
            """.trimIndent(),
            Int::class.java,
            bucketKey,
            windowStart.toDatabaseTime(),
        ) ?: 1

        if (count > rule.limit) {
            response.status = 429
            response.contentType = "application/json"
            response.characterEncoding = Charsets.UTF_8.name()
            response.setHeader("Retry-After", "60")
            response.writer.write(
                """{"code":"RATE_LIMITED","message":"Too many requests. Please retry shortly.","requestId":"${UUID.randomUUID()}"}""",
            )
            return
        }
        filterChain.doFilter(request, response)
    }

    private fun cleanupOldBuckets(now: Instant) {
        val current = now.epochSecond
        val previous = lastCleanupEpochSecond.get()
        if (current - previous < CLEANUP_INTERVAL_SECONDS ||
            !lastCleanupEpochSecond.compareAndSet(previous, current)
        ) return
        jdbc.update(
            "DELETE FROM api_rate_limit_buckets WHERE window_start < ?",
            now.minus(2, ChronoUnit.HOURS).toDatabaseTime(),
        )
    }

    private fun clientAddress(request: HttpServletRequest): String {
        val forwarded = request.getHeader("X-Forwarded-For")
            ?.split(',')
            ?.lastOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 128 }
        return forwarded ?: request.remoteAddr.take(128)
    }

    private fun ruleFor(path: String): RateRule? = when {
        path == "/api/v1/auth/referral-register" -> RateRule("referral-register", 10)
        path == "/api/v1/auth/rebind-device" -> RateRule("rebind-device", 10)
        path == "/api/v1/auth/first-bind" -> RateRule("first-bind", 10)
        path == "/api/v1/agent/change-password" -> RateRule("agent-change-password", 10)
        path == "/api/v1/agent/auth/login" -> RateRule("agent-login", 10)
        path == "/api/v1/auth/register" -> RateRule("register", 10)
        path == "/api/v1/auth/register/device" -> RateRule("device-register", 10)
        path == "/api/v1/auth/challenge" -> RateRule("auth-challenge", 30)
        path == "/api/v1/auth/device/challenge" -> RateRule("device-auth-challenge", 30)
        path == "/api/v1/auth/device/login" -> RateRule("device-auth-login", 20)
        path == "/api/v1/auth/login" -> RateRule("auth-login", 10)
        path == "/api/v1/admin/auth/login" -> RateRule("admin-login", 10)
        path == "/api/v1/license/redeem" -> RateRule("license-redeem", 20)
        else -> null
    }

    private data class RateRule(val name: String, val limit: Int)

    private companion object {
        const val CLEANUP_INTERVAL_SECONDS = 300
    }
}
