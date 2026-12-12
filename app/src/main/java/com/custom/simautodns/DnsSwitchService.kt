package com.custom.simautodns

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that listens for Wi-Fi / cellular / default-data-SIM changes and
 * re-evaluates the Private DNS setting after an 800 ms debounce.
 */
class DnsSwitchService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var pendingReason: String = ""
    private var cm: ConnectivityManager? = null
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null
    private var cellCallback: ConnectivityManager.NetworkCallback? = null
    private var subReceiver: BroadcastReceiver? = null
    private var simObserver: ContentObserver? = null
    private var started = false

    private val evaluateRunnable = Runnable { evaluate(pendingReason) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!startInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Prefs(this).masterEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            registerListeners()
        }
        schedule(intent?.getStringExtra(EXTRA_REASON) ?: "服务启动")
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(evaluateRunnable)
        unregisterListeners()
        started = false
        super.onDestroy()
    }

    private fun startInForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dns)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openApp)
            .build()
        return try {
            val type = if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            true
        } catch (e: Exception) {
            Prefs(this).addLog("前台服务", "启动失败：${e.javaClass.simpleName}")
            false
        }
    }

    private fun registerListeners() {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        cm = connectivity
        if (connectivity != null) {
            // NetworkRequest includes NET_CAPABILITY_NOT_VPN by default, so VPNs are excluded.
            wifiCallback = makeCallback("Wi-Fi").also {
                safeRegister(connectivity, NetworkCapabilities.TRANSPORT_WIFI, it)
            }
            cellCallback = makeCallback("移动数据").also {
                safeRegister(connectivity, NetworkCapabilities.TRANSPORT_CELLULAR, it)
            }
        }

        subReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                schedule("切换默认上网卡")
            }
        }.also {
            try {
                ContextCompat.registerReceiver(
                    this,
                    it,
                    IntentFilter(ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED
                )
            } catch (e: Exception) {
                // Ignore; network callbacks and the ContentObserver still cover most cases.
            }
        }

        simObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                schedule("上网卡设置变化")
            }
        }.also {
            try {
                contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(KEY_MULTI_SIM_DATA), false, it
                )
            } catch (e: Exception) {
                // Ignore.
            }
        }
    }

    private fun safeRegister(
        connectivity: ConnectivityManager,
        transport: Int,
        callback: ConnectivityManager.NetworkCallback
    ) {
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(transport)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivity.registerNetworkCallback(request, callback)
        } catch (e: Exception) {
            Prefs(this).addLog("注册监听", "失败：${e.javaClass.simpleName}")
        }
    }

    private fun makeCallback(label: String) = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = schedule("$label 已连接")
        override fun onLost(network: Network) = schedule("$label 已断开")
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            schedule("$label 状态变化")
    }

    private fun unregisterListeners() {
        val connectivity = cm
        listOfNotNull(wifiCallback, cellCallback).forEach {
            try {
                connectivity?.unregisterNetworkCallback(it)
            } catch (e: Exception) {
                // Ignore.
            }
        }
        wifiCallback = null
        cellCallback = null
        subReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // Ignore.
            }
        }
        subReceiver = null
        simObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (e: Exception) {
                // Ignore.
            }
        }
        simObserver = null
    }

    /** Debounce: restart the 800 ms timer on every event; the latest reason wins. */
    private fun schedule(reason: String) {
        handler.post {
            pendingReason = reason
            handler.removeCallbacks(evaluateRunnable)
            handler.postDelayed(evaluateRunnable, DEBOUNCE_MS)
        }
    }

    private fun evaluate(reason: String) {
        val outcome = DnsController.evaluateAndApply(this)
        // Only record real changes and failures, so the log isn't flooded by no-op events.
        when (outcome) {
            is DnsController.Outcome.Changed,
            is DnsController.Outcome.Error,
            DnsController.Outcome.NoPermission ->
                Prefs(this).addLog(reason, DnsController.describeOutcome(this, outcome))
            DnsController.Outcome.Disabled -> stopSelf()
            is DnsController.Outcome.Unchanged -> Unit
        }
    }

    companion object {
        const val CHANNEL_ID = "dns_monitor"
        const val NOTIFICATION_ID = 1001
        const val EXTRA_REASON = "reason"
        const val DEBOUNCE_MS = 800L
        const val ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED =
            "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"
        private const val KEY_MULTI_SIM_DATA = "multi_sim_data_call"

        fun start(context: Context, reason: String): Boolean =
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, DnsSwitchService::class.java).putExtra(EXTRA_REASON, reason)
                )
                true
            } catch (e: Exception) {
                Prefs(context).addLog(reason, "服务启动失败：${e.javaClass.simpleName}")
                false
            }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, DnsSwitchService::class.java))
            } catch (e: Exception) {
                // Ignore.
            }
        }
    }
}
