package com.forgegrid.cliptag.data

import android.content.Context
import android.content.SharedPreferences

class PreferencesManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("cliptag_prefs", Context.MODE_PRIVATE)

    private companion object {
        const val KEY_DARK_THEME = "dark_theme"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_DEFAULT_SEPARATOR = "default_separator"
        const val KEY_DEFAULT_PADDING = "default_padding"
        const val KEY_DEFAULT_STRIP = "default_strip_source_metadata"
        const val KEY_FAST_LIST_MODE = "fast_list_mode"
    }

    fun load(): AppPreferences {
        val sepName = prefs.getString(KEY_DEFAULT_SEPARATOR, SeparatorOption.UNDERSCORE.name)
        val sep = SeparatorOption.entries.firstOrNull { it.name == sepName }
            ?: SeparatorOption.UNDERSCORE
        val padding = prefs.getString(KEY_DEFAULT_PADDING, "001") ?: "001"
        return AppPreferences(
            darkTheme = prefs.getBoolean(KEY_DARK_THEME, false),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
            defaultSeparator = sep,
            defaultPadding = padding,
            defaultStripSourceMetadata = prefs.getBoolean(KEY_DEFAULT_STRIP, true),
            fastListMode = prefs.getBoolean(KEY_FAST_LIST_MODE, true)
        )
    }

    fun setDarkTheme(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, enabled).apply()
    }

    fun setOnboardingCompleted(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
    }

    fun setDefaultSeparator(separator: SeparatorOption) {
        prefs.edit().putString(KEY_DEFAULT_SEPARATOR, separator.name).apply()
    }

    fun setDefaultPadding(padding: String) {
        prefs.edit().putString(KEY_DEFAULT_PADDING, padding).apply()
    }

    fun setDefaultStripSourceMetadata(strip: Boolean) {
        prefs.edit().putBoolean(KEY_DEFAULT_STRIP, strip).apply()
    }

    fun setFastListMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FAST_LIST_MODE, enabled).apply()
    }
}
