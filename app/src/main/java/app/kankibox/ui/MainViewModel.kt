package app.kankibox.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.kankibox.R
import app.kankibox.app.describeDevice
import app.kankibox.app.graph
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.Traffic
import app.kankibox.core.resubscribing
import app.kankibox.importer.ImportException
import app.kankibox.importer.ShareText
import app.kankibox.importer.SubscriptionFetcher
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.util.AppLog
import app.kankibox.util.LogFile
import app.kankibox.vpn.VpnControl
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant

/** The exit address a server gives, from Cloudflare's trace: IP and two-letter country. */
data class ExitInfo(val ip: String, val country: String)

/** A connection test through the tunnel: where traffic leaves and how long the request took. */
data class ExitCheck(val exit: ExitInfo, val ms: Long)

/** What another app sent to be imported; nothing is added until the user confirms it. */
sealed interface PendingImport {
    /** What the user is shown: the link, subscription URL, text or file name, shortened. */
    val preview: String

    data class Text(val text: String) : PendingImport {
        override val preview get() = text.trim().take(PREVIEW_CHARS)
    }

    data class Link(val uri: Uri) : PendingImport {
        override val preview get() = (uri.getQueryParameter("url") ?: uri.getQueryParameter("data") ?: uri.toString()).take(PREVIEW_CHARS)
    }

    data class File(val uri: Uri) : PendingImport {
        override val preview get() = (uri.lastPathSegment ?: uri.toString()).take(PREVIEW_CHARS)
    }

    private companion object {
        const val PREVIEW_CHARS = 200
    }
}

