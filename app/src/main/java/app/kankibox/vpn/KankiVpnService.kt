package app.kankibox.vpn

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.kankibox.R
import app.kankibox.app.graph
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.NativeCore
import app.kankibox.core.TunSpec
import app.kankibox.core.resubscribing
import app.kankibox.store.AppState
import app.kankibox.store.choice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The VPN. Commands from the app, the tile, the notification and Always-on VPN go into one bounded
 * queue and run one at a time, so connect and disconnect can never interleave however fast they
 * arrive. The state it publishes in the app graph is the one source of truth for the UI.
 */
class KankiVpnService : VpnService() {
    private sealed interface Command {
        data object Start : Command

        data class Stop(val revoked: Boolean) : Command
    }

    /** What a live tunnel holds; released in [teardown]. */
    private class Running(val watchers: Job, val network: ConnectivityManager.NetworkCallback)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val commands = Channel<Command>(COMMAND_QUEUE)
    private val notifications by lazy { VpnNotifications(this) }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var running: Running? = null

    override fun onCreate() {
        super.onCreate()
        notifications.ensureChannel()
        scope.launch { for (command in commands) handle(command) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(graph.vpnState.value.takeUnless { it is VpnState.Failed } ?: VpnState.Connecting)
        // A null or SERVICE_INTERFACE action is Always-on VPN starting us.
        val command = if (intent?.action == VpnControl.ACTION_STOP) Command.Stop(revoked = false) else Command.Start
        if (commands.trySend(command).isFailure) Log.w(TAG, "vpn: command queue full, dropped $command")
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        if (commands.trySend(Command.Stop(revoked = true)).isFailure) Log.w(TAG, "vpn: command queue full, dropped revoke")
    }

    override fun onDestroy() {
        commands.close()
        val held = running
        running = null
        // The service is going away; the app scope finishes the core's teardown.
        if (held != null) graph.scope.launch { withContext(NonCancellable) { teardown(held) } }
        scope.cancel()
        super.onDestroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        scope.launch { runCatchingCore("release memory") { graph.core.releaseMemory() } }
    }

    private suspend fun handle(command: Command) {
        when (command) {
            Command.Start -> if (running == null) connect() else reapply(graph.store.state.value)
            is Command.Stop -> disconnect(if (command.revoked) getString(R.string.error_revoked) else null)
        }
    }

    private suspend fun connect() {
        publish(VpnState.Connecting)
        graph.store.ensureLoaded()
        val state = graph.store.state.value
        if (state.nodes.isEmpty()) return fail(getString(R.string.error_no_servers))
        try {
            val core = graph.core
            core.ensureReady()
            if (!NativeCore.setPlatformHost(AndroidPlatformHost(this, connectivity, packageManager))) {
                throw CoreUnavailableException("The core did not accept the platform host")
            }
            graph.controller.apply(state)
            core.startEngine()
            val tun = TunConfig.from(state.settings, packageName)
            val handle = establish(tun)
            core.startTun(TunSpec(handle, tun.mtu, tun.coreAddresses, TunConfig.CORE_DNS))
            running = Running(watch(), followNetworks())
            publish(VpnState.Connected(selectedName(state), SystemClock.elapsedRealtime()))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "vpn: connect failed", error)
            withContext(NonCancellable) { teardown(running) }
            running = null
            fail(userMessage(error))
        }
    }

