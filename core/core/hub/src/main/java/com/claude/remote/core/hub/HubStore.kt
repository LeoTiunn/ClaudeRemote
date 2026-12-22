package com.claude.remote.core.hub

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** What the app remembers about its hub. The password is never stored: signing in
 *  yields a session cookie, and the cookie is all that is kept. */
interface HubStore {
    var url: String
    var username: String
    var session: String
}

@Singleton
class EncryptedHubStore @Inject constructor(
    @ApplicationContext private val context: Context
) : HubStore {

    private val prefs: SharedPreferences = try {
        open()
    } catch (_: Exception) {
        // The file came from a backup of another phone, whose key this one lacks.
        context.deleteSharedPreferences(FILE)
        open()
    }

    private fun open(): SharedPreferences = EncryptedSharedPreferences.create(
        context,
        FILE,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    override var url: String
        get() = prefs.getString("url", null) ?: DEFAULT_URL
        set(value) = prefs.edit().putString("url", value).apply()

    override var username: String
        get() = prefs.getString("username", null) ?: "leo"
        set(value) = prefs.edit().putString("username", value).apply()

    override var session: String
        get() = prefs.getString("session", null) ?: ""
        set(value) = prefs.edit().putString("session", value).apply()

    companion object {
        private const val FILE = "hub"
        const val DEFAULT_URL = "https://asune.asuscomm.com:9487"
    }
}