/** Screen state and every action the UI can take; each one ends in a message or a state change. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    val state = graph.store.state
    val vpn: StateFlow<VpnState> = graph.vpnState
    val delays = graph.delays.all

    private val messageQueue = Channel<String>(MESSAGES)
    val messages = messageQueue.receiveAsFlow()

    private val busyFlags = MutableStateFlow<Set<String>>(emptySet())
    /** Long actions in progress ("import", "refresh:<id>", "geo:<type>", "test"), for spinners and disabled buttons. */
    val busy: StateFlow<Set<String>> = busyFlags.asStateFlow()

    val traffic: StateFlow<Traffic?> = vpn.map { it is VpnState.Connected }
        .flatMapLatest { up -> if (up) graph.core.watchTraffic().resubscribing("traffic") else emptyFlow() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    private val exitInfo = MutableStateFlow<ExitCheck?>(null)
    val exit: StateFlow<ExitCheck?> = exitInfo.asStateFlow()

    private val pendingImport = MutableStateFlow<PendingImport?>(null)
    /** An import another app asked for, waiting for the user's yes or no. */
    val pending: StateFlow<PendingImport?> = pendingImport.asStateFlow()

    init {
        viewModelScope.launch {
            graph.store.ensureLoaded()
            graph.store.loadProblem?.let(::say)
            refreshDueSubscriptions()
        }
        viewModelScope.launch {
            // A test result belongs to one server's connection.
            vpn.map { (it as? VpnState.Connected)?.node }.distinctUntilChanged().collect { exitInfo.value = null }
        }
    }

    // Connection

    /** Starts the VPN; the activity has already obtained the VPN permission. */
    fun connect() {
        VpnControl.start(getApplication())
    }

    fun permissionDenied() = say(text(R.string.error_permission))

    /** Links, shared text and files from other apps wait here until the user confirms them. */
    fun offerImport(item: PendingImport) {
        pendingImport.value = item
    }

    fun confirmImport() {
        when (val item = pendingImport.getAndUpdate { null }) {
            is PendingImport.Text -> importText(item.text)
            is PendingImport.Link -> importDeepLink(item.uri)
            is PendingImport.File -> importFile(item.uri)
            null -> Unit
        }
    }

    fun dismissImport() {
        pendingImport.value = null
    }

    /**
     * A server link opened from a browser or another app (`vless://…`), or
     * `kankibox://install-sub?url=<https link>&name=<name>` / `kankibox://import?data=<link>` from a panel.
     */
    private fun importDeepLink(uri: Uri) {
        if (uri.scheme != DEEP_LINK_SCHEME) return importText(uri.toString())
        when (uri.host) {
            "install-sub", "install-config" -> {
                val url = uri.getQueryParameter("url") ?: return say(text(R.string.error_link))
                addSubscription(uri.getQueryParameter("name").orEmpty().take(MAX_NAME), url)
            }
            "import" -> importText(uri.getQueryParameter("data") ?: return say(text(R.string.error_link)))
            else -> say(text(R.string.error_link))
        }
    }

    fun disconnect() {
        VpnControl.stop(getApplication())
    }

    fun select(node: Node) = launchSaving { graph.library.select(node.id) }

    fun setAutoSelect(on: Boolean) = launchSaving { graph.library.updateSettings { it.copy(autoSelect = on) } }

    /** Tests the running connection: a request through the tunnel, timed, and the exit it left from. */
    fun probeExit() = action("exit") {
        if (vpn.value !is VpnState.Connected) return@action
        exitInfo.value = null
        val started = SystemClock.elapsedRealtime()
        graph.core.probeOutboundIp(PROXY_GROUP, listOf(TRACE_URL), PROBE_TIMEOUT_MS).fold(
            onSuccess = { body ->
                val exit = parseTrace(body)
                if (exit == null) {
                    AppLog.w("ui: connection test answered without an exit address")
                    return@fold say(text(R.string.exit_unknown))
                }
                val ms = SystemClock.elapsedRealtime() - started
                AppLog.i("ui: connection test ok in $ms ms, exit country ${exit.country.ifEmpty { "unknown" }}")
                exitInfo.value = ExitCheck(exit, ms)
            },
            onFailure = { error ->
                AppLog.w("ui: connection test failed", error)
                say(text(R.string.exit_failed, error.message.orEmpty()))
            },
        )
    }

    /** Tests the selected server's delay while disconnected (the status bar's tap). */
    fun testSelected() {
        val id = state.value.settings.selectedNodeId ?: return say(text(R.string.error_no_servers))
        test(setOf(id))
    }

    /** Writes the log to a file and hands its URI to [onReady], for the share sheet. */
    fun shareLogs(onReady: (Uri) -> Unit) = action("log") {
        val uri = withContext(Dispatchers.IO) { LogFile.write(getApplication(), logHeader()) }
        onReady(uri)
    }

    /** Device, app and core versions and the time: the first lines of a log that is sent. */
    fun logHeader(): String = "${describeDevice()}\nexported ${Instant.now()}"

    /** Android 13+ confirms a copy itself; older versions get a message. */
    fun copied() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) say(text(R.string.copied))
    }

    // Servers

    fun importText(raw: String) = action("import") {
        val text = raw.trim()
        if (SubscriptionFetcher.isSubscriptionUrl(text)) {
            val added = graph.subscriptions.add("", text)
            say(plural(R.plurals.imported_subscription, added))
            return@action
        }
        importTextNow(text)
    }

    fun importFile(uri: Uri) = action("import") {
        val text = withContext(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use(ShareText::readCapped)
            } catch (error: IOException) {
                AppLog.w("ui: cannot read the opened file", error)
                null
            } catch (error: SecurityException) {
                // The app that shared the file took its permission back.
                AppLog.w("ui: no permission to read the opened file", error)
                null
            } ?: throw ImportException(text(R.string.error_file))
        }
        importTextNow(text)
    }

    private suspend fun importTextNow(text: String) {
        val result = graph.importer.import(text)
        graph.library.addNodes(result.proxies)
        say(
            if (result.skipped.isEmpty()) plural(R.plurals.imported_servers, result.proxies.size)
            else plural(R.plurals.imported_servers_skipped, result.proxies.size, result.skipped.size, result.skipped.first()),
        )
    }

    fun rename(node: Node, name: String) = launchSaving {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isNotEmpty()) graph.library.updateNode(node.id, clean, node.proxy)
    }

    fun delete(ids: Set<String>) = launchSaving { graph.library.deleteNodes(ids) }

    /** Removes every server whose last test failed or timed out (v2rayNG's "remove invalid"). */
    fun deleteDead() = launchSaving {
        val dead = delays.value.filterValues { it == app.kankibox.app.Delay.Timeout || it == app.kankibox.app.Delay.Failed }.keys
        graph.library.deleteNodes(dead)
        say(plural(R.plurals.deleted_dead, dead.size))
    }

    fun test(ids: Set<String>? = null) = action("test") {
        graph.delays.test(ids)?.let(::say)
    }

    // Subscriptions

    fun addSubscription(name: String, url: String) = action("import") {
        say(plural(R.plurals.imported_subscription, graph.subscriptions.add(name, url)))
    }

    fun refresh(id: String) = action("refresh:$id") {
        say(plural(R.plurals.updated_subscription, graph.subscriptions.refresh(id)))
    }

    fun refreshAll() = action("refresh:all") {
        state.value.subscriptions.forEach { subscription ->
            try {
                graph.subscriptions.refresh(subscription.id)
            } catch (error: ImportException) {
                say("${subscription.name}: ${error.message}")
            }
        }
    }

    fun editSubscription(id: String, name: String, url: String, hours: Int) = launchSaving {
        SubscriptionFetcher.validate(url)
        graph.library.editSubscription(id, name, url, hours.coerceIn(0, SubscriptionFetcher.MAX_UPDATE_HOURS))
    }

    fun deleteSubscription(id: String) = launchSaving { graph.library.deleteSubscription(id) }

    private suspend fun refreshDueSubscriptions() {
        if (!state.value.settings.autoUpdateSubscriptions) return
        graph.subscriptions.refreshDue().forEach { (subscription, error) -> say("${subscription.name}: $error") }
    }

    // Settings

    fun updateSettings(transform: (Settings) -> Settings) = launchSaving { graph.library.updateSettings(transform) }

    fun updateGeo(type: String) = action("geo:$type") {
        graph.core.updateGeo(type)
        say(text(R.string.geo_updated))
    }

    fun geoFiles() = graph.controller.geoFiles()

    // Plumbing

    private fun launchSaving(block: suspend () -> Unit) = action(null, block)

    /** Runs [block] with [flag] marked busy; every expected failure becomes a message, nothing is swallowed. */
    private fun action(flag: String?, block: suspend () -> Unit) {
        if (flag != null && flag in busyFlags.value) return
        val name = flag?.substringBefore(':') ?: "save"
        viewModelScope.launch {
            if (flag != null) busyFlags.update { it + flag }
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: ImportException) {
                AppLog.w("ui: $name failed", error)
                say(error.message.orEmpty())
            } catch (error: CoreCallException) {
                AppLog.e("ui: $name failed in the core", error)
                say(error.message)
            } catch (error: CoreUnavailableException) {
                AppLog.e("ui: $name failed, the core is not running", error)
                say(text(R.string.error_core))
            } catch (error: IOException) {
                AppLog.e("ui: $name failed to save", error)
                say(text(R.string.error_save, error.message.orEmpty()))
            } finally {
                if (flag != null) busyFlags.update { it - flag }
            }
        }
    }

    private fun say(message: String) {
        if (messageQueue.trySend(message).isFailure) AppLog.w("ui: message dropped: $message")
    }

    private fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    private fun plural(id: Int, count: Int, vararg more: Any): String =
        getApplication<Application>().resources.getQuantityString(id, count, count, *more)

    companion object {
        const val PROXY_GROUP = "PROXY"
        const val DEEP_LINK_SCHEME = "kankibox"
        const val TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"
        const val PROBE_TIMEOUT_MS = 8_000L
        const val MAX_NAME = 64
        private const val MESSAGES = 16
        private const val STOP_MS = 5_000L

        /** `ip=1.2.3.4` and `loc=DE` lines of a Cloudflare trace. */
        fun parseTrace(body: String): ExitInfo? {
            val fields = body.lineSequence().mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            val ip = fields["ip"]?.takeIf { it.isNotEmpty() } ?: return null
            return ExitInfo(ip, fields["loc"].orEmpty())
        }
    }
}
