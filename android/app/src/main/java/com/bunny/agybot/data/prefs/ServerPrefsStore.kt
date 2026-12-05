package com.bunny.agybot.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.model.ThemeMode
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.serverDataStore by preferencesDataStore(name = "agy_server")

class ServerPrefsStore(context: Context) {
    private val store = context.applicationContext.serverDataStore
    private val defaults = ServerConfig()

    internal val configWithSnapshotScope: Flow<Pair<ServerConfig, String?>> = store.data.map { prefs ->
        val storedToken = prefs[API_TOKEN]
        val token = withContext(Dispatchers.IO) { readToken(storedToken) }
        val config = ServerConfig(
            serverUrl = prefs[SERVER_URL] ?: defaults.serverUrl,
            apiToken = token ?: defaults.apiToken,
            themeMode = ThemeMode.entries.firstOrNull { it.name == prefs[THEME_MODE] } ?: defaults.themeMode,
            language = prefs[LANGUAGE] ?: defaults.language,
        )
        val scope = if (storedToken != null && token == null) UUID.randomUUID().toString() else prefs[SNAPSHOT_SCOPE]
        config to scope
    }

    val config: Flow<ServerConfig> = configWithSnapshotScope.map { it.first }

    suspend fun save(config: ServerConfig) {
        saveWithSnapshotScope(config)
    }

    internal suspend fun saveWithSnapshotScope(config: ServerConfig): String? =
        withContext(Dispatchers.IO) {
            val updated = store.edit { prefs ->
                val storedToken = prefs[API_TOKEN]
                val previousToken = readToken(storedToken)
                if (config.serverUrl != (prefs[SERVER_URL] ?: defaults.serverUrl) ||
                    config.apiToken != (previousToken ?: defaults.apiToken) ||
                    (storedToken != null && previousToken == null)
                ) {
                    prefs[SNAPSHOT_SCOPE] = UUID.randomUUID().toString()
                }
                prefs[SERVER_URL] = config.serverUrl
                prefs[API_TOKEN] = if (storedToken?.startsWith(TOKEN_PREFIX) == true && previousToken == config.apiToken) {
                    storedToken
                } else {
                    writeToken(config.apiToken)
                }
                prefs[THEME_MODE] = config.themeMode.name
                prefs[LANGUAGE] = config.language
            }
            updated[SNAPSHOT_SCOPE]
        }

    suspend fun setThemeMode(themeMode: ThemeMode) = withContext(Dispatchers.IO) {
        store.edit { prefs ->
            prefs[THEME_MODE] = themeMode.name
            prefs[API_TOKEN]?.takeUnless { it.startsWith(TOKEN_PREFIX) }?.let {
                prefs[API_TOKEN] = writeToken(it)
            }
        }
        Unit
    }

    private fun readToken(value: String?): String? {
        if (value == null || !value.startsWith(TOKEN_PREFIX)) return value
        return runCatching {
            val bytes = Base64.getDecoder().decode(value.removePrefix(TOKEN_PREFIX))
            val key = tokenKey(create = false) ?: return null
            val cipher = Cipher.getInstance(TOKEN_CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun writeToken(token: String): String {
        if (token.isEmpty()) return token
        return runCatching {
            val key = checkNotNull(tokenKey(create = true))
            val cipher = Cipher.getInstance(TOKEN_CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            TOKEN_PREFIX + Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(token.toByteArray()))
        }.getOrDefault(token)
    }

    private fun tokenKey(create: Boolean): SecretKey? = synchronized(keyLock) {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keystore.getKey(TOKEN_ALIAS, null) as? SecretKey
        if (existing != null || !create) return@synchronized existing
        val spec = KeyGenParameterSpec.Builder(
            TOKEN_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private companion object {
        const val TOKEN_PREFIX = "enc:v1:"
        const val TOKEN_ALIAS = "agy_token_key"
        const val TOKEN_CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        val keyLock = Any()
        val SERVER_URL = stringPreferencesKey("server_url")
        val API_TOKEN = stringPreferencesKey("api_token")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val SNAPSHOT_SCOPE = stringPreferencesKey("snapshot_scope")
    }
}
