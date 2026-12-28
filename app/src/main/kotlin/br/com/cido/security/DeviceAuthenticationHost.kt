package br.com.cido.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

val LocalSensitiveActionAuthenticator = staticCompositionLocalOf<SensitiveActionAuthenticator> {
    error("Device authentication host is required")
}

/** Registers callbacks even while locked, and reattaches to the native prompt after rotation. */
@Composable
fun DeviceAuthenticationHost(
    activity: FragmentActivity,
    request: DeviceAuthenticationRequest?,
    currentRequest: () -> DeviceAuthenticationRequest?,
    onStage: (String, AuthenticationStage) -> Unit,
    onResult: (String, DeviceAuthenticationResult) -> Unit,
) {
    val keyguard = remember(activity) { activity.getSystemService(KeyguardManager::class.java) }
    // Only a request identifier is saved. The grant and action remain in the ViewModel's memory.
    var credentialRequestId by rememberSaveable { mutableStateOf<String?>(null) }
    val credentialLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = credentialRequestId
        credentialRequestId = null
        if (id != null && currentRequest()?.id == id && currentRequest()?.stage == AuthenticationStage.CREDENTIAL) {
            onResult(id, if (result.resultCode == Activity.RESULT_OK) {
                DeviceAuthenticationResult.Authenticated
            } else {
                DeviceAuthenticationResult.Denied("Autenticação cancelada. Seus dados continuam protegidos.")
            })
        }
    }

    @Suppress("DEPRECATION") // Compatibility with Android 8–10; modern devices use BiometricPrompt.
    fun launchCredential(id: String, title: String) {
        val intent = keyguard?.takeIf { it.isDeviceSecure }
            ?.createConfirmDeviceCredentialIntent(title, "Confirme o bloqueio do seu aparelho.")
        if (intent == null) {
            onResult(id, DeviceAuthenticationResult.Denied("Configure um PIN, padrão ou senha no aparelho para continuar."))
            return
        }
        try {
            credentialRequestId = id
            onStage(id, AuthenticationStage.CREDENTIAL)
            credentialLauncher.launch(intent)
        } catch (_: Exception) {
            credentialRequestId = null
            onResult(id, DeviceAuthenticationResult.Denied("Não foi possível abrir a confirmação do aparelho. Tente novamente."))
        }
    }

    val prompt = remember(activity, request?.id) {
        val id = request?.id
        val title = request?.title.orEmpty()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (id != null && currentRequest()?.id == id && currentRequest()?.stage == AuthenticationStage.BIOMETRIC) {
                    onResult(id, DeviceAuthenticationResult.Authenticated)
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (id == null || currentRequest()?.id != id || currentRequest()?.stage != AuthenticationStage.BIOMETRIC) return
                val legacyFallback = Build.VERSION.SDK_INT < 30 && keyguard?.isDeviceSecure == true &&
                    errorCode in setOf(BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_LOCKOUT,
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT, BiometricPrompt.ERROR_HW_UNAVAILABLE)
                if (legacyFallback) {
                    launchCredential(id, title)
                } else {
                    onResult(id, DeviceAuthenticationResult.Denied(
                        "Autenticação não concluída. Tente novamente ou use o bloqueio do aparelho.",
                    ))
                }
            }
            // A failed match is non-terminal: leave the system prompt open, without granting access.
        })
    }

    LaunchedEffect(request?.id) {
        val pending = request ?: return@LaunchedEffect
        kotlinx.coroutines.delay(120_000L)
        prompt.cancelAuthentication()
        onResult(pending.id, DeviceAuthenticationResult.Denied("Autenticação expirada. Tente novamente."))
    }

    LaunchedEffect(request?.id) {
        val active = request?.takeIf { it.stage == AuthenticationStage.REQUESTED } ?: return@LaunchedEffect
        val manager = BiometricManager.from(activity)
        val route = DeviceAuthenticationPolicy.route(
            sdk = Build.VERSION.SDK_INT,
            biometricAvailable = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS,
            deviceSecure = keyguard?.isDeviceSecure == true,
        )
        when (route) {
            AuthenticationRoute.UNAVAILABLE -> onResult(active.id, DeviceAuthenticationResult.Denied(
                "Configure um PIN, padrão ou senha e, se desejar, cadastre sua biometria nas configurações do aparelho.",
            ))
            AuthenticationRoute.CREDENTIAL -> launchCredential(active.id, active.title)
            AuthenticationRoute.BIOMETRIC, AuthenticationRoute.BIOMETRIC_OR_CREDENTIAL -> {
                val authenticators = if (route == AuthenticationRoute.BIOMETRIC_OR_CREDENTIAL) {
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                } else {
                    BiometricManager.Authenticators.BIOMETRIC_STRONG
                }
                if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
                    onResult(active.id, DeviceAuthenticationResult.Denied("Autenticação indisponível agora. Tente novamente."))
                    return@LaunchedEffect
                }
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(active.title)
                    .setSubtitle("Confirme sua identidade no aparelho.")
                    .setAllowedAuthenticators(authenticators)
                    .apply {
                        if (route == AuthenticationRoute.BIOMETRIC) {
                            setNegativeButtonText(if (keyguard?.isDeviceSecure == true) "Usar PIN, padrão ou senha" else "Cancelar")
                        }
                    }.build()
                try {
                    onStage(active.id, AuthenticationStage.BIOMETRIC)
                    prompt.authenticate(info)
                } catch (_: Exception) {
                    onResult(active.id, DeviceAuthenticationResult.Denied("Não foi possível iniciar a autenticação. Tente novamente."))
                }
            }
        }
    }
}

fun openDeviceSecuritySettings(activity: Activity) {
    val intent = if (Build.VERSION.SDK_INT >= 30) {
        Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
    } else {
        Intent(Settings.ACTION_SECURITY_SETTINGS)
    }
    activity.startActivity(intent)
}
