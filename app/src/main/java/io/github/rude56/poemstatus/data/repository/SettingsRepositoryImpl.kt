package io.github.rude56.poemstatus.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.rude56.poemstatus.app
import io.github.rude56.poemstatus.ui.UiMode

class SettingsRepositoryImpl : SettingsRepository {
    private val prefs by lazy {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    override var uiMode: String
        get() = prefs.getString("ui_mode", UiMode.DEFAULT_VALUE) ?: UiMode.DEFAULT_VALUE
        set(value) = prefs.edit { putString("ui_mode", value) }

    override var themeMode: Int
        get() = prefs.getInt("color_mode", 0)
        set(value) = prefs.edit { putInt("color_mode", value) }

    override fun setUiModeAndTheme(uiMode: String, themeMode: Int) {

        prefs.edit {
            putString("ui_mode", uiMode)
            putInt("color_mode", themeMode)
        }
    }

    override var miuixMonet: Boolean
        get() = prefs.getBoolean("miuix_monet", false)
        set(value) = prefs.edit { putBoolean("miuix_monet", value) }

    override var keyColor: Int
        get() = prefs.getInt("key_color", 0)
        set(value) = prefs.edit { putInt("key_color", value) }

    override var colorStyle: String
        get() = prefs.getString("color_style", PaletteStyle.TonalSpot.name)
            ?: PaletteStyle.TonalSpot.name
        set(value) = prefs.edit { putString("color_style", value) }

    override var colorSpec: String
        get() = prefs.getString("color_spec", ColorSpec.SpecVersion.Default.name)
            ?: ColorSpec.SpecVersion.Default.name
        set(value) = prefs.edit { putString("color_spec", value) }

    override var enablePredictiveBack: Boolean
        get() = prefs.getBoolean("enable_predictive_back", true)
        set(value) = prefs.edit { putBoolean("enable_predictive_back", value) }

    override var enableSwipeDismiss: Boolean
        get() = prefs.getBoolean("enable_swipe_dismiss", true)
        set(value) = prefs.edit { putBoolean("enable_swipe_dismiss", value) }

    override var enableBlur: Boolean
        get() = prefs.getBoolean("enable_blur", true)
        set(value) = prefs.edit { putBoolean("enable_blur", value) }

    override var enableFloatingBottomBar: Boolean
        get() = prefs.getBoolean("enable_floating_bottom_bar", true)
        set(value) = prefs.edit { putBoolean("enable_floating_bottom_bar", value) }

    override var enableFloatingBottomBarBlur: Boolean
        get() = prefs.getBoolean("enable_floating_bottom_bar_blur", true)
        set(value) = prefs.edit { putBoolean("enable_floating_bottom_bar_blur", value) }

    override var pageScale: Float
        get() = prefs.getFloat("page_scale", 1.0f)
        set(value) = prefs.edit { putFloat("page_scale", value) }

    companion object {
        private val appearanceDefaults = mapOf(
            "ui_mode" to UiMode.DEFAULT_VALUE,
            "color_mode" to 0,
            "key_color" to 0,
            "color_style" to PaletteStyle.TonalSpot.name,
            "color_spec" to ColorSpec.SpecVersion.Default.name,
            "enable_predictive_back" to true,
            "enable_swipe_dismiss" to true,
            "enable_blur" to true,
            "enable_floating_bottom_bar" to true,
            "enable_floating_bottom_bar_blur" to true,
            "page_scale" to 1.0f,
        )

        fun initialize(prefs: SharedPreferences, newInstall: Boolean) {
            val saved = prefs.all
            if (saved.keys.containsAll(appearanceDefaults.keys) && "miuix_monet" in saved) return
            prefs.edit {
                for ((key, value) in appearanceDefaults) {
                    if (key in saved) continue
                    when (value) {
                        is String -> putString(key, value)
                        is Int -> putInt(key, value)
                        is Float -> putFloat(key, value)
                        is Boolean -> putBoolean(key, value)
                        else -> error("Unsupported appearance preference: $key")
                    }
                }
                if ("miuix_monet" !in saved) putBoolean("miuix_monet", newInstall && saved.isEmpty())
            }
        }
    }
}
