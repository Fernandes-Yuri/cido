package br.com.cido

import android.app.Application
import br.com.cido.di.AppContainer
import br.com.cido.di.DefaultAppContainer
import br.com.cido.nls.NlsDiagnosticLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CidoApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(applicationContext = this)
        applicationScope.launch { NlsDiagnosticLogStore(this@CidoApplication).listRecent() }
    }
}