    /** Opens the TUN and gives its descriptor to the core, which owns and closes it from then on. */
    private fun establish(tun: TunConfig): Long {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(tun.mtu)
            .setBlocking(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        tun.addresses.forEach { (address, prefix) -> builder.addAddress(address, prefix) }
        tun.routes.forEach { (address, prefix) -> builder.addRoute(address, prefix) }
        tun.dnsServers.forEach(builder::addDnsServer)
        tun.allowed.forEach { name -> addApp(name) { builder.addAllowedApplication(it) } }
        tun.disallowed.forEach { name -> addApp(name) { builder.addDisallowedApplication(it) } }
        val descriptor = builder.establish() ?: throw IOException(getString(R.string.error_permission))
        val fd = descriptor.detachFd()
        val handle = NativeCore.adoptFd(fd)
        if (handle == 0L) {
            android.os.ParcelFileDescriptor.adoptFd(fd).close()
            throw CoreUnavailableException("The core did not take the tunnel")
        }
        return handle
    }

    /** An app chosen for per-app routing that was uninstalled since must not stop the VPN. */
    private fun addApp(name: String, add: (String) -> Unit) {
        try {
            add(name)
        } catch (error: PackageManager.NameNotFoundException) {
            Log.i(TAG, "vpn: per-app list skips uninstalled $name")
        }
    }

    /** Live traffic in the notification; servers and settings changed in the app applied without reconnecting. */
    private fun watch(): Job = scope.launch {
        launch {
            graph.core.watchTraffic().resubscribing("traffic").collect { traffic ->
                notifications.show(notifications.build(graph.vpnState.value, traffic))
            }
        }
        launch {
            // What the profile is built from; the selection and a profile's picks change live below.
            graph.store.state.map { state ->
                Triple(state.nodes, state.settings.copy(selectedNodeId = null, autoSelect = false), state.subscriptions.map { Triple(it.id, it.profile, it.useProfile) })
            }.distinctUntilChanged().drop(1).collect { reapply(graph.store.state.value) }
        }
        launch {
            graph.store.state.map { state -> Triple(state.settings.selectedNodeId, state.settings.autoSelect, state.subscriptions.map { it.id to it.picks }) }
                .distinctUntilChanged().drop(1).collect {
                    val state = graph.store.state.value
                    runCatchingCore("select") { graph.controller.select(state) }
                    val now = graph.vpnState.value
                    if (now is VpnState.Connected) publish(now.copy(node = selectedName(state)))
                }
        }
    }

    private suspend fun reapply(state: AppState) {
        runCatchingCore("re-apply") { graph.controller.apply(state) }
        val now = graph.vpnState.value
        if (now is VpnState.Connected) publish(now.copy(node = selectedName(state)))
    }

    /** Wi-Fi ↔ mobile: the tunnel stays up; the core learns the new path and its DNS. */
    private fun followNetworks(): ConnectivityManager.NetworkCallback {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null

            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                setUnderlyingNetworks(arrayOf(network))
                val changed = network != last
                last = network
                val dns = link.dnsServers.mapNotNull { it.hostAddress }.map { if (':' in it) "[$it]:53" else "$it:53" }
                scope.launch { runCatchingCore("network update") { graph.core.networkChanged(dns, changed) } }
            }

            override fun onLost(network: Network) {
                if (network == last) setUnderlyingNetworks(null)
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        return callback
    }

    private suspend fun disconnect(reason: String?) {
        val held = running
        if (held != null) {
            publish(VpnState.Disconnecting)
            running = null
            withContext(NonCancellable) { teardown(held) }
        }
        if (reason != null) fail(reason) else publish(VpnState.Idle)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Releases everything a tunnel holds; each step runs even when an earlier one failed. */
    private suspend fun teardown(held: Running?) {
        held?.watchers?.cancel()
        held?.network?.let { callback ->
            try {
                connectivity.unregisterNetworkCallback(callback)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "vpn: network callback was not registered", error)
            }
        }
        runCatchingCore("stop tun") { graph.core.stopTun() }
        runCatchingCore("stop engine") { graph.core.stopEngine() }
        if (!NativeCore.setPlatformHost(null)) Log.w(TAG, "vpn: core refused to clear the platform host")
    }

    private fun fail(message: String) {
        publish(VpnState.Failed(message))
        stopForeground(STOP_FOREGROUND_DETACH)
        notifications.show(notifications.build(VpnState.Failed(message)))
        stopSelf()
    }

    private fun publish(state: VpnState) {
        graph.vpnState.value = state
        if (state !is VpnState.Failed && state != VpnState.Idle) notifications.show(notifications.build(state))
    }

    private fun goForeground(state: VpnState) {
        val notification = notifications.build(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(VpnNotifications.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(VpnNotifications.ID, notification)
        }
    }

    private fun selectedName(state: AppState): String {
        val choice = state.choice()
        if (choice.auto) return getString(R.string.auto_select)
        return choice.node?.name ?: choice.target ?: state.nodes.firstOrNull()?.name.orEmpty()
    }

    private fun userMessage(error: Exception): String = when (error) {
        is CoreCallException -> error.message ?: getString(R.string.error_core)
        is CoreUnavailableException -> getString(R.string.error_core)
        is IOException -> error.message ?: getString(R.string.error_core)
        is SecurityException -> getString(R.string.error_permission)
        else -> error.message ?: getString(R.string.error_core)
    }

    /** For steps whose failure must be logged but must not stop the rest (teardown, live updates). */
    private suspend fun runCatchingCore(step: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: CoreCallException) {
            Log.w(TAG, "vpn: $step failed: ${error.message}")
        } catch (error: CoreUnavailableException) {
            Log.w(TAG, "vpn: $step failed: core unavailable")
        }
    }

    private companion object {
        const val TAG = "KankiBox"
        const val COMMAND_QUEUE = 8
    }
}
