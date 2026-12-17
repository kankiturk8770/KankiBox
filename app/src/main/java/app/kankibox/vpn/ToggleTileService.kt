package app.kankibox.vpn

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.kankibox.R
import app.kankibox.app.graph
import app.kankibox.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The Quick Settings tile: one tap connects or disconnects; it mirrors the service's state. */
class ToggleTileService : TileService() {
    private var watching: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        watching = CoroutineScope(Dispatchers.Main.immediate).launch { graph.vpnState.collect(::render) }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
        super.onStopListening()
    }

    override fun onClick() {
        val state = graph.vpnState.value
        when {
            state.busy -> Unit
            state is VpnState.Connected -> VpnControl.stop(this)
            VpnService.prepare(this) != null -> openApp()
            else -> VpnControl.start(this)
        }
    }

    /** The VPN permission is asked for in the app the first time. */
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setAction(MainActivity.ACTION_CONNECT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            collapseAndOpen(intent)
        }
    }

    /** The PendingIntent overload exists only from Android 14; older systems have just this one. */
    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun collapseAndOpen(intent: Intent) = startActivityAndCollapse(intent)

    private fun render(state: VpnState) {
        val tile = qsTile ?: return
        tile.state = when (state) {
            is VpnState.Connected -> Tile.STATE_ACTIVE
            VpnState.Connecting, VpnState.Disconnecting -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (state) {
                is VpnState.Connected -> state.node
                VpnState.Connecting -> getString(R.string.state_connecting)
                VpnState.Disconnecting -> getString(R.string.state_disconnecting)
                is VpnState.Failed -> getString(R.string.state_failed)
                VpnState.Idle -> getString(R.string.state_idle)
            }
        }
        tile.updateTile()
    }
}
