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
import br.com.cido.core.vault.provider.GoogleDriveAppDataProvider
import br.com.cido.core.vault.provider.LocalSafBackupProvider
import br.com.cido.core.vault.provider.expiredAutomatic
import java.io.InputStream
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as CidoApplication
        if (AutoSchedule.read(app).wifi) {
            val network = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
            val caps = network.getNetworkCapabilities(network.activeNetwork)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return@withContext Result.retry()
        }
        val today = LocalDate.now()
        val (plan, password) = try {
            AutoSchedule.unlock(app, id.toString(), today) ?: return@withContext Result.success()
        } catch (_: Exception) {
            AutoSchedule.finish(app, id.toString(), today, "Configure a senha novamente.")
            return@withContext Result.failure()
        }
        val name = "cido-auto-${System.currentTimeMillis()}.vault"
        suspend fun export(target: BackupProvider) {
            check(!isStopped && AutoSchedule.read(app) == plan)
            val provider = object : BackupProvider by target {
                override suspend fun write(suggestedName: String, sourceStream: InputStream): BackupWriteResult {
                    check(!isStopped && AutoSchedule.read(app) == plan)
                    return target.write(name, sourceStream)
                }
            }
            val copy = password.copyOf()
            try {
                app.container.maintenanceLock.withSharedAccess {
                    app.container.vaultBackupManager.export(
                        app.container.database, copy, provider, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                    )
                }
            } finally {
                copy.fill('\u0000')
            }
        }

        val results = mutableListOf<String>()
        var alert = false
        try {
            plan.folder?.let { folder ->
                try {
                    val local = LocalSafBackupProvider(app, treeUri = Uri.parse(folder))
                    export(local)
                    expiredAutomatic(local.listAvailable()).forEach {
                        check(DocumentsContract.deleteDocument(app.contentResolver, Uri.parse(it.id)))
                    }
                    results += "Pasta atualizada"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    results += "Verifique a pasta e o espaço livre"
                }
            }
            if (plan.drive) {
                try {
                    val auth = withTimeoutOrNull(60_000L) {
                        suspendCancellableCoroutine<DriveAuthOutcome> { continuation ->
                            GoogleDriveAuthHelper.requestAuthorization(app) { continuation.resume(it) }
                        }
                    }
                    val token = (auth as? DriveAuthOutcome.Authorized)?.accessToken ?: error("Drive")
                    val drive = GoogleDriveAppDataProvider(tokenProvider = { token })
                    try {
                        export(drive)
                        drive.rotateAutomatic()
                    } catch (expired: br.com.cido.core.vault.provider.DriveProviderException.AuthExpired) {
                        GoogleDriveAuthHelper.clearCachedToken(app, token)
                        throw expired
                    }
                    results += "Drive atualizado"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    results += "Verifique a rede e reconecte o Drive"
                    alert = true
                }
            }
        } finally {
            password.fill('\u0000')
        }
        if (AutoSchedule.finish(app, id.toString(), today, "$today · ${results.joinToString(" · ")}") && alert) {
            notifyOnce(app)
        }
        Result.success()
    }

    private fun notifyOnce(app: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        val channel = "backup"
        manager.createNotificationChannel(NotificationChannel(channel, "Backup", NotificationManager.IMPORTANCE_LOW))
        val intent = Intent(app, MainActivity::class.java).setAction("br.com.cido.BACKUP")
        val open = PendingIntent.getActivity(app, 80, intent, PendingIntent.FLAG_IMMUTABLE)
        manager.notify(80, Notification.Builder(app, channel)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Backup no Drive pendente")
            .setContentText("Confira a conexão e toque para abrir o Cofre.")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
    }
}
