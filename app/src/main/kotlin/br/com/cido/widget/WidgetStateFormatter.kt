package br.com.cido.widget

import br.com.cido.core.domain.normalize.PtBrNormalizer

data class WidgetSnapshot(
    val monthLabelPtBr: String,
    val netBalanceCents: Long,
    val hideBalancesDefault: Boolean,
    val biometricLockEnabled: Boolean,
    val userRevealedOnWidget: Boolean,
)

data class WidgetDisplayState(
    val titleText: String,
    val balanceText: String,
    val toggleLabel: String,
    val isMasked: Boolean,
    val toggleOpensAppForAuth: Boolean,
)

/**
 * Pure formatting and privacy-gate rules for the Android home screen balance widget.
 */
object WidgetStateFormatter {
    fun format(snapshot: WidgetSnapshot): WidgetDisplayState {
        val forcedMasked = snapshot.biometricLockEnabled || snapshot.hideBalancesDefault || !snapshot.userRevealedOnWidget
        val balanceText = if (forcedMasked) {
            "R$ •••,••"
        } else {
            PtBrNormalizer.formatMoneyCents(snapshot.netBalanceCents)
        }
        val toggleLabel = when {
            snapshot.biometricLockEnabled -> "Abrir app"
            forcedMasked -> "Mostrar"
            else -> "Ocultar"
        }
        return WidgetDisplayState(
            titleText = "Cido · ${snapshot.monthLabelPtBr}",
            balanceText = balanceText,
            toggleLabel = toggleLabel,
            isMasked = forcedMasked,
            toggleOpensAppForAuth = snapshot.biometricLockEnabled,
        )
    }
}
