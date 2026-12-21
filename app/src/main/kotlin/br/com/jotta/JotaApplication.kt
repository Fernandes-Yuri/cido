package br.com.jotta

import android.app.Application
import br.com.jotta.di.AppContainer
import br.com.jotta.di.DefaultAppContainer

class JotaApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(applicationContext = this)
    }
}
