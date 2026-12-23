package br.com.jotta.vault

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import br.com.jotta.core.vault.provider.GoogleDriveAppDataProvider
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope

enum class DriveAuthStage(val label: String) {
    REQUEST("solicitação"),
    RESULT("retorno"),
}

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
    const val CANCELLED_MESSAGE = "Conexão com Google Drive cancelada."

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
                            onResult(
                                DriveAuthOutcome.Unavailable(
                                    authorizationMessage(DriveAuthStage.REQUEST, null),
                                ),
                            )
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            onResult(DriveAuthOutcome.Authorized(token))
                        } else {
                            onResult(
                                DriveAuthOutcome.Unavailable(
                                    "Google Drive (${DriveAuthStage.REQUEST.label}). Conecte o Drive novamente.",
                                ),
                            )
                        }
                    }
                }
                .addOnFailureListener { error ->
                    onResult(
                        DriveAuthOutcome.Unavailable(
                            authorizationMessage(
                                stage = DriveAuthStage.REQUEST,
                                code = (error as? ApiException)?.statusCode,
                            ),
                        ),
                    )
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
            return DriveAuthOutcome.Unavailable(CANCELLED_MESSAGE)
        }
        return try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                DriveAuthOutcome.Authorized(token)
            } else {
                DriveAuthOutcome.Unavailable(
                    "Google Drive (${DriveAuthStage.RESULT.label}). Conecte o Drive novamente.",
                )
            }
        } catch (e: ApiException) {
            DriveAuthOutcome.Unavailable(authorizationMessage(DriveAuthStage.RESULT, e.statusCode))
        } catch (_: Throwable) {
            DriveAuthOutcome.Unavailable(authorizationMessage(DriveAuthStage.RESULT, null))
        }
    }

    internal fun resolveActivityResult(
        resultCode: Int,
        hasData: Boolean,
        parse: () -> DriveAuthOutcome,
    ): DriveAuthOutcome = when {
        resultCode == Activity.RESULT_CANCELED && !hasData ->
            DriveAuthOutcome.Unavailable(CANCELLED_MESSAGE)
        resultCode == Activity.RESULT_OK && !hasData ->
            DriveAuthOutcome.Unavailable(authorizationMessage(DriveAuthStage.RESULT, null))
        resultCode == Activity.RESULT_OK || (resultCode == Activity.RESULT_CANCELED && hasData) ->
            parse()
        hasData -> parse()
        else -> DriveAuthOutcome.Unavailable(authorizationMessage(DriveAuthStage.RESULT, null))
    }
}

internal fun authorizationMessage(
    stage: DriveAuthStage,
    code: Int?,
): String {
    val reason = when (code) {
        8 -> "Erro interno do Google Play Services. Tente novamente em instantes ou use o backup manual."
        10 -> "Confira se instalou o Jota pela Play Store. Se persistir, revise o cadastro de assinatura do app."
        16, 12501 -> "Autorização interrompida. Tente conectar novamente com uma conta de teste autorizada."
        12500 -> "Falha ao entrar. Confira a conta escolhida e atualize o Google Play Services."
        7 -> "Confira a conexão com a internet e tente novamente."
        else -> "Não foi possível conectar. Tente novamente ou use o backup manual."
    }
    return if (code == null) {
        "Google Drive (${stage.label}). $reason"
    } else {
        "Google Drive (${stage.label}, código $code). $reason"
    }
}
