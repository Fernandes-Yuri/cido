package br.com.cido.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import br.com.cido.CidoApplication
import br.com.cido.di.withDatabaseAccess
import br.com.cido.MainActivity
import br.com.cido.R
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.ui.state.CidoUiFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Privacy-first home screen widget displaying a maskable monthly balance and 1-tap shortcuts
 * to the OCR scanner and manual entry dialog (gated behind biometric lock when enabled).
 */
class CidoBalanceWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pendingResult = goAsync()
        scope.launch {
            try {
                updateAllWidgets(context, appWidgetManager, appWidgetIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_MASK) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val revealed = prefs.getBoolean(KEY_USER_REVEALED, false)
            prefs.edit().putBoolean(KEY_USER_REVEALED, !revealed).apply()
            val pendingResult = goAsync()
            scope.launch {
                try {
                    val manager = AppWidgetManager.getInstance(context)
                    val ids = manager.getAppWidgetIds(ComponentName(context, CidoBalanceWidgetProvider::class.java))
                    updateAllWidgets(context, manager, ids)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private suspend fun updateAllWidgets(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        if (ids.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val userRevealed = prefs.getBoolean(KEY_USER_REVEALED, false)

        val snapshot = runCatching {
            val container = (context.applicationContext as CidoApplication).container
            kotlinx.coroutines.withTimeout(5_000) {
            withDatabaseAccess(container) {
            val db = container.database
            val profile = db.localProfileDao().get()
            val ym = container.clockProvider.currentYearMonth()
            val (startMs, endMs) = CidoUiFormatters.monthBoundsUtc(ym, container.clockProvider)
            val income = db.transactionDao().sumByDirectionInPeriod(TransactionDirection.INCOME.name, startMs, endMs)
            val expense = db.transactionDao().sumByDirectionInPeriod(TransactionDirection.EXPENSE.name, startMs, endMs)
            val monthShort = PtBrNormalizer.formatYearMonthPtBr(ym.toString()).take(3) + " " + ym.year
            WidgetSnapshot(
                monthLabelPtBr = monthShort,
                netBalanceCents = income - expense,
                hideBalancesDefault = profile?.hideBalancesDefault ?: true,
                biometricLockEnabled = profile?.biometricLockEnabled ?: false,
                userRevealedOnWidget = userRevealed,
            )
            }
            }
        }.getOrElse {
            WidgetSnapshot(
                monthLabelPtBr = "Mês atual",
                netBalanceCents = 0L,
                hideBalancesDefault = true,
                biometricLockEnabled = true,
                userRevealedOnWidget = false,
            )
        }

        val display = WidgetStateFormatter.format(snapshot)
        val views = RemoteViews(context.packageName, R.layout.widget_cido_balance).apply {
            setTextViewText(R.id.widget_title, display.titleText)
            setTextViewText(R.id.widget_balance, display.balanceText)
            setTextViewText(R.id.widget_btn_toggle, display.toggleLabel)

            setOnClickPendingIntent(R.id.widget_root, activityPendingIntent(context, null, 100))
            setOnClickPendingIntent(R.id.widget_btn_ocr, activityPendingIntent(context, ACTION_OPEN_OCR, 101))
            setOnClickPendingIntent(R.id.widget_btn_manual, activityPendingIntent(context, ACTION_OPEN_MANUAL, 102))

            val toggleIntent = if (display.toggleOpensAppForAuth) {
                activityPendingIntent(context, null, 103)
            } else {
                PendingIntent.getBroadcast(
                    context,
                    104,
                    Intent(context, CidoBalanceWidgetProvider::class.java).apply { action = ACTION_TOGGLE_MASK },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            setOnClickPendingIntent(R.id.widget_btn_toggle, toggleIntent)
        }

        ids.forEach { id -> manager.updateAppWidget(id, views) }
    }

    private fun activityPendingIntent(context: Context, action: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = action ?: Intent.ACTION_MAIN
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val ACTION_OPEN_OCR = "br.com.cido.OPEN_OCR"
        const val ACTION_OPEN_MANUAL = "br.com.cido.OPEN_MANUAL"
        const val ACTION_TOGGLE_MASK = "br.com.cido.widget.TOGGLE_MASK"
        private const val PREFS_NAME = "cido-widget-prefs"
        private const val KEY_USER_REVEALED = "user_revealed"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun requestUpdate(context: Context) {
            runCatching {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext)
                val ids = manager.getAppWidgetIds(ComponentName(appContext, CidoBalanceWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val intent = Intent(appContext, CidoBalanceWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                appContext.sendBroadcast(intent)
            }
        }
    }
}
