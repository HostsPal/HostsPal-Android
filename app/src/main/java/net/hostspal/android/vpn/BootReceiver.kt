package net.hostspal.android.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.update.AppUpdater

/** Switches protection on after a restart of the phone and after an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        ConfigStore.init(context)
        // Only if it was on before the update
        val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
        val wasRunning = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && prefs.getBoolean(AppUpdater.PREF_RESTART, false)
        prefs.edit().remove(AppUpdater.PREF_RESTART).apply()
        if (!wasRunning && !ConfigStore.config.value.settings.startOnBoot) return
        if (!Protection.isPrepared(context)) return   // VPN permission never granted
        try {
            Protection.start(context)
        } catch (e: Exception) {
            Log.w("HostsPal", "start at boot refused", e)
        }
    }
}
