package com.autocall.license

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.beans.factory.annotation.Value
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import org.springframework.boot.web.servlet.FilterRegistrationBean
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class ActorPrincipal(
    val userId: UUID,
    val role: String,
    val tokenHash: String,
    val mustChangePassword: Boolean = false,
)

@Configuration
@EnableMethodSecurity
class SecurityConfiguration {
    @Bean
    fun tokenAuthenticationFilter(jdbc: JdbcTemplate, clock: Clock) =
        TokenAuthenticationFilter(jdbc, clock)

    @Bean
    fun tokenAuthenticationFilterRegistration(
        filter: TokenAuthenticationFilter,
    ): FilterRegistrationBean<TokenAuthenticationFilter> =
        FilterRegistrationBean(filter).apply { isEnabled = false }

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        tokenAuthenticationFilter: TokenAuthenticationFilter,
    ): SecurityFilterChain = http
        .csrf { it.disable() }
        .cors { }
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .exceptionHandling {
            it.authenticationEntryPoint { _, response, _ ->
                writeSecurityError(response, 401, "UNAUTHENTICATED", "Please sign in.")
            }
            it.accessDeniedHandler { _, response, _ ->
                writeSecurityError(response, 403, "FORBIDDEN", "You do not have permission to perform this action.")
            }
        }
        .authorizeHttpRequests { it.anyRequest().permitAll() }
        .addFilterBefore(tokenAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
        .build()

    @Bean
    fun corsConfigurationSource(
        @Value("\${app.allowed-origin}") allowedOrigin: String,
    ): CorsConfigurationSource {
        val configuration = CorsConfiguration().apply {
            allowedOrigins = listOf(allowedOrigin)
            allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "OPTIONS")
            allowedHeaders = listOf("Authorization", "Content-Type")
            allowCredentials = false
            maxAge = 3600
        }
        return UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/api/**", configuration)
        }
    }
}

private fun writeSecurityError(
    response: HttpServletResponse,
    status: Int,
    code: String,
    message: String,
) {
    response.status = status
    response.contentType = "application/json"
    response.characterEncoding = Charsets.UTF_8.name()
    response.writer.write(
        """{"code":"$code","message":"$message","requestId":"${UUID.randomUUID()}"}""",
    )
}

class TokenAuthenticationFilter(
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val header = request.getHeader("Authorization")
        if (header != null) {
            val token = header.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")
            val tokenHash = token?.let(Crypto::sha256Hex)
            val actor = tokenHash?.let { hash ->
                jdbc.query(
                    """
                    SELECT u.id, u.role, COALESCE(a.must_change_password, FALSE) AS must_change_password
                    FROM sessions s
                    JOIN app_users u ON u.id = s.user_id
                    LEFT JOIN agents a ON a.account_user_id = u.id
                    WHERE s.token_hash = ? AND s.revoked_at IS NULL
                      AND s.expires_at > ? AND u.status = 'ACTIVE'
                    """.trimIndent(),
                    { result, _ ->
                        ActorPrincipal(
                            result.getObject("id", UUID::class.java),
                            result.getString("role"),
                            hash,
                            result.getBoolean("must_change_password"),
                        )
                    },
                    hash,
                    Instant.now(clock).toDatabaseTime(),
                ).firstOrNull()
            }
            if (actor == null) {
                writeSecurityError(response, 401, "UNAUTHENTICATED", "Please sign in again.")
                return
            }
            if (actor.role == "AGENT" && actor.mustChangePassword && request.requestURI !in setOf("/api/v1/agent/me", "/api/v1/agent/change-password", "/api/v1/auth/logout")) {
                writeSecurityError(response, 403, "PASSWORD_CHANGE_REQUIRED", "请先修改初始密码。")
                return
            }
            val authentication = UsernamePasswordAuthenticationToken(
                actor,
                null,
                listOf(SimpleGrantedAuthority("ROLE_${actor.role}")),
            )
            SecurityContextHolder.getContext().authentication = authentication
        }
        try {
            filterChain.doFilter(request, response)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }
}

fun currentActor(): ActorPrincipal =
    SecurityContextHolder.getContext().authentication?.principal as? ActorPrincipal
        ?: throw ApiException("UNAUTHENTICATED", org.springframework.http.HttpStatus.UNAUTHORIZED, "Please sign in.")
