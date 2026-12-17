package app.kankibox.vpn

/** The one state machine of the connection; the service is its only writer. */
sealed interface VpnState {
    data object Idle : VpnState

    data object Connecting : VpnState

    /** [since] is `SystemClock.elapsedRealtime()` at connect, for the uptime counter. */
    data class Connected(val node: String, val since: Long) : VpnState

    data object Disconnecting : VpnState

    data class Failed(val message: String) : VpnState

    val busy: Boolean get() = this == Connecting || this == Disconnecting
}
