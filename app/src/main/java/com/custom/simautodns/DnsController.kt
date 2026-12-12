package com.custom.simautodns

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.telephony.SubscriptionManager

/**
 * Core logic: reads the current network / data-SIM state and writes the system
 * Private DNS settings (Settings.Global "private_dns_mode" / "private_dns_specifier").
 *
 * Truth table:
 *  - No Wi-Fi AND cellular data connected AND default data SIM == target SIM
 *      → private_dns_specifier = <DoT host>, then private_dns_mode = "hostname"
 *  - Anything else → private_dns_mode = "opportunistic" (specifier is kept)
 */
object DnsController {

    const val MODE_OFF = "off"
    const val MODE_OPPORTUNISTIC = "opportunistic"
    const val MODE_HOSTNAME = "hostname"

    private const val KEY_MODE = "private_dns_mode"
    private const val KEY_SPECIFIER = "private_dns_specifier"
    private const val KEY_MULTI_SIM_DATA = "multi_sim_data_call"

    enum class NetType { WIFI, CELLULAR, NONE }

    data class NetState(val wifi: Boolean, val cellular: Boolean) {
        val type: NetType
            get() = when {
                wifi -> NetType.WIFI
                cellular -> NetType.CELLULAR
                else -> NetType.NONE
            }
    }

    sealed class Outcome {
        /** Settings already matched the target; nothing written. */
        data class Unchanged(val mode: String) : Outcome()
        data class Changed(val mode: String, val host: String?) : Outcome()
        object NoPermission : Outcome()
        object Disabled : Outcome()
        data class Error(val message: String) : Outcome()
    }

    fun hasWritePermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun readMode(context: Context): String? =
        try {
            Settings.Global.getString(context.contentResolver, KEY_MODE)
        } catch (e: Exception) {
            null
        }

    fun readSpecifier(context: Context): String? =
        try {
            Settings.Global.getString(context.contentResolver, KEY_SPECIFIER)
        } catch (e: Exception) {
            null
        }

    /** Default data subscription ID, falling back to Settings.Global "multi_sim_data_call". */
    fun currentDataSubId(context: Context): Int {
        val official = try {
            SubscriptionManager.getDefaultDataSubscriptionId()
        } catch (e: Exception) {
            SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        if (official != SubscriptionManager.INVALID_SUBSCRIPTION_ID && official >= 0) return official
        return try {
            Settings.Global.getInt(context.contentResolver, KEY_MULTI_SIM_DATA, -1)
        } catch (e: Exception) {
            -1
        }
    }

    /**
     * Inspects every network separately instead of only activeNetwork, so a VPN
     * (whose active network only shows TRANSPORT_VPN) cannot cause a wrong decision.
     */
    @Suppress("DEPRECATION")
    fun readNetState(context: Context): NetState {
        val cm = context.getSystemService(ConnectivityManager::class.java)
            ?: return NetState(wifi = false, cellular = false)
        var wifi = false
        var cellular = false
        try {
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                ) cellular = true
            }
        } catch (e: Exception) {
            // Treat as "no network" → safe fallback to opportunistic.
        }
        return NetState(wifi, cellular)
    }

    /**
     * Evaluates the truth table and writes settings only when they differ.
     * @param force run even if the master switch is off (manual "run once").
     */
    fun evaluateAndApply(context: Context, force: Boolean = false): Outcome {
        val prefs = Prefs(context)
        if (!force && !prefs.masterEnabled) return Outcome.Disabled
        if (!hasWritePermission(context)) return Outcome.NoPermission

        val net = readNetState(context)
        val dataSub = currentDataSubId(context)
        val target = prefs.targetSubId
        val host = prefs.dotHost.trim()

        val useHostname = !net.wifi &&
            net.cellular &&
            target != SubscriptionManager.INVALID_SUBSCRIPTION_ID &&
            dataSub == target &&
            isValidHostname(host)

        val cr = context.contentResolver
        return try {
            val curMode = readMode(context)
            val curSpec = readSpecifier(context)
            if (useHostname) {
                if (curMode == MODE_HOSTNAME && curSpec == host) {
                    Outcome.Unchanged(MODE_HOSTNAME)
                } else {
                    if (curSpec != host) Settings.Global.putString(cr, KEY_SPECIFIER, host)
                    if (curMode != MODE_HOSTNAME) Settings.Global.putString(cr, KEY_MODE, MODE_HOSTNAME)
                    Outcome.Changed(MODE_HOSTNAME, host)
                }
            } else {
                if (curMode == MODE_OPPORTUNISTIC) {
                    Outcome.Unchanged(MODE_OPPORTUNISTIC)
                } else {
                    Settings.Global.putString(cr, KEY_MODE, MODE_OPPORTUNISTIC)
                    Outcome.Changed(MODE_OPPORTUNISTIC, null)
                }
            }
        } catch (e: SecurityException) {
            Outcome.NoPermission
        } catch (e: Exception) {
            Outcome.Error(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        }
    }

    /** Pure DoT hostname check: no scheme, no spaces, no slashes, valid DNS labels. */
    fun isValidHostname(input: String): Boolean {
        val s = input.trim()
        if (s.isEmpty() || s.length > 253) return false
        if (s.contains("://") || s.any { it.isWhitespace() } || s.contains('/') || s.contains('\\')) return false
        return HOST_REGEX.matches(s)
    }

    private val HOST_REGEX =
        Regex("^(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$")

    fun describeOutcome(context: Context, outcome: Outcome): String = when (outcome) {
        is Outcome.Unchanged -> "无需改动（${modeLabel(context, outcome.mode)}）"
        is Outcome.Changed ->
            if (outcome.host != null) "已切换为 ${modeLabel(context, outcome.mode)}：${outcome.host}"
            else "已切换为 ${modeLabel(context, outcome.mode)}"
        Outcome.NoPermission -> "失败：未授权 WRITE_SECURE_SETTINGS"
        Outcome.Disabled -> "主开关未开启，跳过"
        is Outcome.Error -> "失败：${outcome.message}"
    }

    fun modeLabel(context: Context, mode: String?): String = when (mode) {
        MODE_OFF -> context.getString(R.string.mode_off)
        MODE_OPPORTUNISTIC -> context.getString(R.string.mode_opportunistic)
        MODE_HOSTNAME -> context.getString(R.string.mode_hostname)
        null -> context.getString(R.string.unknown)
        else -> mode
    }
}
