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
                            onResult(DriveAuthOutcome.Unavailable("Google Drive não retornou um token de acesso."))
                        }
                    }
                }
                .addOnFailureListener { error ->
                    val message = when {
                        error is ApiException && error.statusCode == 10 ->
                            "Configuração OAuth pendente para br.com.jotta (código 10). Cadastre o Client ID Android com o SHA-1 do Google Play App Signing no GCP."
                        error is ApiException && error.statusCode == 12501 ->
                            "Autorização do Google Drive cancelada pelo usuário."
                        error is ApiException && error.statusCode == 7 ->
                            "Sem conexão de rede para autorizar o Google Drive (código 7)."
                        error is ApiException ->
                            "Google Drive indisponível (código ${error.statusCode}). Verifique se o OAuth Android está configurado para br.com.jotta."
                        else -> "Não foi possível autorizar o Google Drive neste aparelho."
                    }
                    onResult(DriveAuthOutcome.Unavailable(message))
                }
        } catch (_: Throwable) {
            onResult(
                DriveAuthOutcome.Unavailable(
                    "Google Play Services indisponível neste aparelho. Use backup local .vault via SAF.",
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
                DriveAuthOutcome.Unavailable("Nenhum token retornado após a autorização.")
            }
        } catch (e: ApiException) {
            val msg = when (e.statusCode) {
                10 -> "Configuração OAuth pendente para br.com.jotta (código 10). Verifique o SHA-1 do Play App Signing no GCP."
                12501 -> "Autorização do Google Drive cancelada pelo usuário."
                else -> "Falha na autorização do Google Drive (código ${e.statusCode})."
            }
            DriveAuthOutcome.Unavailable(msg)
        } catch (_: Throwable) {
            DriveAuthOutcome.Unavailable("Não foi possível concluir a autorização do Google Drive.")
        }
    }
}
