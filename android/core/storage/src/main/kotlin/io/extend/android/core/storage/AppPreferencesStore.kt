package io.extend.android.core.storage

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppPreferencesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _preferences = MutableStateFlow(readPreferences())
    val preferences: StateFlow<AppPreferences> = _preferences.asStateFlow()

    fun setTheme(theme: ThemePreference) = update { it.copy(theme = theme) }
    fun setDefaultScaling(scaling: ScalingMode) = update { it.copy(defaultScaling = scaling) }
    fun setDefaultOrientation(orientation: OrientationPreference) =
        update { it.copy(defaultOrientation = orientation) }
    fun setShowDiagnosticsOnStart(enabled: Boolean) =
        update { it.copy(showDiagnosticsOnStart = enabled) }
    fun setKeepScreenAwake(enabled: Boolean) = update { it.copy(keepScreenAwake = enabled) }
    fun setPreferHardwareH264(enabled: Boolean) = update { it.copy(preferHardwareH264 = enabled) }

    private fun update(transform: (AppPreferences) -> AppPreferences) {
        val updated = transform(_preferences.value)
        _preferences.value = updated
        prefs.edit()
            .putString(KEY_THEME, updated.theme.name)
            .putString(KEY_SCALING, updated.defaultScaling.name)
            .putString(KEY_ORIENTATION, updated.defaultOrientation.name)
            .putBoolean(KEY_DIAGNOSTICS_START, updated.showDiagnosticsOnStart)
            .putBoolean(KEY_KEEP_AWAKE, updated.keepScreenAwake)
            .putBoolean(KEY_PREFER_HW_H264, updated.preferHardwareH264)
            .apply()
    }

    private fun readPreferences(): AppPreferences = AppPreferences(
        theme = enumOrDefault(prefs.getString(KEY_THEME, null), ThemePreference.SYSTEM),
        defaultScaling = enumOrDefault(prefs.getString(KEY_SCALING, null), ScalingMode.FIT),
        defaultOrientation = enumOrDefault(
            prefs.getString(KEY_ORIENTATION, null),
            OrientationPreference.AUTO,
        ),
        showDiagnosticsOnStart = prefs.getBoolean(KEY_DIAGNOSTICS_START, false),
        keepScreenAwake = prefs.getBoolean(KEY_KEEP_AWAKE, true),
        preferHardwareH264 = prefs.getBoolean(KEY_PREFER_HW_H264, true),
    )

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, fallback: T): T =
        if (name == null) fallback else runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)

    companion object {
        private const val PREFS_NAME = "extend_preferences"
        private const val KEY_THEME = "theme"
        private const val KEY_SCALING = "default_scaling"
        private const val KEY_ORIENTATION = "default_orientation"
        private const val KEY_DIAGNOSTICS_START = "show_diagnostics_on_start"
        private const val KEY_KEEP_AWAKE = "keep_screen_awake"
        private const val KEY_PREFER_HW_H264 = "prefer_hardware_h264"
    }
}
