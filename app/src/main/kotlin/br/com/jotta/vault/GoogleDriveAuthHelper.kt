package br.com.jotta.vault

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import br.com.jotta.core.vault.provider.GoogleDriveAppDataProvider
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope

/**
 * Outcome of requesting an OAuth 2.0 access token strictly scoped to `drive.appdata`.
 *
 * Play Services auth stays isolated in `:app` so `:core:vault` and [LocalSafBackupProvider]
 * continue working independently on de-Googled / offline devices.
 */
sealed interface DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome
    data class NeedsResolution(val intentSender: IntentSender) : DriveAuthOutcome
    data class Unavailable(val message: String) : DriveAuthOutcome
}

object GoogleDriveAuthHelper {
    private fun buildRequest(): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(GoogleDriveAppDataProvider.DRIVE_APPDATA_SCOPE)))
        .build()

    fun clearCachedToken(context: Context, token: String) {
        runCatching {
            val request = com.google.android.gms.auth.api.identity.ClearTokenRequest.builder()
                .setToken(token).build()
            Identity.getAuthorizationClient(context).clearToken(request)
        }
    }

    fun requestAuthorization(
        context: Context,
        onResult: (DriveAuthOutcome) -> Unit,
    ) {
        try {
            val client = Identity.getAuthorizationClient(context)
            client.authorize(buildRequest())
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pendingIntent = result.pendingIntent
                        if (pendingIntent != null) {
                            onResult(DriveAuthOutcome.NeedsResolution(pendingIntent.intentSender))
                        } else {
                            onResult(DriveAuthOutcome.Unavailable("Autorização do Google Drive indisponível no momento."))
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            onResult(DriveAuthOutcome.Authorized(token))
                        } else {
                            onResult(DriveAuthOutcome.Unavailable("Conecte o Drive novamente."))
                        }
                    }
                }
                .addOnFailureListener { error ->
                    onResult(DriveAuthOutcome.Unavailable(authorizationMessage((error as? ApiException)?.statusCode)))
                }
        } catch (_: Throwable) {
            onResult(
                DriveAuthOutcome.Unavailable(
                    "Google Play Services indisponível neste aparelho. Use backup local .vault.",
                ),
            )
        }
    }

    fun parseAuthorizationIntent(
        context: Context,
        data: Intent?,
    ): DriveAuthOutcome {
        if (data == null) {
            return DriveAuthOutcome.Unavailable("Autorização cancelada.")
        }
        return try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                DriveAuthOutcome.Authorized(token)
            } else {
                DriveAuthOutcome.Unavailable("Conecte o Drive novamente.")
            }
        } catch (e: ApiException) {
            DriveAuthOutcome.Unavailable(authorizationMessage(e.statusCode))
        } catch (_: Throwable) {
            DriveAuthOutcome.Unavailable("Não foi possível concluir a autorização do Google Drive.")
        }
    }
}

internal fun authorizationMessage(code: Int?): String {
    val reason = when (code) {
        10 -> "Confira se instalou o Jota pela Play Store. Se persistir, peça a revisão da assinatura do app."
        16, 12501 -> "Autorização interrompida. Tente conectar novamente com uma conta de teste autorizada."
        12500 -> "Falha ao entrar. Confira a conta escolhida e atualize o Google Play Services."
        7 -> "Confira a conexão com a internet e tente novamente."
        else -> "Não foi possível conectar. Tente novamente ou use o backup manual."
    }
    return if (code == null) reason else "Google Drive (código $code). $reason"
}
