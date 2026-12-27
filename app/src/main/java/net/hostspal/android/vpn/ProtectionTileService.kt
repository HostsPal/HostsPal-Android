package net.hostspal.android.vpn

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import net.hostspal.android.R
import net.hostspal.android.ui.MainActivity

/** Quick settings tile: switches protection on and off. */
class ProtectionTileService : TileService() {

    override fun onStartListening() = refresh()

    override fun onClick() {
        val st = Protection.state.value
        when {
            st.paused -> Protection.resume(this)
            st.running -> Protection.stop(this)
            Protection.isPrepared(this) -> try {
                Protection.start(this)
            } catch (_: Exception) {
                openApp()   // Android may refuse a start from the background: let the app do it
            }
            else -> openApp()  // VPN permission missing: the app asks for it
        }
        refresh()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_START_PROTECTION, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val st = Protection.state.value
        tile.state = if (st.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                when {
                    st.paused -> R.string.tile_paused
                    st.running -> R.string.tile_on
                    else -> R.string.tile_off
                }
            )
        }
        tile.updateTile()
    }
}
