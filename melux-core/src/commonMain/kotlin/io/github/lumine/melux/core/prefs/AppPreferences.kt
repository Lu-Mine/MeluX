package io.github.lumine.melux.core.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeModePreference {
    SYSTEM,
    LIGHT,
    DARK,
}

/** Window-level preferences that survive restarts; source state never lives here. */
class AppPreferences(private val store: DataStore<Preferences>) {
    val defaultProviderId: Flow<String?> = store.data.map { it[DEFAULT_PROVIDER]?.takeIf(String::isNotBlank) }
    val sidebarCollapsed: Flow<Boolean> = store.data.map { it[SIDEBAR_COLLAPSED] ?: false }
    val themeMode: Flow<ThemeModePreference> = store.data.map { prefs ->
        prefs[THEME_MODE]?.let { raw -> ThemeModePreference.entries.firstOrNull { it.name == raw } }
            ?: ThemeModePreference.SYSTEM
    }
    val dynamicAccent: Flow<Boolean> = store.data.map { it[DYNAMIC_ACCENT] ?: false }
    val colorfulPageBackgrounds: Flow<Boolean> = store.data.map { it[COLORFUL_PAGE_BACKGROUNDS] ?: true }
    val liquidGlassEnabled: Flow<Boolean> = store.data.map { it[LIQUID_GLASS_ENABLED] ?: true }
    val searchHistory: Flow<List<String>> = store.data.map { prefs ->
        prefs[SEARCH_HISTORY].orEmpty()
            .split(HISTORY_DELIMITER)
            .map(String::trim)
            .filter(String::isNotEmpty)
    }

    suspend fun setDefaultProviderId(providerId: String?) = store.edit { preferences ->
        if (providerId.isNullOrBlank()) preferences.remove(DEFAULT_PROVIDER) else preferences[DEFAULT_PROVIDER] = providerId
    }

    suspend fun setSidebarCollapsed(collapsed: Boolean) = store.edit { preferences ->
        preferences[SIDEBAR_COLLAPSED] = collapsed
    }

    suspend fun setThemeMode(mode: ThemeModePreference) = store.edit { preferences ->
        preferences[THEME_MODE] = mode.name
    }

    suspend fun setDynamicAccent(enabled: Boolean) = store.edit { preferences ->
        preferences[DYNAMIC_ACCENT] = enabled
    }

    suspend fun setColorfulPageBackgrounds(enabled: Boolean) = store.edit { preferences ->
        preferences[COLORFUL_PAGE_BACKGROUNDS] = enabled
    }

    suspend fun setLiquidGlassEnabled(enabled: Boolean) = store.edit { preferences ->
        preferences[LIQUID_GLASS_ENABLED] = enabled
    }

    suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        store.edit { preferences ->
            val current = preferences[SEARCH_HISTORY].orEmpty()
                .split(HISTORY_DELIMITER)
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.equals(trimmed, ignoreCase = true) }
            val updated = (listOf(trimmed) + current).take(MAX_SEARCH_HISTORY)
            preferences[SEARCH_HISTORY] = updated.joinToString(HISTORY_DELIMITER.toString())
        }
    }

    suspend fun removeSearchHistory(query: String) = store.edit { preferences ->
        val updated = preferences[SEARCH_HISTORY].orEmpty()
            .split(HISTORY_DELIMITER)
            .map(String::trim)
            .filter { it.isNotEmpty() && it != query }
        if (updated.isEmpty()) preferences.remove(SEARCH_HISTORY)
        else preferences[SEARCH_HISTORY] = updated.joinToString(HISTORY_DELIMITER.toString())
    }

    suspend fun clearSearchHistory() = store.edit { preferences ->
        preferences.remove(SEARCH_HISTORY)
    }

    companion object {
        val corruptionHandler = ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

        private const val HISTORY_DELIMITER = '\u001F'
        private const val MAX_SEARCH_HISTORY = 15

        private val DEFAULT_PROVIDER = stringPreferencesKey("default_provider_id")
        private val SIDEBAR_COLLAPSED = booleanPreferencesKey("sidebar_collapsed")
        private val THEME_MODE = stringPreferencesKey("theme_mode")
        private val DYNAMIC_ACCENT = booleanPreferencesKey("dynamic_accent")
        private val COLORFUL_PAGE_BACKGROUNDS = booleanPreferencesKey("colorful_page_backgrounds")
        private val LIQUID_GLASS_ENABLED = booleanPreferencesKey("liquid_glass_enabled")
        private val SEARCH_HISTORY = stringPreferencesKey("search_history")
    }
}
