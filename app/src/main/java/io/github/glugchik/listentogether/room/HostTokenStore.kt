package io.github.glugchik.listentogether.room

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Где хранится секретный hostToken комнаты. */
interface HostTokenStore {
    fun get(roomCode: String): String?
    fun put(roomCode: String, token: String)
    fun remove(roomCode: String)
}

/**
 * Токены хоста хранятся только на этом телефоне, в зашифрованном виде.
 * Ключ шифрования лежит в Android Keystore и не покидает устройство.
 */
class EncryptedHostTokenStore(context: Context) : HostTokenStore {
    @Suppress("DEPRECATION") // EncryptedSharedPreferences помечен устаревшим, но остаётся рабочим и требуется CLAUDE.md
    private val prefs: SharedPreferences = run {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "host_tokens",
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override fun get(roomCode: String): String? = prefs.getString(roomCode, null)
    override fun put(roomCode: String, token: String) = prefs.edit().putString(roomCode, token).apply()
    override fun remove(roomCode: String) = prefs.edit().remove(roomCode).apply()
}

/** Для тестов. */
class InMemoryHostTokenStore : HostTokenStore {
    private val map = mutableMapOf<String, String>()
    override fun get(roomCode: String) = map[roomCode]
    override fun put(roomCode: String, token: String) { map[roomCode] = token }
    override fun remove(roomCode: String) { map.remove(roomCode) }
}
