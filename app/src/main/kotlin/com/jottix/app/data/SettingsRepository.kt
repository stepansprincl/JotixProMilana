package com.jottix.app.data

import android.content.Context
import com.google.gson.Gson
import com.jottix.app.domain.model.StudioSettings

class SettingsRepository(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    fun load(): StudioSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return StudioSettings()
        return runCatching {
            gson.fromJson(raw, StudioSettings::class.java) ?: StudioSettings()
        }.getOrDefault(StudioSettings())
    }

    fun save(settings: StudioSettings) {
        prefs.edit().putString(KEY_SETTINGS, gson.toJson(settings)).apply()
    }

    companion object {
        private const val PREFS_NAME = "jottix_studio_prefs"
        private const val KEY_SETTINGS = "studio_settings_json"
    }
}
