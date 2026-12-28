package br.com.cido.vault

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import br.com.cido.BuildConfig
import br.com.cido.CidoApplication
import br.com.cido.MainActivity
import br.com.cido.core.vault.provider.BackupProvider
import br.com.cido.core.vault.provider.BackupWriteResult
import br.com.cido.core.vault.provider.DriveProviderException
import br.com.cido.core.vault.provider.GoogleDriveAppDataProvider
import br.com.cido.core.vault.provider.LocalSafBackupProvider
import br.com.cido.core.vault.provider.expiredAutomatic
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = executionMutex.withLock {
        withContext(Dispatchers.IO) { runBackup() }
    }

    private suspend fun runBackup(): Result {
        val app = applicationContext as CidoApplication
        val scheduleId = inputData.getString(AutoSchedule.SCHEDULE_ID) ?: id.toString()
        if (!AutoSchedule.isCurrent(app, scheduleId)) return Result.success()
        val today = app.container.clockProvider.today()
        val plan = AutoSchedule.read(app)
        val targets = AutoSchedule.destinations(plan)
        val password = try {
            AutoSchedule.unlock(app, scheduleId, today)?.second ?: return Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            targets.forEach { target ->
                AutoSchedule.record(app, scheduleId, target, AutoSchedule.state(app, target).copy(
                    lastAttempt = today, problem = BackupProblem.CREDENTIAL,
                ))
            }
            notifyOnce(app, scheduleId, today)
            return Result.failure()
        }
        suspend fun ensureCurrent() {
            coroutineContext.ensureActive()
            if (isStopped || !AutoSchedule.isCurrent(app, scheduleId)) throw CancellationException("Agendamento substituído.")
        }
        var driveToken: String? = null
        val providers = mutableMapOf<AutomaticDestination, BackupProvider>()
        suspend fun provider(target: AutomaticDestination): BackupProvider {
            ensureCurrent()
            providers[target]?.let { return it }
            val result = when (target) {
                AutomaticDestination.LOCAL -> LocalSafBackupProvider(app, treeUri = Uri.parse(requireNotNull(plan.folder)))
                AutomaticDestination.DRIVE -> {
                    val network = app.getSystemService(ConnectivityManager::class.java)
                    val caps = network?.getNetworkCapabilities(network.activeNetwork)
                    if (caps == null || (plan.wifi && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))) {
                        throw IOException("Rede indisponível para o backup automático.")
                    }
                    val outcome = withTimeoutOrNull(60_000L) {
                        suspendCancellableCoroutine<DriveAuthOutcome> { continuation ->
                            GoogleDriveAuthHelper.requestAuthorization(app) { result ->
                                if (continuation.isActive) continuation.resume(result)
                            }
                        }
                    }
                    val token = when (outcome) {
                        is DriveAuthOutcome.Authorized -> outcome.accessToken
                        is DriveAuthOutcome.NeedsResolution -> throw DriveProviderException.AuthExpired()
                        is DriveAuthOutcome.Unavailable -> throw IOException("Autorização indisponível temporariamente.")
                        null -> throw IOException("Tempo de autorização excedido.")
                    }
                    driveToken = token
                    GoogleDriveAppDataProvider(tokenProvider = { token })
                }
            }
            providers[target] = result
            return result
        }
        val name = "cido-auto-${app.container.clockProvider.nowEpochMs()}.vault"
        val states = try {
            AutomaticBackupRunner().run(
                destinations = targets, frequency = plan.frequency, today = today,
                read = { AutoSchedule.state(app, it) },
                persist = { target, state -> AutoSchedule.record(app, scheduleId, target, state) },
                export = { target ->
                    val destination = provider(target)
                    val guarded = object : BackupProvider by destination {
                        override suspend fun write(suggestedName: String, sourceStream: InputStream): BackupWriteResult {
                            ensureCurrent()
                            return destination.write(name, sourceStream)
                        }
                    }
                    val copy = password.copyOf()
                    try {
                        app.container.maintenanceLock.withSharedAccess {
                            app.container.vaultBackupManager.export(
                                app.container.database, copy, guarded, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                            )
                        }
                    } finally {
                        copy.fill('\u0000')
                    }
                },
                onFailure = { target, error ->
                    if (target == AutomaticDestination.DRIVE && error is DriveProviderException.AuthExpired) {
                        driveToken?.let { GoogleDriveAuthHelper.clearCachedToken(app, it) }
                    }
                },
                cleanup = { target ->
                    val destination = provider(target)
                    ensureCurrent()
                    if (destination is GoogleDriveAppDataProvider) {
                        destination.rotateAutomatic()
                    } else {
                        expiredAutomatic(destination.listAvailable()).forEach {
                            ensureCurrent()
                            check(DocumentsContract.deleteDocument(app.contentResolver, Uri.parse(it.id)))
                        }
                    }
                },
            )
        } finally {
            password.fill('\u0000')
        }
        if (states.any { it.problem != null }) notifyOnce(app, scheduleId, today)
        return when (automaticBackupDecision(states, runAttemptCount)) {
            BackupCycleDecision.SUCCESS -> Result.success()
            BackupCycleDecision.RETRY -> Result.retry()
            BackupCycleDecision.INTERVENTION -> Result.failure()
        }
    }

    private fun notifyOnce(app: Context, scheduleId: String, today: LocalDate) {
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!AutoSchedule.claimNotice(app, scheduleId, today)) return
        runCatching {
            val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
            val channel = "backup"
            manager.createNotificationChannel(NotificationChannel(channel, "Backup", NotificationManager.IMPORTANCE_LOW))
            val intent = Intent(app, MainActivity::class.java).setAction("br.com.cido.BACKUP")
            val open = PendingIntent.getActivity(app, 80, intent, PendingIntent.FLAG_IMMUTABLE)
            manager.notify(80, Notification.Builder(app, channel)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Backup automático pendente")
                .setContentText("Confira o destino e a última cópia concluída no Cofre.")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
        }
    }

    companion object {
        // Periodic and manual retry workers share this process and cannot export concurrently.
        private val executionMutex = Mutex()
    }
}
