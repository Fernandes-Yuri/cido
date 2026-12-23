package br.com.cido

import android.app.Application
import br.com.cido.di.AppContainer
import br.com.cido.di.DefaultAppContainer

class CidoApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(applicationContext = this)
    }
}
