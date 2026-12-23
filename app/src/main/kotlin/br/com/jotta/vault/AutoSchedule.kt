package br.com.jotta.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Frequency(val label: String) {
    OFF("Desativado"), DAILY("Diário"), WEEKLY("Semanal"), MONTHLY("Mensal");

    fun due(last: LocalDate?, today: LocalDate): Boolean {
        if (this == OFF) return false
        if (last == null) return true
        return today >= when (this) {
            WEEKLY -> last.plusWeeks(1)
            MONTHLY -> last.plusMonths(1)
            else -> last.plusDays(1)
        }
    }
}

data class Schedule(
    val frequency: Frequency = Frequency.OFF,
    val drive: Boolean = false,
    val folder: String? = null,
    val wifi: Boolean = true,
    val charging: Boolean = false,
)

object AutoSchedule {
    private const val NAME = "jota-auto"
    private const val STORE = "AndroidKeyStore"
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, NAME))
    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private fun keys() = KeyStore.getInstance(STORE).apply { load(null) }

    fun read(context: Context): Schedule = with(prefs(context)) {
        Schedule(
            Frequency.valueOf(getString("frequency", null) ?: "OFF"),
            getBoolean("drive", false),
            getString("folder", null),
            getBoolean("wifi", true),
            getBoolean("charging", false),
        )
    }

    private const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private fun release(context: Context, folder: String?) {
        if (folder != null) runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(folder), GRANTS)
        }
    }

    @Synchronized
    fun disable(context: Context) {
        val folder = read(context).folder
        file(context).delete()
        prefs(context).edit().clear().commit()
        try {
            keys().deleteEntry(NAME)
        } finally {
            release(context, folder)
            WorkManager.getInstance(context).cancelUniqueWork(NAME).result.get()
        }
    }

    @Synchronized
    fun enable(context: Context, plan: Schedule, password: CharArray) {
        require(plan.frequency != Frequency.OFF && (plan.drive || plan.folder != null))
        br.com.jotta.core.vault.format.VaultPasswordPolicy.validateForExport(password)
        val generator = KeyGenerator.getInstance("AES", STORE)
        generator.init(
            KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
        )
        val key = keys().getKey(NAME, null) as? SecretKey ?: generator.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val bytes = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val encrypted = try {
            cipher.doFinal(bytes.array(), 0, bytes.limit())
        } finally {
            bytes.array().fill(0)
        }
        val previous = read(context).folder
        plan.folder?.let { context.contentResolver.takePersistableUriPermission(Uri.parse(it), GRANTS) }
        val blob = file(context)
        val output = blob.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
            blob.finishWrite(output)
        } catch (error: Exception) {
            blob.failWrite(output)
            throw error
        }
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(when {
                    plan.wifi -> NetworkType.CONNECTED
                    plan.drive && plan.folder == null -> NetworkType.CONNECTED
                    else -> NetworkType.NOT_REQUIRED
                })
                .setRequiresCharging(plan.charging)
                .build()
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(15, TimeUnit.MINUTES).setConstraints(constraints).build()
            check(prefs(context).edit().clear().putString("frequency", plan.frequency.name)
                .putBoolean("drive", plan.drive).putString("folder", plan.folder)
                .putBoolean("wifi", plan.wifi).putBoolean("charging", plan.charging)
                .putString("id", request.id.toString()).commit())
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request,
            ).result.get()
            if (previous != plan.folder) release(context, previous)
        } catch (error: Exception) {
            disable(context)
            throw error
        }
    }

    @Synchronized
    fun unlock(context: Context, id: String, today: LocalDate): Pair<Schedule, CharArray>? {
        val config = prefs(context)
        if (config.getString("id", null) != id) return null
        val plan = read(context)
        if (!plan.frequency.due(config.getString("last", null)?.let { LocalDate.parse(it) }, today)) return null
        val blob = file(context).readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keys().getKey(NAME, null), GCMParameterSpec(128, blob.copyOf(12)))
        val bytes = cipher.doFinal(blob, 12, blob.size - 12)
        return try {
            val chars = Charsets.UTF_8.decode(ByteBuffer.wrap(bytes))
            val password = CharArray(chars.remaining())
            chars.get(password)
            chars.array().fill('\u0000')
            plan to password
        } finally {
            bytes.fill(0)
        }
    }

    @Synchronized
    fun finish(context: Context, id: String, today: LocalDate, status: String): Boolean {
        val config = prefs(context)
        return config.getString("id", null) == id &&
            config.edit().putString("last", today.toString()).putString("status", status).commit()
    }

    fun status(context: Context): String? = prefs(context).getString("status", null)
}
