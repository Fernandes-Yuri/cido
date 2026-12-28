package br.com.cido

import android.app.KeyguardManager
import androidx.biometric.BiometricManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.security.AuthenticationStage
import br.com.cido.security.DeviceAuthenticationResult
import br.com.cido.ui.state.SessionCoordinator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceAuthenticationDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun awaitLocked() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Cido bloqueado").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Cido bloqueado").assertIsDisplayed()
        compose.onNodeWithText("Saldo do mês").assertDoesNotExist()
    }

    @Test
    fun protectedColdStartRecreationAndUnavailableAuthenticationKeepContentHidden() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = (context.applicationContext as CidoApplication).container
        val original = runBlocking {
            CidoInitialSeeder.seedIfNeeded(container.database)
            requireNotNull(container.database.localProfileDao().get())
        }
        try {
            runBlocking {
                container.database.localProfileDao().upsert(original.copy(
                    onboardingCompletedAt = original.onboardingCompletedAt ?: System.currentTimeMillis(),
                    biometricLockEnabled = true,
                ))
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitLocked()
                scenario.recreate()
                awaitLocked()
                val deviceSecure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
                val biometricAvailable = BiometricManager.from(context).canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG,
                ) == BiometricManager.BIOMETRIC_SUCCESS
                // Exercise real native unavailability on headless KVM, without modifying its PIN.
                if (!deviceSecure && !biometricAvailable) {
                    compose.onNodeWithText("Desbloquear").performClick()
                    compose.waitUntil(10_000) {
                        compose.onAllNodesWithText("Configure um PIN", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    awaitLocked()
                }
                scenario.onActivity { activity ->
                    val session = ViewModelProvider(activity)["prod-session", SessionCoordinator::class.java]
                    var changes = 0
                    session.requestAuthentication("Alteração protegida") { changes++ }
                    val id = requireNotNull(session.authenticationRequest.value).id
                    session.markAuthenticationStage(id, AuthenticationStage.CREDENTIAL)
                    session.completeAuthentication(id, DeviceAuthenticationResult.Denied("Cancelado"))
                    session.completeAuthentication(id, DeviceAuthenticationResult.Authenticated)
                    assertEquals(0, changes)
                    assertNull(session.authenticationRequest.value)
                }
                awaitLocked()
                scenario.onActivity { activity ->
                    val session = ViewModelProvider(activity)["prod-session", SessionCoordinator::class.java]
                    var changes = 0
                    session.requestAuthentication("Ação sintética de teste") { changes++ }
                    val id = requireNotNull(session.authenticationRequest.value).id
                    session.markAuthenticationStage(id, AuthenticationStage.CREDENTIAL)
                    // Exercise the coordinator contract; this does not simulate a physical sensor.
                    session.completeAuthentication(id, DeviceAuthenticationResult.Authenticated)
                    session.completeAuthentication(id, DeviceAuthenticationResult.Authenticated)
                    assertEquals(1, changes)
                    assertEquals(false, session.isLocked.value)
                }
                scenario.recreate()
                compose.waitForIdle()
                scenario.onActivity { activity ->
                    val session = ViewModelProvider(activity)["prod-session", SessionCoordinator::class.java]
                    assertEquals(false, session.isLocked.value)
                }
            }
        } finally {
            runBlocking { container.database.localProfileDao().upsert(original) }
        }
    }
}
