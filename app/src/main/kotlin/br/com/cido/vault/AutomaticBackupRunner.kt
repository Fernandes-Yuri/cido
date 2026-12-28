package br.com.cido.vault

import br.com.cido.core.vault.provider.DriveProviderException
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.FileSystemException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException

enum class AutomaticDestination(val label: String) { LOCAL("Pasta"), DRIVE("Drive") }

enum class BackupProblem(val message: String, val retryable: Boolean = false) {
    TEMPORARY("Falha temporária. Vamos tentar novamente.", true),
    AUTHORIZATION("Reconecte o Google Drive."),
    PERMISSION("Escolha novamente a pasta e autorize o acesso."),
    STORAGE("Verifique a pasta e o espaço disponível."),
    CREDENTIAL("Autorize o agendamento com sua senha novamente."),
    UNKNOWN("Não foi possível concluir. Confira o destino e tente novamente."),
}

data class AutomaticBackupState(
    val lastAttempt: LocalDate? = null,
    val lastSuccess: LocalDate? = null,
    val problem: BackupProblem? = null,
    val cleanupPending: Boolean = false,
) {
    fun due(frequency: Frequency, today: LocalDate) = frequency.due(lastSuccess, today)
}

fun classifyBackupProblem(error: Exception): BackupProblem {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(12).toList()
    return when {
        causes.any { it is DriveProviderException.AuthExpired } -> BackupProblem.AUTHORIZATION
        causes.any { it is SecurityException } -> BackupProblem.PERMISSION
        causes.any { it is android.system.ErrnoException && it.errno == android.system.OsConstants.ENOSPC } -> BackupProblem.STORAGE
        causes.any { it is FileNotFoundException || it is FileSystemException } -> BackupProblem.STORAGE
        causes.any { it is DriveProviderException.HttpFailure && it.statusCode == 429 } -> BackupProblem.TEMPORARY
        causes.any { it is DriveProviderException.HttpFailure && it.statusCode >= 500 } -> BackupProblem.TEMPORARY
        causes.any { it is DriveProviderException.HttpFailure } -> BackupProblem.UNKNOWN
        causes.any { it is IOException } -> BackupProblem.TEMPORARY
        else -> BackupProblem.UNKNOWN
    }
}

/** Persists each completed write before cleanup or the next destination. Cancellation propagates. */
class AutomaticBackupRunner {
    suspend fun run(
        destinations: List<AutomaticDestination>,
        frequency: Frequency,
        today: LocalDate,
        read: (AutomaticDestination) -> AutomaticBackupState,
        persist: (AutomaticDestination, AutomaticBackupState) -> Unit,
        export: suspend (AutomaticDestination) -> Unit,
        cleanup: suspend (AutomaticDestination) -> Unit,
        onFailure: (AutomaticDestination, Exception) -> Unit = { _, _ -> },
    ): List<AutomaticBackupState> = destinations.map { target ->
        var state = read(target)
        if (state.due(frequency, today)) {
            state = state.copy(lastAttempt = today)
            persist(target, state)
            try {
                export(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onFailure(target, error)
                state = state.copy(problem = classifyBackupProblem(error))
                persist(target, state)
                return@map state
            }
            state = state.copy(lastSuccess = today, problem = null, cleanupPending = true)
            persist(target, state)
        }
        if (state.cleanupPending) {
            state = try {
                cleanup(target)
                state.copy(problem = null, cleanupPending = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onFailure(target, error)
                state.copy(problem = classifyBackupProblem(error))
            }
            persist(target, state)
        }
        state
    }
}

enum class BackupCycleDecision { SUCCESS, RETRY, INTERVENTION }

fun automaticBackupDecision(states: List<AutomaticBackupState>, attempt: Int) = when {
    states.all { it.problem == null } -> BackupCycleDecision.SUCCESS
    states.any { it.problem?.retryable == true } && attempt < 5 -> BackupCycleDecision.RETRY
    else -> BackupCycleDecision.INTERVENTION
}
