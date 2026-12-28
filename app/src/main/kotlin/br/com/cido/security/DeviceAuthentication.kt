package br.com.cido.security

/** Only a native success may authorize an operation. Capability checks never grant access. */
enum class AuthenticationRoute { BIOMETRIC, BIOMETRIC_OR_CREDENTIAL, CREDENTIAL, UNAVAILABLE }

object DeviceAuthenticationPolicy {
    fun route(sdk: Int, biometricAvailable: Boolean, deviceSecure: Boolean): AuthenticationRoute = when {
        sdk >= 30 && deviceSecure -> AuthenticationRoute.BIOMETRIC_OR_CREDENTIAL
        biometricAvailable -> AuthenticationRoute.BIOMETRIC
        deviceSecure -> AuthenticationRoute.CREDENTIAL
        else -> AuthenticationRoute.UNAVAILABLE
    }
}

/** In-memory access grant. Configuration changes retain it; process death never does. */
class SessionAccessGate {
    private var enabled: Boolean? = null
    private var authenticated = false
    private var backgroundAt: Long? = null
    private var graceMs = 0L

    val isLocked: Boolean get() = enabled == null || (enabled == true && !authenticated)

    fun configure(enabled: Boolean, graceSeconds: Int) {
        this.enabled = enabled
        graceMs = graceSeconds.coerceAtLeast(0).toLong() * 1_000L
    }

    fun background(now: Long) { backgroundAt = now }

    fun foreground(now: Long) {
        val stoppedAt = backgroundAt ?: return
        if (now - stoppedAt >= graceMs) authenticated = false
        backgroundAt = null
    }

    fun authenticated() {
        authenticated = true
        backgroundAt = null
    }
}

enum class AuthenticationStage { REQUESTED, BIOMETRIC, CREDENTIAL }

data class DeviceAuthenticationRequest(
    val id: String,
    val title: String,
    val stage: AuthenticationStage = AuthenticationStage.REQUESTED,
)

sealed interface DeviceAuthenticationResult {
    data object Authenticated : DeviceAuthenticationResult
    data class Denied(val message: String) : DeviceAuthenticationResult
}

class SensitiveActionAuthenticator(
    private val request: (String, () -> Unit, suspend () -> Unit) -> Unit,
) {
    fun authenticate(title: String, onFinished: () -> Unit = {}, action: suspend () -> Unit) =
        request(title, onFinished, action)
}
