package app.kankibox.vpn

import android.content.Context
import android.content.Intent

/** The only ways into the VPN service: every caller (UI, tile, notification) goes through here. */
object VpnControl {
    const val ACTION_START = "app.kankibox.vpn.START"
    const val ACTION_STOP = "app.kankibox.vpn.STOP"

    /** Starts or, when already up, re-applies the current servers and settings. The VPN permission must be granted. */
    fun start(context: Context) {
        context.startForegroundService(Intent(context, KankiVpnService::class.java).setAction(ACTION_START))
    }

    /** Also a foreground start: a stop may reach a service the system has not started yet. */
    fun stop(context: Context) {
        context.startForegroundService(stopIntent(context))
    }

    fun stopIntent(context: Context): Intent = Intent(context, KankiVpnService::class.java).setAction(ACTION_STOP)
}
