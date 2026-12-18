package no.fdk.catalogbackend.security

import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt

/** The user behind the current request, as named by their token. */
data class AuthenticatedUser(val id: String, val email: String?, val name: String?)

fun currentUser(): AuthenticatedUser? {
    val authentication = SecurityContextHolder.getContext().authentication
    val jwt = authentication?.principal as? Jwt
    return when {
        jwt != null -> (jwt.getClaimAsString(USER_NAME) ?: jwt.subject)?.let { id ->
            AuthenticatedUser(id = id, email = jwt.getClaimAsString(EMAIL), name = jwt.getClaimAsString(NAME))
        }

        authentication != null && authentication.isAuthenticated && authentication !is AnonymousAuthenticationToken ->
            AuthenticatedUser(id = authentication.name, email = null, name = null)

        else -> null
    }
}

private const val USER_NAME = "user_name"
private const val EMAIL = "email"
private const val NAME = "name"
