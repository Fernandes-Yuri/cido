package br.com.cido.vault

import br.com.cido.core.vault.provider.DriveProviderException
import java.io.IOException
import java.nio.file.FileSystemException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AutomaticBackupRunnerTest {
    private val day = LocalDate.of(2026, 12, 28)
    private val targets = AutomaticDestination.entries

    @Test
    fun `failed monthly destinations remain due and never rotate existing backups`() = runBlocking {
        val states = mutableMapOf<AutomaticDestination, AutomaticBackupState>()
        var exports = 0
        repeat(2) { offset ->
            AutomaticBackupRunner().run(targets, Frequency.MONTHLY, day.plusDays(offset.toLong()),
                read = { states[it] ?: AutomaticBackupState() }, persist = { t, s -> states[t] = s },
                export = { exports++; throw IOException("offline") },
                cleanup = { fail("Never delete an older backup after a failed export") })
        }
        assertEquals(4, exports)
        states.values.forEach {
            assertNull(it.lastSuccess)
            assertEquals(day.plusDays(1), it.lastAttempt)
            assertTrue(it.due(Frequency.MONTHLY, day.plusDays(1)))
        }
    }

    @Test
    fun `retry only failed destination and preserve completed local copy`() = runBlocking {
        val states = mutableMapOf<AutomaticDestination, AutomaticBackupState>()
        val exports = mutableListOf<AutomaticDestination>()
        repeat(2) { attempt ->
            AutomaticBackupRunner().run(targets, Frequency.MONTHLY, day,
                read = { states[it] ?: AutomaticBackupState() }, persist = { t, s -> states[t] = s },
                export = {
                    exports += it
                    if (it == AutomaticDestination.DRIVE && attempt == 0) throw IOException("offline")
                }, cleanup = {})
        }
        assertEquals(listOf(AutomaticDestination.LOCAL, AutomaticDestination.DRIVE, AutomaticDestination.DRIVE), exports)
        assertTrue(states.values.all { it.lastSuccess == day && it.problem == null })
    }

    @Test
    fun `failed rotation preserves successful copy and retries cleanup without another export`() = runBlocking {
        var state = AutomaticBackupState()
        var exports = 0
        var cleanups = 0
        repeat(2) { attempt ->
            AutomaticBackupRunner().run(listOf(AutomaticDestination.LOCAL), Frequency.WEEKLY, day,
                read = { state }, persist = { _, s -> state = s }, export = { exports++ },
                cleanup = { cleanups++; if (attempt == 0) throw SecurityException("revoked") })
            assertEquals(day, state.lastSuccess)
            assertEquals(attempt == 0, state.cleanupPending)
        }
        assertEquals(1, exports)
        assertEquals(2, cleanups)
    }

    @Test
    fun `cancellation keeps previously completed destination without inventing a second success`() = runBlocking {
        val states = mutableMapOf<AutomaticDestination, AutomaticBackupState>()
        try {
            AutomaticBackupRunner().run(targets, Frequency.WEEKLY, day,
                read = { states[it] ?: AutomaticBackupState() }, persist = { t, s -> states[t] = s },
                export = { if (it == AutomaticDestination.DRIVE) throw CancellationException("stopped") }, cleanup = {})
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(day, states[AutomaticDestination.LOCAL]?.lastSuccess)
            assertNull(states[AutomaticDestination.DRIVE]?.lastSuccess)
        }
    }

    @Test
    fun `classify actionable failures and bound transient retries`() {
        assertEquals(BackupProblem.AUTHORIZATION, classifyBackupProblem(DriveProviderException.AuthExpired()))
        assertEquals(BackupProblem.PERMISSION, classifyBackupProblem(SecurityException("revoked")))
        assertEquals(BackupProblem.STORAGE, classifyBackupProblem(FileSystemException("synthetic", null, "No space")))
        assertEquals(BackupProblem.TEMPORARY, classifyBackupProblem(DriveProviderException.HttpFailure(503, "busy")))
        assertEquals(BackupCycleDecision.RETRY, automaticBackupDecision(listOf(AutomaticBackupState(problem = BackupProblem.TEMPORARY)), 0))
        assertEquals(BackupCycleDecision.INTERVENTION, automaticBackupDecision(listOf(AutomaticBackupState(problem = BackupProblem.TEMPORARY)), 5))
        assertEquals(BackupCycleDecision.INTERVENTION, automaticBackupDecision(listOf(AutomaticBackupState(problem = BackupProblem.AUTHORIZATION)), 0))
        assertEquals(BackupCycleDecision.SUCCESS, automaticBackupDecision(listOf(AutomaticBackupState(lastSuccess = day)), 0))
    }
}
