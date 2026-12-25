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
        const val KEY_DEEP_BINARY_SCRUB = "deep_binary_scrub"
        const val KEY_REMEMBER_DEFAULT_TARGET = "remember_default_target"
        const val KEY_SAVED_TARGET_URI = "saved_target_tree_uri"
        const val KEY_SAVED_TARGET_LABEL = "saved_target_label"
        const val KEY_REDUCE_MOTION = "reduce_motion"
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
            fastListMode = prefs.getBoolean(KEY_FAST_LIST_MODE, true),
            deepBinaryScrub = prefs.getBoolean(KEY_DEEP_BINARY_SCRUB, false),
            rememberDefaultTarget = prefs.getBoolean(KEY_REMEMBER_DEFAULT_TARGET, true),
            savedTargetTreeUri = prefs.getString(KEY_SAVED_TARGET_URI, null)?.takeIf { it.isNotBlank() },
            savedTargetLabel = prefs.getString(KEY_SAVED_TARGET_LABEL, null)?.takeIf { it.isNotBlank() },
            reduceMotion = prefs.getBoolean(KEY_REDUCE_MOTION, false)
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

    fun setDeepBinaryScrub(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEEP_BINARY_SCRUB, enabled).apply()
    }

    fun setRememberDefaultTarget(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMEMBER_DEFAULT_TARGET, enabled).apply()
    }

    fun saveTargetLocation(uriString: String?, label: String?) {
        prefs.edit().apply {
            if (uriString.isNullOrBlank()) {
                remove(KEY_SAVED_TARGET_URI)
                remove(KEY_SAVED_TARGET_LABEL)
            } else {
                putString(KEY_SAVED_TARGET_URI, uriString)
                putString(KEY_SAVED_TARGET_LABEL, label ?: "Saved Folder")
            }
            apply()
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REDUCE_MOTION, enabled).apply()
    }
}
