package com.custom.simautodns

import android.content.Context
import android.content.SharedPreferences
import android.telephony.SubscriptionManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persistent settings and the rolling switch log (last [MAX_LOGS] entries). */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = sp.getBoolean(KEY_MASTER, false)
        set(value) = sp.edit().putBoolean(KEY_MASTER, value).apply()

    /** Subscription ID of the SIM that should use the DoT server; INVALID when not bound. */
    var targetSubId: Int
        get() = sp.getInt(KEY_TARGET_SUB, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        set(value) = sp.edit().putInt(KEY_TARGET_SUB, value).apply()

    /** When true, the app's card is hidden from the recents (recent tasks) list. */
    var hideFromRecents: Boolean
        get() = sp.getBoolean(KEY_HIDE_RECENTS, false)
        set(value) = sp.edit().putBoolean(KEY_HIDE_RECENTS, value).apply()

    var dotHost: String
        get() = sp.getString(KEY_DOT_HOST, DEFAULT_DOT_HOST) ?: DEFAULT_DOT_HOST
        set(value) = sp.edit().putString(KEY_DOT_HOST, value).apply()

    /** Custom DoT hostnames the user typed (not presets), newest first. */
    fun dotHostHistory(): List<String> =
        try {
            val arr = JSONArray(sp.getString(KEY_DOT_HISTORY, "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { h -> h.isNotBlank() } }
        } catch (e: Exception) {
            emptyList()
        }

    fun addDotHostHistory(host: String) {
        val next = (listOf(host) + dotHostHistory().filter { it != host }).take(MAX_HISTORY)
        sp.edit().putString(KEY_DOT_HISTORY, JSONArray(next).toString()).apply()
    }

    fun removeDotHostHistory(host: String) {
        val next = dotHostHistory().filter { it != host }
        sp.edit().putString(KEY_DOT_HISTORY, JSONArray(next).toString()).apply()
    }

    fun addLog(reason: String, result: String) {
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        synchronized(LOCK) {
            val old = readLogArray()
            val next = JSONArray()
            next.put(JSONObject().put("t", time).put("r", reason).put("s", result))
            for (i in 0 until minOf(old.length(), MAX_LOGS - 1)) next.put(old.get(i))
            sp.edit().putString(KEY_LOGS, next.toString()).apply()
        }
    }

    /** Newest first, formatted as "time  reason → result". */
    fun logs(): List<String> {
        val arr = synchronized(LOCK) { readLogArray() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            "${o.optString("t")}  ${o.optString("r")} → ${o.optString("s")}"
        }
    }

    fun registerListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        sp.registerOnSharedPreferenceChangeListener(l)

    fun unregisterListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        sp.unregisterOnSharedPreferenceChangeListener(l)

    private fun readLogArray(): JSONArray =
        try {
            JSONArray(sp.getString(KEY_LOGS, "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }

    companion object {
        const val DEFAULT_DOT_HOST = "1dot1dot1dot1.cloudflare-dns.com"
        const val MAX_LOGS = 10
        const val MAX_HISTORY = 10
        const val KEY_LOGS = "logs"
        private const val FILE = "sim_auto_dns"
        private const val KEY_MASTER = "master_enabled"
        private const val KEY_TARGET_SUB = "target_sub_id"
        private const val KEY_DOT_HOST = "dot_host"
        private const val KEY_DOT_HISTORY = "dot_host_history"
        private const val KEY_HIDE_RECENTS = "hide_from_recents"
        private val LOCK = Any()
    }
}
