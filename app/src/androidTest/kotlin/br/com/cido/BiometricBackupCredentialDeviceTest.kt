package br.com.cido

import android.app.KeyguardManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.vault.manager.VaultBackupManager
import br.com.cido.core.vault.provider.DirectoryBackupProvider
import br.com.cido.vault.BiometricBackupCredentialStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Only opted-in disposable CI emulators may enroll this explicitly synthetic PIN. Never FTL. */
@RunWith(AndroidJUnit4::class)
class BiometricBackupCredentialDeviceTest {
    @Test
    fun timedKeystoreGrantExpiresAndPortableVaultSurvivesGrantRevocation() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(InstrumentationRegistry.getArguments().getString("cidoAuthEnrollmentTest") == "true")
        assumeTrue(Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("emulator"))
        assumeFalse(context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        val credentials = BiometricBackupCredentialStore(context)
        val password = "SyntheticCidoBackup#2026".toCharArray()
        val root = File(context.noBackupFilesDir, "credential-test-${UUID.randomUUID()}").apply { mkdirs() }
        val sourceName = "credential-source-${UUID.randomUUID()}.db"
        val targetName = "credential-target-${UUID.randomUUID()}.db"
        val sourceKey = UUID.randomUUID().toString().toByteArray()
        val targetKey = UUID.randomUUID().toString().toByteArray()
        var enrolled = false
        fun shell(command: String): String = instrumentation.uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
        }
        fun verify() {
            // Android 8 has no `verify` command; set-disabled still checks the old credential
            // through GateKeeper before updating this already-false flag. No production bypass.
            val output = if (Build.VERSION.SDK_INT <= 26) shell("locksettings set-disabled --old 2468 false")
                else shell("locksettings verify --old 2468")
            val expected = if (Build.VERSION.SDK_INT <= 26) "disabled set to false" else "verified"
            assertTrue("Synthetic credential verification: $output", output.contains(expected, ignoreCase = true))
        }
        try {
            credentials.clear()
            val setResult = shell("locksettings set-pin 2468") // Disposable test PIN, never a user secret.
            enrolled = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
            assertTrue("Disposable emulator must accept a synthetic PIN: $setResult", enrolled)
            verify()
            credentials.save(password)
            assertTrue(credentials.isEnabled())
            var observed: CharArray? = null
            try {
                credentials.usePassword { chars ->
                    observed = chars
                    assertArrayEquals(password, chars)
                    throw CancellationException("Synthetic cancellation")
                }
                fail("Expected cancellation")
            } catch (_: CancellationException) { }
            assertTrue(requireNotNull(observed).all { it == '\u0000' })

            val manager = VaultBackupManager(context, stagingRootDir = File(root, "staging"))
            val source = CidoDatabaseFactory.open(context, sourceKey.copyOf(), sourceName)
            val exported = try {
                CidoInitialSeeder.seedIfNeeded(source)
                val profile = requireNotNull(source.localProfileDao().get())
                source.localProfileDao().upsert(profile.copy(displayName = "Portable synthetic profile"))
                verify()
                credentials.usePassword { chars ->
                    manager.export(source, chars, DirectoryBackupProvider(File(root, "exports")), "1.8", 10800)
                }
            } finally { source.close() }

            SystemClock.sleep(31_000L)
            var denied = false
            try { credentials.usePassword { fail("Expired OS grant must not decrypt") } }
            catch (_: java.security.GeneralSecurityException) { denied = true }
            assertTrue("Keystore must enforce its authentication timeout", denied)
            verify()
            credentials.usePassword { assertArrayEquals(password, it) }
            credentials.clear()
            assertFalse(credentials.isEnabled())
            assertFalse(File(context.noBackupFilesDir, "cido-manual-backup-auth").exists())

            // A separately keyed database restores using only the master password after local revocation.
            val target = CidoDatabaseFactory.open(context, targetKey.copyOf(), targetName)
            CidoInitialSeeder.seedIfNeeded(target)
            val candidate = File(android.net.Uri.parse(exported.writeResult.uriString).path!!).inputStream().use {
                manager.prepareRestore(it, password)
            }
            try {
                manager.commitRestore(prepared = candidate, localDek = targetKey.copyOf(),
                    targetDatabaseName = targetName, activeDatabase = target,
                    closeActiveDatabase = { target.close() }, appVersion = "1.8", fileName = "synthetic.vault")
                val restored = CidoDatabaseFactory.open(context, targetKey.copyOf(), targetName)
                try { assertEquals("Portable synthetic profile", restored.localProfileDao().get()?.displayName) }
                finally { restored.close() }
            } finally { candidate.close(); target.close() }
        } finally {
            credentials.clear()
            if (enrolled) shell("locksettings clear --old 2468")
            password.fill('\u0000')
            sourceKey.fill(0); targetKey.fill(0)
            context.deleteDatabase(sourceName); context.deleteDatabase(targetName)
            root.deleteRecursively()
        }
    }
}
