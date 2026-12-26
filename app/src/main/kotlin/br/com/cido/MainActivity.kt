package br.com.cido

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import br.com.cido.ui.navigation.CidoAppRoot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Main entry activity extending [FragmentActivity] so `BiometricPrompt` works natively.
 *
 * Applies `FLAG_SECURE` by default before rendering any UI and synchronizes dynamically with
 * `local_profile.flag_secure_enabled`.
 */
class MainActivity : FragmentActivity() {
    private val _pendingShortcutAction = MutableStateFlow<String?>(null)
    val pendingShortcutAction: StateFlow<String?> = _pendingShortcutAction.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyFlagSecure(enabled = true)
        captureShortcutAction(intent)

        val appContainer = (application as CidoApplication).container
        setContent {
            CidoAppRoot(
                container = appContainer,
                activity = this,
                onFlagSecureChanged = ::applyFlagSecure,
                pendingShortcutAction = pendingShortcutAction,
                onConsumeShortcutAction = { _pendingShortcutAction.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureShortcutAction(intent)
    }

    private fun captureShortcutAction(intent: Intent?) {
        when (intent?.action) {
            "br.com.cido.OPEN_OCR",
            "br.com.cido.OPEN_MANUAL",
            "br.com.cido.BACKUP",
            -> _pendingShortcutAction.value = intent.action
        }
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled && !BuildConfig.ALLOW_SCREENSHOT_CAPTURE) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
