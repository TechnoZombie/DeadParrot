package tz.deadparrot.control

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("deadparrot_control", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString("server_url", "") ?: ""
        set(value) = prefs.edit().putString("server_url", value).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(value) = prefs.edit().putString("token", value).apply()

    /** Keep the foreground service running while monitoring is active. */
    var keepAlive: Boolean
        get() = prefs.getBoolean("keep_alive", true)
        set(value) = prefs.edit().putBoolean("keep_alive", value).apply()

    /** Whether to play the live monitor audio on this phone. */
    var remoteAudio: Boolean
        get() = prefs.getBoolean("remote_audio", false)
        set(value) = prefs.edit().putBoolean("remote_audio", value).apply()

    var remoteVolume: Int
        get() = prefs.getInt("remote_volume", 100)
        set(value) = prefs.edit().putInt("remote_volume", value).apply()
}
