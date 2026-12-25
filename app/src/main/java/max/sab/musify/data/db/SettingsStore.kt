package max.sab.musify.data.db

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import max.sab.musify.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "musify_settings")

internal fun toggleLikedId(ids: Set<String>, id: String): Set<String> =
    if (id in ids) ids - id else ids + id

@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.dataStore
    private val secureTokens = SecureTokenStore()

    val serverUrl: Flow<String> = dataStore.data.map { it[SERVER_URL] ?: BuildConfig.DEFAULT_SERVER_URL }
    val accessToken: Flow<String?> = dataStore.data.map { it[ACCESS_TOKEN] }
    val refreshToken: Flow<String?> = dataStore.data.map { preferences ->
        preferences[REFRESH_TOKEN]?.let(secureTokens::decrypt)
    }
    val isLoggedIn: Flow<Boolean> = dataStore.data.map { !it[ACCESS_TOKEN].isNullOrBlank() }
    val wifiOnly: Flow<Boolean> = dataStore.data.map { it[WIFI_ONLY] ?: true }
    val storageLimitGb: Flow<Int> = dataStore.data.map { it[STORAGE_LIMIT_GB] ?: 32 }
    val lastSyncTime: Flow<Long?> = dataStore.data.map { it[LAST_SYNC_TIME] }
    val lastSyncGeneration: Flow<Int> = dataStore.data.map { it[LAST_SYNC_GENERATION] ?: 0 }
    val syncScopeJson: Flow<String?> = dataStore.data.map { it[SYNC_SCOPE] }
    val recentTrackIds: Flow<List<String>> = dataStore.data.map {
        it[RECENT_TRACKS]?.split(SEPARATOR)?.filter(String::isNotBlank).orEmpty()
    }
    val likedTrackIds: Flow<Set<String>> = dataStore.data.map {
        it[LIKED_TRACKS]?.split(SEPARATOR)?.filter(String::isNotBlank).orEmpty().toSet()
    }

    suspend fun setServerUrl(url: String) = dataStore.edit { it[SERVER_URL] = url }

    suspend fun saveTokens(accessToken: String, refreshToken: String) {
        val encryptedRefresh = secureTokens.encrypt(refreshToken)
        dataStore.edit {
            it[ACCESS_TOKEN] = accessToken
            it[REFRESH_TOKEN] = encryptedRefresh
        }
    }

    suspend fun setAccessToken(token: String) = dataStore.edit { it[ACCESS_TOKEN] = token }

    suspend fun clearAuth() = dataStore.edit {
        it.remove(ACCESS_TOKEN)
        it.remove(REFRESH_TOKEN)
    }

    suspend fun setWifiOnly(value: Boolean) = dataStore.edit { it[WIFI_ONLY] = value }

    suspend fun setStorageLimitGb(value: Int) = dataStore.edit {
        it[STORAGE_LIMIT_GB] = value.coerceIn(1, 512)
    }

    suspend fun setSyncScopeJson(value: String) = dataStore.edit { it[SYNC_SCOPE] = value }

    suspend fun recordSync(generation: Int, time: Long) = dataStore.edit {
        it[LAST_SYNC_TIME] = time
        it[LAST_SYNC_GENERATION] = generation
    }

    suspend fun addRecentTrack(id: String) = dataStore.edit {
        val current = it[RECENT_TRACKS]?.split(SEPARATOR).orEmpty()
        it[RECENT_TRACKS] = (listOf(id) + current.filterNot(id::equals)).take(20).joinToString(SEPARATOR)
    }

    suspend fun toggleLikedTrack(id: String) = dataStore.edit {
        val current = it[LIKED_TRACKS]?.split(SEPARATOR).orEmpty().filter(String::isNotBlank).toSet()
        it[LIKED_TRACKS] = toggleLikedId(current, id).joinToString(SEPARATOR)
    }

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token_encrypted")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val STORAGE_LIMIT_GB = intPreferencesKey("storage_limit_gb")
        val LAST_SYNC_TIME = longPreferencesKey("last_sync_time")
        val LAST_SYNC_GENERATION = intPreferencesKey("last_sync_generation")
        val RECENT_TRACKS = stringPreferencesKey("recent_tracks")
        val LIKED_TRACKS = stringPreferencesKey("liked_tracks")
        val SYNC_SCOPE = stringPreferencesKey("sync_scope")
        const val SEPARATOR = "\u001f"
    }
}

private class SecureTokenStore {
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                android.security.keystore.KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                        android.security.keystore.KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }

    fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    fun decrypt(value: String): String? = runCatching {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val KEY_ALIAS = "musify_refresh_token"
        const val IV_SIZE = 12
    }
}
