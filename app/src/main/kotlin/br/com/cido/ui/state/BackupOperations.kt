package br.com.cido.ui.state

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.SavedStateHandle
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.vault.manager.PreparedVaultRestore
import br.com.cido.core.vault.manager.VaultRestorePreview
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.vault.BiometricBackupCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owned by CofreViewModel: configuration changes/navigation never abandon an in-flight write. */
class BackupOperations(
    private val viewModel: CofreViewModel,
    private val context: Context,
    private val scope: CoroutineScope,
    private val savedState: SavedStateHandle,
) {
    private val credentials = BiometricBackupCredentialStore(context)
    private val _state = MutableStateFlow(BackupOperationState(biometricEnabled = credentials.isEnabled()))
    val state = _state.asStateFlow()
    private var prepared: PreparedVaultRestore? = null
    private var restoreFileName = "backup-local.vault"
    private var restoreDestination = BackupDestination.LOCAL_SAF

    init {
        // A provider write and our saved state cannot commit atomically. Never delete a potentially
        // complete backup after process death; the user can inspect it or export a fresh copy.
        savedState.get<String>(KEY_INCOMPLETE_EXPORT)?.let {
            viewModel.showMessage("O processo anterior foi encerrado durante um backup. Confira o arquivo e, se necessário, exporte novamente.")
            savedState.remove<String>(KEY_INCOMPLETE_EXPORT)
        }
    }

    fun configureBiometric(password: CharArray) = operation("Protegendo autorização neste aparelho...", password) {
        try { withContext(Dispatchers.IO) { credentials.save(password) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            _state.value = _state.value.copy(biometricEnabled = credentials.isEnabled())
            throw IllegalStateException("Não foi possível autorizar. Use a senha-mestre e configure novamente a biometria/PIN do celular.", error)
        }
        _state.value = _state.value.copy(biometricEnabled = true)
        viewModel.showMessage("Backup manual autorizado neste aparelho. Guarde a senha para recuperar em outro celular.")
    }

    fun disableBiometric() = operation("Removendo autorização local...") {
        withContext(Dispatchers.IO) { credentials.clear() }
        _state.value = _state.value.copy(biometricEnabled = false)
        viewModel.showMessage("Autorização manual removida. Seus backups e o agendamento continuam válidos.")
    }

    /** Null password means the caller has just completed a fresh native authentication. */
    fun export(uri: Uri?, password: CharArray? = null) {
        if (_state.value.busyMessage != null) {
            password?.fill('\u0000')
            uri?.let(::discardNewDocument)
            return
        }
        if (uri != null) savedState[KEY_INCOMPLETE_EXPORT] = uri.toString()
        operation(if (uri == null) "Protegendo e enviando backup ao Drive..." else "Protegendo e salvando backup...", password) {
            var success = false
            try {
                suspend fun save(chars: CharArray) {
                    if (uri == null) viewModel.exportVaultToGoogleDrive(chars) else viewModel.exportVaultToUri(uri, chars)
                }
                if (password != null) save(password) else {
                    try { credentials.usePassword { save(it) } } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: java.security.GeneralSecurityException) {
                        throw IllegalStateException("Autorização expirada ou alterada. Use a senha-mestre ou configure novamente a biometria.", error)
                    }
                }
                success = true
            } finally {
                if (uri != null) {
                    if (!success) withContext(NonCancellable + Dispatchers.IO) { deleteNewDocument(uri) }
                    savedState.remove<String>(KEY_INCOMPLETE_EXPORT)
                }
            }
        }
    }

    fun listDrive() = operation("Consultando backups no Google Drive...") {
        val refs = viewModel.listGoogleDriveBackups()
        if (refs.isEmpty()) viewModel.showMessage("Nenhum backup .vault encontrado no Google Drive.")
        _state.value = _state.value.copy(driveFiles = refs.takeIf { it.isNotEmpty() })
    }

    fun dismissDriveFiles() { _state.value = _state.value.copy(driveFiles = null) }

    fun prepare(uri: Uri?, remote: BackupRemoteRef?, password: CharArray) =
        operation("Verificando integridade e dados do backup...", password) {
            val candidate = if (remote != null) viewModel.prepareVaultRestoreFromGoogleDrive(remote, password)
                else viewModel.prepareVaultRestore(requireNotNull(uri), password)
            try {
                val counts = viewModel.currentRestoreCounts()
                prepared?.close()
                prepared = candidate
                restoreFileName = remote?.fileName ?: "backup-local.vault"
                restoreDestination = if (remote == null) BackupDestination.LOCAL_SAF else BackupDestination.GDRIVE_APPDATA
                _state.value = _state.value.copy(preview = candidate.preview, currentCounts = counts)
            } catch (error: Throwable) {
                candidate.close()
                throw error
            }
        }

    fun discardRestore() {
        if (_state.value.busyMessage != null) return
        prepared?.close()
        prepared = null
        _state.value = _state.value.copy(preview = null, currentCounts = null)
    }

    fun commitRestore() = operation("Finalizando restauração e reabrindo o cofre...") {
        val candidate = prepared ?: error("Selecione e verifique o backup novamente.")
        // commitVaultRestore owns staging from this point, including cancellation and rollback.
        prepared = null
        _state.value = _state.value.copy(preview = null, currentCounts = null)
        try { viewModel.commitVaultRestore(candidate, restoreFileName, restoreDestination) }
        finally { candidate.close() }
    }

    fun discardNewDocument(uri: Uri) { scope.launch(Dispatchers.IO) { deleteNewDocument(uri) } }
    private fun deleteNewDocument(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    private fun operation(message: String, password: CharArray? = null, block: suspend () -> Unit) {
        if (_state.value.busyMessage != null) { password?.fill('\u0000'); return }
        _state.value = _state.value.copy(busyMessage = message)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { viewModel.showMessage(error.message ?: "Não foi possível concluir. Tente novamente.") }
            finally {
                password?.fill('\u0000')
                _state.value = _state.value.copy(busyMessage = null)
            }
        }
    }

    fun close() { prepared?.close(); prepared = null }

    companion object { private const val KEY_INCOMPLETE_EXPORT = "cofre_incomplete_new_export_uri" }
}

data class RestoreDataCounts(
    val transactions: Int,
    val accounts: Int,
    val categories: Int,
    val shoppingSessions: Int,
    val shoppingItems: Int,
    val budgets: Int,
    val goals: Int,
    val allowlist: Int,
)

data class BackupOperationState(
    val busyMessage: String? = null,
    val biometricEnabled: Boolean = false,
    val preview: VaultRestorePreview? = null,
    val currentCounts: RestoreDataCounts? = null,
    val driveFiles: List<BackupRemoteRef>? = null,
)
