package br.com.cido.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.work.Constraints
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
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
    private const val NAME = "cido-auto"
    private const val STORE = "AndroidKeyStore"
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, NAME))
    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private fun keys() = KeyStore.getInstance(STORE).apply { load(null) }

    fun read(context: Context): Schedule = with(prefs(context)) {
        Schedule(
            runCatching { Frequency.valueOf(getString("frequency", null) ?: "OFF") }.getOrDefault(Frequency.OFF),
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
            WorkManager.getInstance(context).cancelUniqueWork("$NAME-retry").result.get()
        }
    }

    @Synchronized
    fun enable(context: Context, plan: Schedule, password: CharArray) {
        require(plan.frequency != Frequency.OFF && (plan.drive || plan.folder != null))
        br.com.cido.core.vault.format.VaultPasswordPolicy.validateForExport(password)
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
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setConstraints(constraints(plan))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
            check(prefs(context).edit().clear().putString("frequency", plan.frequency.name)
                .putBoolean("drive", plan.drive).putString("folder", plan.folder)
                .putBoolean("wifi", plan.wifi).putBoolean("charging", plan.charging)
                .putString("id", request.id.toString()).commit())
            WorkManager.getInstance(context).cancelUniqueWork("$NAME-retry").result.get()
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
        if (destinations(plan).none { state(context, it).let { s -> s.due(plan.frequency, today) || s.cleanupPending } }) return null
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

    const val SCHEDULE_ID = "schedule_id"

    fun destinations(plan: Schedule) = buildList {
        if (plan.folder != null) add(AutomaticDestination.LOCAL)
        if (plan.drive) add(AutomaticDestination.DRIVE)
    }

    private fun constraints(plan: Schedule) = Constraints.Builder()
        .setRequiredNetworkType(when {
            plan.folder != null || !plan.drive -> NetworkType.NOT_REQUIRED
            plan.wifi -> NetworkType.UNMETERED
            else -> NetworkType.CONNECTED
        }).setRequiresCharging(plan.charging).build()

    fun isCurrent(context: Context, id: String) = prefs(context).getString("id", null) == id

    fun state(context: Context, target: AutomaticDestination): AutomaticBackupState = with(prefs(context)) {
        fun date(key: String) = getString("${target.name}_$key", null)?.let {
            runCatching { LocalDate.parse(it) }.getOrNull()
        }
        AutomaticBackupState(
            lastAttempt = date("attempt"), lastSuccess = date("success"),
            problem = getString("${target.name}_problem", null)?.let { raw ->
                runCatching { BackupProblem.valueOf(raw) }.getOrNull()
            },
            cleanupPending = getBoolean("${target.name}_cleanup", false),
        )
    }

    @Synchronized
    fun record(context: Context, id: String, target: AutomaticDestination, state: AutomaticBackupState) {
        if (!isCurrent(context, id)) throw kotlinx.coroutines.CancellationException("Agendamento substituído.")
        check(prefs(context).edit()
            .putString("${target.name}_attempt", state.lastAttempt?.toString())
            .putString("${target.name}_success", state.lastSuccess?.toString())
            .putString("${target.name}_problem", state.problem?.name)
            .putBoolean("${target.name}_cleanup", state.cleanupPending).commit())
    }

    @Synchronized
    fun claimNotice(context: Context, id: String, today: LocalDate): Boolean {
        val config = prefs(context)
        if (!isCurrent(context, id) || config.getString("notice", null) == today.toString()) return false
        return config.edit().putString("notice", today.toString()).commit()
    }

    @Synchronized
    fun retryNow(context: Context) {
        val plan = read(context)
        val id = prefs(context).getString("id", null) ?: return
        if (plan.frequency == Frequency.OFF) return
        val request = OneTimeWorkRequestBuilder<AutoBackupWorker>()
            .setInputData(workDataOf(SCHEDULE_ID to id))
            .setConstraints(constraints(plan))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniqueWork("$NAME-retry", ExistingWorkPolicy.KEEP, request)
    }

    fun status(context: Context): String? {
        val targets = destinations(read(context))
        if (targets.isEmpty()) return null
        return targets.joinToString("\n") { target ->
            val s = state(context, target)
            buildString {
                append("${target.label} · Última cópia concluída: ${s.lastSuccess ?: "nenhuma"}")
                s.lastAttempt?.let { append(" · Última tentativa: $it") }
                if (s.cleanupPending) append(" · Limpeza de cópias antigas pendente")
                s.problem?.let { append(" · ${it.message}") }
            }
        }
    }

    fun observeStatus(context: Context) = callbackFlow {
        val config = prefs(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            trySend(status(context))
        }
        config.registerOnSharedPreferenceChangeListener(listener)
        trySend(status(context))
        awaitClose { config.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}
