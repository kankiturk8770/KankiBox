package app.kankibox.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.kankibox.R
import app.kankibox.core.Traffic
import app.kankibox.ui.MainActivity
import app.kankibox.util.formatSpeed

/** The ongoing notification of the VPN: state, server, live speed and a Disconnect action. */
class VpnNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    fun build(state: VpnState, traffic: Traffic? = null): Notification {
        val title = when (state) {
            is VpnState.Connected -> context.getString(R.string.state_connected_to, state.node)
            VpnState.Connecting -> context.getString(R.string.state_connecting)
            VpnState.Disconnecting -> context.getString(R.string.state_disconnecting)
            is VpnState.Failed -> context.getString(R.string.state_failed)
            VpnState.Idle -> context.getString(R.string.state_idle)
        }
        val text = when {
            state is VpnState.Failed -> state.message
            traffic != null -> "↑ ${formatSpeed(traffic.up)}   ↓ ${formatSpeed(traffic.down)}"
            else -> null
        }
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(state !is VpnState.Failed)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(openApp())
            .apply {
                if (state is VpnState.Connected || state == VpnState.Connecting) {
                    addAction(Notification.Action.Builder(null, context.getString(R.string.action_disconnect), stop()).build())
                }
            }
            .build()
    }

    fun show(notification: Notification) = manager.notify(ID, notification)

    private fun openApp() = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun stop() = PendingIntent.getForegroundService(
        context, 1, VpnControl.stopIntent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL = "vpn"
        const val ID = 1
    }
}
