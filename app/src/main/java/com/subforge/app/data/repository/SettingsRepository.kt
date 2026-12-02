package com.subforge.app.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.subforge.app.data.model.SubtitleStyle
import com.subforge.app.data.model.TranslationSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.subForgeDataStore: DataStore<Preferences> by preferencesDataStore(name = "subforge_prefs")

class SettingsRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val settingsKey = stringPreferencesKey("translation_settings_json")
    private val styleKey = stringPreferencesKey("default_subtitle_style_json")

    val settingsFlow: Flow<TranslationSettings> = context.subForgeDataStore.data.map { prefs ->
        val raw = prefs[settingsKey]
        if (raw.isNullOrBlank()) {
            TranslationSettings()
        } else {
            runCatching { json.decodeFromString<TranslationSettings>(raw) }
                .getOrDefault(TranslationSettings())
        }
    }

    val defaultStyleFlow: Flow<SubtitleStyle> = context.subForgeDataStore.data.map { prefs ->
        val raw = prefs[styleKey]
        if (raw.isNullOrBlank()) {
            SubtitleStyle()
        } else {
            runCatching { json.decodeFromString<SubtitleStyle>(raw) }
                .getOrDefault(SubtitleStyle())
        }
    }

    suspend fun getSettings(): TranslationSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (TranslationSettings) -> TranslationSettings) {
        context.subForgeDataStore.edit { prefs ->
            val current = prefs[settingsKey]?.let {
                runCatching { json.decodeFromString<TranslationSettings>(it) }.getOrNull()
            } ?: TranslationSettings()
            val updated = transform(current)
            prefs[settingsKey] = json.encodeToString(updated)
        }
    }

    suspend fun updateDefaultStyle(transform: (SubtitleStyle) -> SubtitleStyle) {
        context.subForgeDataStore.edit { prefs ->
            val current = prefs[styleKey]?.let {
                runCatching { json.decodeFromString<SubtitleStyle>(it) }.getOrNull()
            } ?: SubtitleStyle()
            val updated = transform(current)
            prefs[styleKey] = json.encodeToString(updated)
        }
    }
}
