package io.github.rude56.poemstatus

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import io.github.rude56.poemstatus.ui.theme.AppSettings

class PoemApplication : Application(), ViewModelStoreOwner {
    private val appViewModelStore by lazy { ViewModelStore() }
    override val viewModelStore: ViewModelStore
        get() = appViewModelStore
    override fun onCreate() {
        super.onCreate()
        app = this
        PauseAppInventory.observe(this)
    }
}

val currentAppSettings: AppSettings
    get() = io.github.rude56.poemstatus.ui.theme.ThemeController.getAppSettings(app)
