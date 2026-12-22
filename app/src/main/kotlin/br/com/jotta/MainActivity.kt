package br.com.jotta

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import br.com.jotta.ui.navigation.JotaAppRoot

/**
 * Main entry activity extending [FragmentActivity] so `BiometricPrompt` works natively.
 *
 * Applies `FLAG_SECURE` by default before rendering any UI and synchronizes dynamically with
 * `local_profile.flag_secure_enabled`.
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyFlagSecure(enabled = true)

        val appContainer = (application as JotaApplication).container
        setContent {
            JotaAppRoot(
                container = appContainer,
                activity = this,
                onFlagSecureChanged = ::applyFlagSecure,
            )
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
