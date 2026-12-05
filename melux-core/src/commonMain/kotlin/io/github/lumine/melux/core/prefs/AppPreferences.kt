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

/** Window-level preferences that survive restarts; source state never lives here. */
class AppPreferences(private val store: DataStore<Preferences>) {
    val defaultProviderId: Flow<String?> = store.data.map { it[DEFAULT_PROVIDER]?.takeIf(String::isNotBlank) }
    val sidebarCollapsed: Flow<Boolean> = store.data.map { it[SIDEBAR_COLLAPSED] ?: false }

    suspend fun setDefaultProviderId(providerId: String?) = store.edit { preferences ->
        if (providerId.isNullOrBlank()) preferences.remove(DEFAULT_PROVIDER) else preferences[DEFAULT_PROVIDER] = providerId
    }

    suspend fun setSidebarCollapsed(collapsed: Boolean) = store.edit { preferences ->
        preferences[SIDEBAR_COLLAPSED] = collapsed
    }

    companion object {
        val corruptionHandler = ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

        private val DEFAULT_PROVIDER = stringPreferencesKey("default_provider_id")
        private val SIDEBAR_COLLAPSED = booleanPreferencesKey("sidebar_collapsed")
    }
}
