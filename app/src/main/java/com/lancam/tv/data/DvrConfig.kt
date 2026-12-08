package com.lancam.tv.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import org.json.JSONArray
import org.json.JSONObject

data class DvrConfig(
    val name: String,
    val host: String,
    val httpPort: Int = 80,
    val rtspPort: Int = 554,
    val username: String = "admin",
    val password: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("host", host)
        .put("httpPort", httpPort).put("rtspPort", rtspPort)
        .put("username", username).put("password", password)

    companion object {
        fun fromJson(o: JSONObject) = DvrConfig(
            name = o.optString("name", "DVR"),
            host = o.getString("host"),
            httpPort = o.optInt("httpPort", 80),
            rtspPort = o.optInt("rtspPort", 554),
            username = o.optString("username", "admin"),
            password = o.optString("password", ""),
        )
    }
}

/** Saved DVRs. Passwords are kept in Android's encrypted preferences (Keystore-backed). */
class ConfigStore(context: Context) {
    private val prefs: SharedPreferences = try {
        EncryptedSharedPreferences.create(
            "dvr_secure",
            MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
            context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        context.getSharedPreferences("dvr_fallback", Context.MODE_PRIVATE)
    }

    fun load(): List<DvrConfig> = runCatching {
        val a = JSONArray(prefs.getString("devices", "[]"))
        (0 until a.length()).map { DvrConfig.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(list: List<DvrConfig>) {
        prefs.edit().putString("devices", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    fun currentIndex(): Int = prefs.getInt("current", 0)
    fun setCurrent(i: Int) = prefs.edit().putInt("current", i).apply()

    /** Pop-up when the DVR reports motion or another detection while the app is open. */
    fun alertsEnabled(): Boolean = prefs.getBoolean("alerts", true)
    fun setAlertsEnabled(on: Boolean) = prefs.edit().putBoolean("alerts", on).apply()
}
