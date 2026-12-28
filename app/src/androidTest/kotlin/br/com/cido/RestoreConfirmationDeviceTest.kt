package br.com.cido

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.vault.format.VaultHeader
import br.com.cido.core.vault.manager.VaultRestorePreview
import br.com.cido.ui.cofre.RestoreConfirmation
import br.com.cido.ui.state.RestoreDataCounts
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestoreConfirmationDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun replacementWarningComparisonAndSeparateBackupActionRemainReachableAtLargeFont() {
        var replacements = 0
        var previousCopies = 0
        val preview = VaultRestorePreview(
            header = VaultHeader(appVersion = "1.8", appVersionCode = 10800, schemaVersion = 11,
                createdAtEpochMs = 1_799_000_000_000L, payloadPlainSizeBytes = 100L,
                payloadSha256Hex = "0".repeat(64)),
            transactionCount = 2, accountCount = 1, categoryCount = 10, requiresSchemaMigration = false,
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                        CidoTheme {
                            RestoreConfirmation(preview, RestoreDataCounts(7, 2, 12, 0, 0, 0, 0, 0),
                                dismiss = {}, saveCurrent = { previousCopies++ }, confirm = { replacements++ })
                        }
                    }
                }
            }
            compose.onNodeWithText("Os dados atuais serão SUBSTITUÍDOS pelos do backup. Não haverá mesclagem.").assertIsDisplayed()
            compose.onNodeWithText("Transações: 7 → 2").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Salvar cópia atual primeiro").performScrollTo().performClick()
            compose.runOnIdle {
                assertEquals(1, previousCopies)
                assertEquals(0, replacements)
            }
            compose.onNodeWithText("Autorizar e substituir").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(1, replacements) }
        }
    }
}
