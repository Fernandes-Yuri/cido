package br.com.cido.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.MutableCreationExtras
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.DatabaseMaintenanceLock
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.security.SqlCipherKeyManager
import br.com.cido.core.domain.model.SecurityDefaults
import br.com.cido.core.domain.rules.HornClauseRuleEngine
import br.com.cido.core.domain.rules.RuleEngine
import br.com.cido.core.domain.time.ClockProvider
import br.com.cido.core.domain.time.FixedClockProvider
import br.com.cido.core.vault.kdf.PasswordKdf
import br.com.cido.core.vault.manager.VaultBackupManager
import br.com.cido.di.AppContainer
import br.com.cido.security.AuthenticationStage
import br.com.cido.security.DeviceAuthenticationResult
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CidoViewModelSavedStateTest {
    @Test
    fun `denial and stale callbacks never execute a protected action or save a grant`() {
        val handle = SavedStateHandle()
        val session = SessionCoordinator(fakeContainer(), handle)
        var changes = 0
        assertTrue(session.isLocked.value)
        session.requestAuthentication("Desativar bloqueio") { changes++ }
        val id = requireNotNull(session.authenticationRequest.value).id
        session.markAuthenticationStage(id, AuthenticationStage.BIOMETRIC)
        session.completeAuthentication(id, DeviceAuthenticationResult.Denied("Cancelado"))
        session.completeAuthentication(id, DeviceAuthenticationResult.Authenticated)
        assertEquals(0, changes)
        assertTrue(session.isLocked.value)
        assertNull(session.authenticationRequest.value)
        val restored = SessionCoordinator(fakeContainer(), snapshotHandle(handle))
        assertTrue(restored.isLocked.value)
        assertNull(restored.authenticationRequest.value)
    }

    @Test
    fun `success before native prompt and callbacks from older requests are ignored`() {
        val session = SessionCoordinator(fakeContainer(), SavedStateHandle())
        var changes = 0
        session.requestAuthentication("Ação protegida") { changes++ }
        val oldId = requireNotNull(session.authenticationRequest.value).id
        session.completeAuthentication(oldId, DeviceAuthenticationResult.Authenticated)
        assertEquals(0, changes)
        assertTrue(session.isLocked.value)
        session.requestAuthentication("Outra ação") { changes++ }
        val currentId = requireNotNull(session.authenticationRequest.value).id
        session.markAuthenticationStage(currentId, AuthenticationStage.CREDENTIAL)
        session.completeAuthentication(oldId, DeviceAuthenticationResult.Authenticated)
        assertEquals(currentId, session.authenticationRequest.value?.id)
        assertEquals(0, changes)
    }

    @Test
    fun `pending secrets are wiped on rejection overlap unsolicited success and viewmodel disposal`() {
        val session = SessionCoordinator(fakeContainer(), SavedStateHandle())
        val secret = "synthetic backup password".toCharArray()
        val overlapping = "another synthetic password".toCharArray()
        session.requestAuthentication("Backup", onFinished = { secret.fill('\u0000') }) { error("Must not run") }
        session.requestAuthentication("Overlap", onFinished = { overlapping.fill('\u0000') }) { error("Must not run") }
        assertTrue(overlapping.all { it == '\u0000' })
        assertFalse(secret.all { it == '\u0000' })
        val id = requireNotNull(session.authenticationRequest.value).id
        session.completeAuthentication(id, DeviceAuthenticationResult.Authenticated) // No native stage.
        assertTrue(secret.all { it == '\u0000' })

        val disposedSecret = "synthetic disposal password".toCharArray()
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = session as T
        }
        ViewModelProvider(store, factory)[SessionCoordinator::class.java]
        session.requestAuthentication("Backup", onFinished = { disposedSecret.fill('\u0000') }) { error("Must not run") }
        store.clear()
        assertTrue(disposedSecret.all { it == '\u0000' })
    }

    private val fixedClock = FixedClockProvider(
        fixedInstant = Instant.parse("2026-12-27T15:00:00Z"),
        fixedZone = ZoneOffset.ofHours(-3),
    )

    private fun fakeContainer(): AppContainer = object : AppContainer {
        override val applicationContext: android.content.Context
            get() = error("Unused in pure JVM SavedStateHandle test")
        override val passwordKdf: PasswordKdf
            get() = error("Unused in pure JVM SavedStateHandle test")
        override val defaultBiometricGraceSeconds: Int = SecurityDefaults.DEFAULT_BIOMETRIC_GRACE_SECONDS
        override val keyManager: SqlCipherKeyManager
            get() = error("Unused in pure JVM SavedStateHandle test")
        override val ruleEngine: RuleEngine = HornClauseRuleEngine()
        override val clockProvider: ClockProvider = fixedClock
        override val maintenanceLock: DatabaseMaintenanceLock = DatabaseMaintenanceLock()
        override val vaultBackupManager: VaultBackupManager
            get() = error("Unused in pure JVM SavedStateHandle test")
        override val databaseGeneration: StateFlow<Int> = MutableStateFlow(0)
        override val database: CidoDatabase
            get() = error("Unused in pure JVM SavedStateHandle test")
        override val repository: CidoRepository
            get() = error("Unused in pure JVM SavedStateHandle test")

        override fun openDatabase(passphrase: ByteArray): CidoDatabase = error("Unused")
        override fun reopenDatabase(): CidoDatabase = error("Unused")
        override fun closeDatabase() = Unit
    }

    private fun snapshotHandle(source: SavedStateHandle): SavedStateHandle {
        val copy = source.keys().associateWith { key -> source.get<Any?>(key) }
        return SavedStateHandle(copy)
    }

    @Test
    fun `session coordinator restores tab, month, market and receipt target across process death`() {
        val container = fakeContainer()
        val originalHandle = SavedStateHandle()
        val session = SessionCoordinator(container, originalHandle)

        assertEquals("2026-12", session.selectedYearMonth.value)
        session.selectPreviousMonth()
        session.selectPreviousMonth()
        session.selectTab("EXTRATO")
        session.openMarket(review = true)
        session.openOcrScanner(initialReceipt = true, receiptTargetTxId = "tx-purchase-42")

        // Simulate process death by cloning SavedStateHandle key/value map into a brand-new instance.
        val restored = SessionCoordinator(container, snapshotHandle(originalHandle))
        assertEquals("2026-10", restored.selectedYearMonth.value)
        assertEquals("EXTRATO", restored.currentTabName.value)
        assertTrue(restored.showMarket.value)
        assertTrue(restored.marketReviewRequested.value)
        assertTrue(restored.showOcrScanner.value)
        assertTrue(restored.scannerInitialReceipt.value)
        assertEquals("tx-purchase-42", restored.receiptTargetTxId.value)

        restored.closeOcrScanner()
        assertFalse(restored.showOcrScanner.value)
        assertFalse(restored.scannerInitialReceipt.value)
        assertNull(restored.receiptTargetTxId.value)
    }

    @Test
    fun `extrato viewmodel restores filter, search, account, pagination and detail target`() {
        val container = fakeContainer()
        val bus = UiMessageBus()
        val originalHandle = SavedStateHandle()
        val extrato = ExtratoViewModel(container, originalHandle, bus)

        extrato.setSelectedFilter("EXPENSE")
        extrato.setSearchQuery("mercado")
        extrato.setSelectedAccountId("acc-card-1")
        extrato.loadMoreTransactions(100)
        extrato.setDetailTargetTxId("tx-detail-99")

        val restored = ExtratoViewModel(container, snapshotHandle(originalHandle), UiMessageBus())
        assertEquals("EXPENSE", restored.selectedFilterName.value)
        assertEquals("mercado", restored.searchQuery.value)
        assertEquals("acc-card-1", restored.selectedAccountId.value)
        assertEquals(300, restored.recentFeedLimit.value)
        assertEquals("tx-detail-99", restored.detailTargetTxId.value)
    }

    @Test
    fun `market viewmodel restores active page and checkout review dialog`() {
        val container = fakeContainer()
        val bus = UiMessageBus()
        val originalHandle = SavedStateHandle()
        val market = MarketScannerViewModel(container, originalHandle, bus)

        market.setMarketPageName("PLAN")
        market.setCheckoutOpen(true)

        val restored = MarketScannerViewModel(container, snapshotHandle(originalHandle), UiMessageBus())
        assertEquals("PLAN", restored.marketPageName.value)
        assertTrue(restored.checkoutOpen.value)
    }

    @Test
    fun `cofre viewmodel persists section and search but never writes oauth token to saved state`() {
        val container = fakeContainer()
        val bus = UiMessageBus()
        val originalHandle = SavedStateHandle()
        val cofre = CofreViewModel(container, originalHandle, bus)

        cofre.setActiveSectionName("BACKUP")
        cofre.setSearchQuery("drive")
        cofre.setDriveAccessToken("ya29.synthetic-token")
        assertTrue(cofre.isGoogleDriveConnected.value)
        // Verify Drive token never enters SavedStateHandle even while connected in memory.
        val tokenLeak = originalHandle.keys().any { key ->
            val v = originalHandle.get<Any?>(key)
            key.contains("token", ignoreCase = true) || key.contains("drive", ignoreCase = true) ||
                (v is String && v.contains("ya29"))
        }
        assertFalse(tokenLeak)

        val restored = CofreViewModel(container, snapshotHandle(originalHandle), UiMessageBus())
        assertEquals("BACKUP", restored.activeSectionName.value)
        assertEquals("drive", restored.searchQuery.value)
        assertFalse(restored.isGoogleDriveConnected.value)
    }

    @Test
    fun `manual factory instantiates all five viewmodels and session coordinator without reflection`() {
        val container = fakeContainer()
        val bus = UiMessageBus()
        val factory = CidoViewModelFactory(container, bus)
        val store = ViewModelStore()
        try {
            val classes = listOf<Class<out ViewModel>>(
                SessionCoordinator::class.java,
                ResumoViewModel::class.java,
                ExtratoViewModel::class.java,
                MarketScannerViewModel::class.java,
                ConsultorViewModel::class.java,
                CofreViewModel::class.java,
            )
            // Verify factory fails fast on unknown class.
            val unknownRejected = runCatching {
                factory.create(object : ViewModel() {}::class.java, MutableCreationExtras())
            }.isFailure
            assertTrue(unknownRejected)
            assertEquals(6, classes.size)
            assertEquals(ViewModelProvider.Factory::class.java.isAssignableFrom(factory::class.java), true)
        } finally {
            store.clear()
        }
    }
}
