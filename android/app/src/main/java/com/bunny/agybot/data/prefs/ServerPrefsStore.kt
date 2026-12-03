package com.bunny.agybot.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.serverDataStore by preferencesDataStore(name = "agy_server")

class ServerPrefsStore(context: Context) {
    private val store = context.applicationContext.serverDataStore
    private val defaults = ServerConfig()

    val config: Flow<ServerConfig> = store.data.map { prefs ->
        ServerConfig(
            serverUrl = prefs[SERVER_URL] ?: defaults.serverUrl,
            apiToken = prefs[API_TOKEN] ?: defaults.apiToken,
            themeMode = ThemeMode.entries.firstOrNull { it.name == prefs[THEME_MODE] } ?: defaults.themeMode,
            language = prefs[LANGUAGE] ?: defaults.language,
        )
    }

    suspend fun save(config: ServerConfig) {
        store.edit { prefs ->
            prefs[SERVER_URL] = config.serverUrl
            prefs[API_TOKEN] = config.apiToken
            prefs[THEME_MODE] = config.themeMode.name
            prefs[LANGUAGE] = config.language
        }
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        store.edit { it[THEME_MODE] = themeMode.name }
    }

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val API_TOKEN = stringPreferencesKey("api_token")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
    }
}
