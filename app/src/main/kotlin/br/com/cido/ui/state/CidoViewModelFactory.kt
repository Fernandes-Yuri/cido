package br.com.cido.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import br.com.cido.di.AppContainer

/**
 * Manual, reflection-free [ViewModelProvider.Factory] wired directly to [AppContainer].
 * Zero Hilt/Koin dependencies.
 */
class CidoViewModelFactory(
    private val container: AppContainer,
    private val messageBus: UiMessageBus,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val handle = extras.createSavedStateHandle()
        return when (modelClass) {
            SessionCoordinator::class.java -> SessionCoordinator(container, handle)
            ResumoViewModel::class.java -> ResumoViewModel(container, messageBus)
            ExtratoViewModel::class.java -> ExtratoViewModel(container, handle, messageBus)
            MarketScannerViewModel::class.java -> MarketScannerViewModel(container, handle, messageBus)
            ConsultorViewModel::class.java -> ConsultorViewModel(container, messageBus)
            CofreViewModel::class.java -> CofreViewModel(container, handle, messageBus)
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        } as T
    }
}
