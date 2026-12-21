package br.com.jotta.core.vault.format

/**
 * Typed failures for `.vault` encoding, inspection, export and 7-step restore flows.
 */
sealed class VaultException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class InvalidFormat(
        message: String,
        cause: Throwable? = null,
    ) : VaultException(message, cause)

    class UnsupportedFutureSchema(
        val vaultSchemaVersion: Int,
        val appSchemaVersion: Int,
    ) : VaultException(
        "Atualize o app para restaurar este backup (schema v$vaultSchemaVersion > v$appSchemaVersion).",
    )

    class InvalidPasswordOrTampered(
        cause: Throwable? = null,
    ) : VaultException(
        "Senha incorreta ou arquivo .vault adulterado.",
        cause,
    )

    class IntegrityCheckFailed(
        message: String,
        cause: Throwable? = null,
    ) : VaultException(message, cause)

    class RestoreRollbackApplied(
        message: String,
        cause: Throwable? = null,
    ) : VaultException(message, cause)
}
