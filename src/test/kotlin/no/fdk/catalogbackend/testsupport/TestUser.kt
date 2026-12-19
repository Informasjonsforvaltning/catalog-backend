package no.fdk.catalogbackend.testsupport

import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import java.time.Instant

const val TEST_USER_ID = "1924782563"
const val TEST_USER_NAME = "TEST USER"
const val TEST_USER_EMAIL = "test.user@example.com"

/** A JWT authentication for the test user, or with the given claims. */
fun jwtAuthentication(
    claims: Map<String, Any> = mapOf("user_name" to TEST_USER_ID, "name" to TEST_USER_NAME, "email" to TEST_USER_EMAIL),
): JwtAuthenticationToken = JwtAuthenticationToken(
    Jwt.withTokenValue("token")
        .header("alg", "none")
        .claims { it.putAll(claims) }
        .issuedAt(Instant.now())
        .expiresAt(Instant.now().plusSeconds(60))
        .build(),
)

/** Runs [block] as [authentication], then restores the previous security context. */
fun <T> asUser(authentication: Authentication = jwtAuthentication(), block: () -> T): T {
    val previous = SecurityContextHolder.getContext()
    SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext().apply { this.authentication = authentication })
    try {
        return block()
    } finally {
        SecurityContextHolder.setContext(previous)
    }
}
