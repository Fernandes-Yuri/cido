package br.com.cido.nls

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NlsDiagnosticPrivacyDeviceTest {
    @Test
    fun consentExpiresAndStoredDetailsArePurgedAcrossStoreInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clock = AtomicLong(System.currentTimeMillis())
        val store = NlsDiagnosticLogStore(context) { clock.get() }
        val event = NlsDiagnosticEvent(clock.get(), "synthetic.bank", "Banco sintético",
            NlsEventOutcome.CONFIRMED, "Aceito", 123L, "Compra CPF 000.000.000-00")
        store.clear()
        try {
            store.append(event)
            assertEquals("", store.listRecent().single().previewText)
            assertTrue(store.setDetailedLogging(true))
            store.append(event)
            assertTrue(store.listRecent().single().previewText.contains("[identificador]"))
            val secondInstance = NlsDiagnosticLogStore(context) { clock.get() }
            assertTrue(secondInstance.detailedLoggingEnabled())
            clock.addAndGet(NlsDiagnosticPrivacy.DETAIL_DURATION_MS + 1)
            assertFalse(secondInstance.detailedLoggingEnabled())
            assertEquals("", secondInstance.listRecent().single().previewText)
            assertNull(store.listRecent().single().amountCents)
            assertTrue(store.clear())
            assertTrue(store.listRecent().isEmpty())
        } finally {
            store.clear()
        }
    }
}
