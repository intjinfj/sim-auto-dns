package com.custom.simautodns

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the monitor after boot / app update when the master switch is on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        try {
            if (Prefs(context).masterEnabled) {
                DnsSwitchService.start(context, if (action == Intent.ACTION_MY_PACKAGE_REPLACED) "应用更新" else "开机自启")
            }
        } catch (e: Exception) {
            // Never crash the boot broadcast.
        }
    }
}
