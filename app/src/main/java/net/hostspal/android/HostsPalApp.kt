package net.hostspal.android

import android.app.Application
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.update.AppUpdater
import net.hostspal.android.update.ListUpdater
import net.hostspal.android.vpn.FilterVpnService

class HostsPalApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ConfigStore.init(this)
        net.hostspal.android.vpn.Protection.loadStats(this)
        FilterVpnService.createChannel(this)
        AppUpdater.createChannel(this)
        ListUpdater.schedule(this)
        if (BuildConfig.UPDATE_CHECK) AppUpdater.schedule(this) else AppUpdater.cancel(this)
    }
}
