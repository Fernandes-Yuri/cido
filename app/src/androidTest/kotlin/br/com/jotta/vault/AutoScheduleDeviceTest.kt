package br.com.jotta.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.io.File
import java.security.KeyStore
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoScheduleDeviceTest {
    @Test
    fun protectsPasswordReplacesJobAndErasesOnDisable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.noBackupFilesDir, "jota-auto")
        val work = WorkManager.getInstance(context)
        fun active() = work.getWorkInfosForUniqueWork("jota-auto").get().filterNot { it.state.isFinished }
        val sample = java.util.UUID.randomUUID().toString().toCharArray()
        try {
            val plan = Schedule(Frequency.DAILY, drive = true)
            AutoSchedule.enable(context, plan, sample)
            assertEquals(plan, AutoSchedule.read(context))
            assertFalse(file.readBytes().decodeToString().contains(String(sample)))
            val first = active().single().id.toString()
            val restored = requireNotNull(AutoSchedule.unlock(context, first, LocalDate.now())).second
            assertArrayEquals(sample, restored)
            restored.fill('\u0000')
            AutoSchedule.enable(context, plan.copy(frequency = Frequency.WEEKLY), sample)
            assertNull(AutoSchedule.unlock(context, first, LocalDate.now()))
            assertEquals(1, active().size)
        } finally {
            sample.fill('\u0000')
            AutoSchedule.disable(context)
        }
        assertTrue(active().isEmpty())
        assertFalse(file.exists())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("jota-auto"))
        assertEquals(Frequency.OFF, AutoSchedule.read(context).frequency)
    }
}
