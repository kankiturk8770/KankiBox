package app.kankibox.vpn

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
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

        /** Servers or settings changed in the app: the running core takes the new profile. */
        data object Reapply : Command

        /** The selected server or auto-select changed: the running core switches its main group. */
        data object Select : Command

        /** [reason] is shown as a failure; null is an ordinary disconnect. */
        data class Stop(val reason: String?) : Command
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
        enqueue(if (intent?.action == VpnControl.ACTION_STOP) Command.Stop(reason = null) else Command.Start)
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        enqueue(Command.Stop(getString(R.string.error_revoked)))
    }

    private fun enqueue(command: Command) {
        if (commands.trySend(command).isFailure) Log.w(TAG, "vpn: command queue full or closed, dropped $command")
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
            Command.Start -> if (running == null) connect() else reapply()
            Command.Reapply -> if (running != null) reapply()
            Command.Select -> if (running != null) select()
            is Command.Stop -> disconnect(command.reason)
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
            running = Running(watch(state), followNetworks())
            publish(VpnState.Connected(selectedName(state).orEmpty(), SystemClock.elapsedRealtime()))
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

    /**
     * Live traffic in the notification. Servers and settings changed in the app go through the
     * command queue, so they apply without reconnecting and never interleave with a disconnect.
     */
    private fun watch(applied: AppState): Job = scope.launch {
        launch {
            graph.core.watchTraffic().resubscribing("traffic").collect { traffic ->
                notifications.show(notifications.build(graph.vpnState.value, traffic))
            }
        }
        // Compared with what the tunnel came up with, so a change made while it connected applies too.
        launch {
            graph.store.state.map(::profileInputs).distinctUntilChanged().dropWhile { it == profileInputs(applied) }
                .collect { enqueue(Command.Reapply) }
        }
        launch {
            graph.store.state.map(::selectionInputs).distinctUntilChanged().dropWhile { it == selectionInputs(applied) }
                .collect { enqueue(Command.Select) }
        }
    }

    private fun profileInputs(state: AppState) = state.nodes to state.settings.copy(selectedNodeId = null, autoSelect = false)

    private fun selectionInputs(state: AppState) = state.settings.selectedNodeId to state.settings.autoSelect

    /** Each runs the latest state, so a command queued behind newer changes applies those too. */
    private suspend fun reapply() {
        val state = graph.store.state.value
        // With no server left the profile would send everything direct while the app shows a VPN.
        if (state.nodes.isEmpty()) return disconnect(getString(R.string.error_no_servers))
        runCatchingCore("re-apply") { graph.controller.apply(state) }
        showSelected(state)
    }

    private suspend fun select() {
        val state = graph.store.state.value
        runCatchingCore("select") { graph.controller.select(state.settings.selectedNodeId, state.settings.autoSelect) }
        showSelected(state)
    }

    private fun showSelected(state: AppState) {
        val now = graph.vpnState.value
        val name = selectedName(state)
        if (now is VpnState.Connected && name != null) publish(now.copy(node = name))
    }

    /**
     * Wi-Fi ↔ mobile: the tunnel stays up; the core learns the new path and its DNS. Followed is
     * the best network that is not a VPN: from Android 9 the app's own default network is this
     * VPN, whose DNS is the core itself and which never changes when Wi-Fi does.
     */
    private fun followNetworks(): ConnectivityManager.NetworkCallback {
        val callback = object : ConnectivityManager.NetworkCallback() {
            // Read and written only on the main thread, where every callback runs.
            private var last: Network? = null

            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                setUnderlyingNetworks(arrayOf(network))
                // The first network is the one the tunnel came up on: nothing to reset yet.
                val changed = last != null && network != last
                last = network
                val dns = link.dnsServers.mapNotNull { it.hostAddress }.map { if (':' in it) "[$it]:53" else "$it:53" }
                scope.launch { runCatchingCore("network update") { graph.core.networkChanged(dns, changed) } }
            }

            override fun onLost(network: Network) {
                if (network == last) setUnderlyingNetworks(null)
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val main = Handler(Looper.getMainLooper())
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> connectivity.registerBestMatchingNetworkCallback(request, callback, main)
            // Satisfied by the network already up; never brings up another.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> connectivity.requestNetwork(request, callback, main)
            // Before Android 9 the default network is the system's, not this VPN.
            else -> connectivity.registerDefaultNetworkCallback(callback, main)
        }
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

    /** The server the core runs, as the profile picks it; null with no servers. */
    private fun selectedName(state: AppState): String? {
        val settings = state.settings
        if (settings.autoSelect && state.nodes.size > 1) return getString(R.string.auto_select)
        return (state.nodes.firstOrNull { it.id == settings.selectedNodeId } ?: state.nodes.firstOrNull())?.name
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
