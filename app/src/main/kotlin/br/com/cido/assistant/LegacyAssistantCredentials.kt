package br.com.cido.assistant

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore

/** Cleanup only: the retired integration cannot read, save or use an API key. Call on IO. */
object LegacyAssistantCredentials {
    private const val ALIAS = "cido-byok-gemini"
    private const val PREFS = "cido-byok-prefs"
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun hasStoredMaterial(context: Context): Boolean =
        File(context.noBackupFilesDir, ALIAS).exists() ||
            File(context.noBackupFilesDir, "$ALIAS.bak").exists() ||
            File(context.noBackupFilesDir, "$ALIAS.new").exists() ||
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("byok_enabled") ||
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("byok_consented") ||
            keyStore().containsAlias(ALIAS)

    @Synchronized
    fun remove(context: Context) {
        keyStore().deleteEntry(ALIAS)
        AtomicFile(File(context.noBackupFilesDir, ALIAS)).delete()
        File(context.noBackupFilesDir, "$ALIAS.new").delete()
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()) {
            "Não foi possível limpar a configuração antiga. Tente novamente."
        }
        check(!hasStoredMaterial(context)) { "A remoção não foi concluída. Tente novamente." }
    }
}
