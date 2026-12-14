package io.github.rude56.poemstatus

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.rude56.poemstatus.data.repository.SettingsRepositoryImpl
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.theme.ThemeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class UiPrefsViewModel : ViewModel() {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE).also {
        SettingsRepositoryImpl.initialize(it, ConfigStore.usesNewInstallDefaults(app))
    }
    private val session = AppState.attach(readState())
    val state = session.state

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in observedKeys) {
            session.preferencesChanged(readState())
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
        viewModelScope.launch {
            session.initialize {
                withContext(Dispatchers.IO) {
                    val saved = ConfigStore.load(app)
                    saved to PoemLibrary.load(saved.poemsSeeded, saved.poemsJson)
                }
            }
        }
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun readState(): UiPrefsState = UiPrefsState(
        appSettings = ThemeController.getAppSettings(app),
        uiMode = UiMode.fromValue(prefs.getString("ui_mode", UiMode.DEFAULT_VALUE) ?: UiMode.DEFAULT_VALUE),
        enableBlur = prefs.getBoolean("enable_blur", true),
        enableFloatingBottomBar = prefs.getBoolean("enable_floating_bottom_bar", true),
        enableFloatingBottomBarBlur = prefs.getBoolean("enable_floating_bottom_bar_blur", true),
        enablePredictiveBack = prefs.getBoolean("enable_predictive_back", true),
        enableSwipeDismiss = prefs.getBoolean("enable_swipe_dismiss", true),
        pageScale = prefs.getFloat("page_scale", 1.0f),
    )

    private companion object {
        val observedKeys = setOf(
            "color_mode",
            "key_color",
            "color_style",
            "color_spec",
            "ui_mode",
            "miuix_monet",
            "enable_blur",
            "enable_floating_bottom_bar",
            "enable_floating_bottom_bar_blur",
            "enable_predictive_back",
            "enable_swipe_dismiss",
            "page_scale",
        )
    }
}

lateinit var app: PoemApplication
