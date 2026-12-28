package br.com.cido.core.vault.manager

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestoreJournalDeviceTest {
    @Test
    fun interruptedReplacementRecoversOriginalAndRemovesJournal() {
        exerciseRecovery(corruptSnapshot = false)
    }

    @Test
    fun invalidSnapshotNeverReplacesTargetAndRemainsAvailableForRecovery() {
        exerciseRecovery(corruptSnapshot = true)
    }

    @Test
    fun interruptedRestoreToNewDatabaseReturnsToAbsentState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "journal-new-${UUID.randomUUID()}.db"
        val stage = File(context.noBackupFilesDir, "restore_${UUID.randomUUID()}").apply { mkdirs() }
        val rollback = File(stage, "rollback").apply { mkdirs() }
        val target = context.getDatabasePath(name)
        val journal = RestoreJournal(context)
        try {
            assertFalse(target.exists())
            journal.prepare(target, rollback)
            target.parentFile?.mkdirs()
            target.writeBytes("synthetic-incomplete-target".toByteArray())
            assertTrue(journal.recover())
            assertFalse(target.exists())
            assertFalse(journal.exists())
        } finally {
            journal.clear()
            stage.deleteRecursively()
            context.deleteDatabase(name)
        }
    }

    private fun exerciseRecovery(corruptSnapshot: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "journal-${UUID.randomUUID()}.db"
        val stage = File(context.noBackupFilesDir, "restore_${UUID.randomUUID()}").apply { mkdirs() }
        val rollback = File(stage, "rollback").apply { mkdirs() }
        val previous = "synthetic-original-encrypted-payload".toByteArray()
        val replacement = "synthetic-replacement-encrypted-payload".toByteArray()
        val snapshot = File(rollback, name).apply { writeBytes(previous) }
        val target = context.getDatabasePath(name).apply { parentFile?.mkdirs(); writeBytes(replacement) }
        val journal = RestoreJournal(context)
        try {
            journal.prepare(target, rollback)
            assertTrue(journal.exists())
            if (corruptSnapshot) {
                snapshot.writeBytes("damaged".toByteArray())
                try {
                    journal.recover()
                    fail("Invalid recovery copy must not replace a database")
                } catch (_: IllegalStateException) {
                    assertArrayEquals(replacement, target.readBytes())
                    assertTrue(journal.exists())
                    assertTrue(rollback.exists())
                }
                snapshot.writeBytes(previous)
            }
            assertTrue(journal.recover())
            assertArrayEquals(previous, target.readBytes())
            assertFalse(journal.exists())
            assertFalse(stage.exists())
            assertFalse(journal.recover())
        } finally {
            journal.clear()
            stage.deleteRecursively()
            context.deleteDatabase(name)
        }
    }
}
