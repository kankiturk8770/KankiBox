package app.kankibox.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.app.graph
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.DelayResult
import app.kankibox.core.GroupInfo
import app.kankibox.core.LogEntry
import app.kankibox.core.ServiceCheck
import app.kankibox.core.Traffic
import app.kankibox.core.resubscribing
import app.kankibox.importer.ImportException
import app.kankibox.importer.ShareText
import app.kankibox.importer.SubscriptionFetcher
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.activeProfile
import app.kankibox.store.choice
import app.kankibox.vpn.VpnControl
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

/** The exit address a server gives, from Cloudflare's trace: IP and two-letter country. */
data class ExitInfo(val ip: String, val country: String)

/** The connection test of the running VPN, as v2rayNG's "tap to check connection". */
sealed interface ConnectionCheck {
    data object Running : ConnectionCheck

    /** [exit] is null when the exit address could not be read; the connection still answered. */
    data class Passed(val delayMs: Int, val exit: ExitInfo?) : ConnectionCheck

    data class Failed(val timeout: Boolean) : ConnectionCheck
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
    /** Long actions in progress ("import", "refresh:<id>", "geo:<type>", "test", "check", "export", "services"), for spinners and disabled buttons. */
    val busy: StateFlow<Set<String>> = busyFlags.asStateFlow()

    val traffic: StateFlow<Traffic?> = vpn.map { it is VpnState.Connected }
        .flatMapLatest { up -> if (up) graph.core.watchTraffic().resubscribing("traffic") else emptyFlow() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    private val checkResult = MutableStateFlow<ConnectionCheck?>(null)
    val check: StateFlow<ConnectionCheck?> = checkResult.asStateFlow()
    private var checkJob: Job? = null

    /** The running profile's groups, live while connected and while a screen shows them. */
    val liveGroups: StateFlow<Map<String, GroupInfo>> = vpn.map { it is VpnState.Connected }.distinctUntilChanged()
        .flatMapLatest { up -> if (up) graph.core.watchGroups().resubscribing("groups") else flowOf(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyMap())

    private val serviceResults = MutableStateFlow<Map<String, ServiceCheck>>(emptyMap())
    /** The last service check through the connection, by service name. */
    val services: StateFlow<Map<String, ServiceCheck>> = serviceResults.asStateFlow()

    private val logLines = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = logLines.asStateFlow()
    val logsPaused = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            graph.store.ensureLoaded()
            graph.store.loadProblem?.let(::say)
            refreshDueSubscriptions()
        }
        viewModelScope.launch {
            // Each new connection is checked once, so the home screen says at once whether it works.
            vpn.map { it is VpnState.Connected }.distinctUntilChanged().collect { up ->
                checkJob?.cancel()
                checkResult.value = null
                serviceResults.value = emptyMap()
                if (up) checkConnection()
            }
        }
        viewModelScope.launch {
            // Another server means another answer: the old one is cleared, not shown as current.
            state.map { it.choice() }.distinctUntilChanged().drop(1).collect {
                if (checkResult.value !is ConnectionCheck.Running) checkResult.value = null
                if ("services" !in busy.value) serviceResults.value = emptyMap()
            }
        }
    }

    /** Collects core logs while the logs screen is open. */
    suspend fun followLogs() {
        try {
            graph.core.ensureReady()
        } catch (error: CoreCallException) {
            return say(error.message)
        } catch (error: CoreUnavailableException) {
            return say(text(R.string.error_core))
        }
        graph.core.watchLogs(state.value.settings.logLevel).resubscribing("logs").collect { entry ->
            if (!logsPaused.value) logLines.update { (it + entry).takeLast(MAX_LOGS) }
        }
    }

    fun clearLogs() {
        logLines.value = emptyList()
    }

    // Connection

    /** Starts the VPN; the activity has already obtained the VPN permission. */
    fun connect() {
        VpnControl.start(getApplication())
    }

    fun permissionDenied() = say(text(R.string.error_permission))

    /**
     * A server link opened from a browser or another app (`vless://…`), or
     * `kankibox://install-sub?url=<https link>&name=<name>` / `kankibox://import?data=<link>` from a panel.
     */
    fun importDeepLink(uri: Uri) {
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

    /** Selects [node]; in a Clash profile that no select group leads to it, says where to pick it instead. */
    fun select(node: Node) = launchSaving {
        graph.library.select(node.id)
        val now = state.value
        if (now.activeProfile()?.id == node.group && now.choice().node?.id != node.id) say(text(R.string.profile_no_route))
    }

    fun setAutoSelect(on: Boolean) = launchSaving { graph.library.updateSettings { it.copy(autoSelect = on) } }

    /** Picks [member] in [group] of a Clash profile; that profile runs from then on. */
    fun pick(subscriptionId: String, group: String, member: String) = launchSaving { graph.library.pick(subscriptionId, group, member) }

    fun setUseProfile(id: String, on: Boolean) = launchSaving { graph.library.setUseProfile(id, on) }

    /** The group traffic takes by default in the running profile: what the connection test reaches. */
    private val mainGroup: String get() = graph.controller.current?.main ?: RuntimeProfile.PROXY

    /** Checks which everyday services (ChatGPT, YouTube, …) answer through the running connection. */
    fun checkServices() {
        if (vpn.value !is VpnState.Connected) return
        action("services") {
            serviceResults.value = emptyMap()
            val found = graph.core.probeServices(mainGroup, SERVICES, SERVICE_TIMEOUT_MS)
            serviceResults.value = found.associateBy(ServiceCheck::name)
        }
    }

    /**
     * Tests the running connection the way traffic takes it: a real delay test of the main group
     * (its current server) and, at the same time, the exit address and country.
     */
    fun checkConnection() {
        if (vpn.value !is VpnState.Connected || checkJob?.isActive == true) return
        checkJob = start("check") { runCheck() }
    }

    private suspend fun runCheck() {
        checkResult.value = ConnectionCheck.Running
        try {
            val settings = state.value.settings
            val (delay, exit) = coroutineScope {
                val exit = async { exitAddress() }
                graph.core.delayTest(mainGroup, settings.testUrl, settings.delayTimeoutMs.toLong()) to exit.await()
            }
            checkResult.value = if (delay.value > 0) {
                ConnectionCheck.Passed(delay.value, exit)
            } else {
                ConnectionCheck.Failed(timeout = delay.value == DelayResult.TIMEOUT)
            }
        } finally {
            if (checkResult.value is ConnectionCheck.Running) checkResult.value = null
        }
    }

    /** The exit address through the main group; null (logged) when no trace answered, which the delay still tells apart. */
    private suspend fun exitAddress(): ExitInfo? {
        val body = try {
            graph.core.probeOutboundIp(mainGroup, listOf(TRACE_URL), PROBE_TIMEOUT_MS)
        } catch (error: CoreCallException) {
            Result.failure(error)
        }
        return body.fold(
            onSuccess = { trace -> parseTrace(trace).also { if (it == null) Log.w("KankiBox", "ui: exit trace had no address") } },
            onFailure = { Log.w("KankiBox", "ui: exit address: ${it.message}"); null },
        )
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
        val resolver = getApplication<Application>().contentResolver
        val (text, name) = withContext(Dispatchers.IO) {
            val text = resolver.openInputStream(uri)?.use(ShareText::readCapped) ?: throw ImportException(text(R.string.error_file))
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            text to name?.substringBeforeLast('.')?.trim()?.take(MAX_NAME).orEmpty()
        }
        importTextNow(text, name)
    }

    /** A Clash profile with its own groups keeps them, as a profile of its own; anything else adds servers. */
    private suspend fun importTextNow(text: String, name: String = "") {
        val result = graph.importer.import(text, name)
        val profile = result.profile
        if (profile != null) {
            graph.library.addProfile(name.ifEmpty { text(R.string.profile_default_name) }, result.proxies, profile)
        } else {
            graph.library.addNodes(result.proxies)
        }
        say(
            if (result.skipped.isEmpty()) plural(R.plurals.imported_servers, result.proxies.size)
            else plural(R.plurals.imported_servers_skipped, result.proxies.size, result.skipped.size),
        )
    }

    fun rename(node: Node, name: String) = launchSaving {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isNotEmpty()) graph.library.updateNode(node.id, clean, node.proxy)
    }

    fun delete(ids: Set<String>) = launchSaving { graph.library.deleteNodes(ids) }

    /** Removes every server whose last test failed or timed out (v2rayNG's "remove invalid"). */
    fun deleteDead() = launchSaving {
        val dead = delays.value.filterValues { it == Delay.Timeout || it == Delay.Failed }.keys
        graph.library.deleteNodes(dead)
        say(plural(R.plurals.deleted_dead, dead.size))
    }

    fun deleteDuplicates() = launchSaving {
        say(plural(R.plurals.deleted_duplicates, graph.library.deleteDuplicates()))
    }

    /** Copies the share links of [ids] to the clipboard, one per line (v2rayNG's "export to clipboard"). */
    fun copyLinks(ids: Set<String>) = action("export") {
        val links = linksOf(state.value.nodes.filter { it.id in ids })
        if (links.isEmpty()) return@action say(text(R.string.error_no_links))
        Clipboard.copy(getApplication(), links.joinToString("\n"))
        say(plural(R.plurals.copied_links, links.size))
    }

    /** The link to share [node] with: the one it was imported from, or the core's encoding of it; null when it has none. */
    suspend fun linkOf(node: Node): String? = try {
        linksOf(listOf(node)).firstOrNull()
    } catch (error: CoreCallException) {
        Log.w("KankiBox", "ui: no share link: ${error.message}")
        null
    } catch (error: CoreUnavailableException) {
        Log.w("KankiBox", "ui: no share link: core unavailable")
        null
    }

    private suspend fun linksOf(nodes: List<Node>): List<String> {
        val missing = nodes.filter { it.link == null }
        val encoded = if (missing.isEmpty()) {
            emptyMap()
        } else {
            val named = missing.map { JsonObject(it.proxy + ("name" to JsonPrimitive(it.name))) }
            missing.map(Node::id).zip(graph.core.encodeLinks(named)).toMap()
        }
        return nodes.mapNotNull { node -> (node.link ?: encoded[node.id])?.takeIf(String::isNotBlank) }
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
        // A profile from a file has no link: only its name changes.
        val local = state.value.subscriptions.firstOrNull { it.id == id }?.isLocal == true
        if (local) return@launchSaving graph.library.editSubscription(id, name, "", 0)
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

    /** Ad blocking matches GeoSite's ad list: turning it on downloads the database first when it is missing. */
    fun setBlockAds(on: Boolean) = action("geo:$GEOSITE") {
        if (on && !geoFiles().geosite) graph.core.updateGeo(GEOSITE)
        graph.library.updateSettings { it.copy(blockAds = on) }
    }

    fun updateGeo(type: String) = action("geo:$type") {
        graph.core.updateGeo(type)
        say(text(R.string.geo_updated))
    }

    fun geoFiles() = graph.controller.geoFiles()

    // Plumbing

    private fun launchSaving(block: suspend () -> Unit) = action(null, block)

    private fun action(flag: String?, block: suspend () -> Unit) {
        start(flag, block)
    }

    /**
     * Runs [block] with [flag] marked busy; every expected failure becomes a message, nothing is
     * swallowed. Returns its job, or null when [flag] is already running.
     */
    private fun start(flag: String?, block: suspend () -> Unit): Job? {
        if (flag != null && flag in busyFlags.value) return null
        return viewModelScope.launch {
            if (flag != null) busyFlags.update { it + flag }
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: ImportException) {
                say(error.message.orEmpty())
            } catch (error: CoreCallException) {
                say(error.message)
            } catch (error: CoreUnavailableException) {
                say(text(R.string.error_core))
            } catch (error: IOException) {
                say(text(R.string.error_save, error.message.orEmpty()))
            } finally {
                if (flag != null) busyFlags.update { it - flag }
            }
        }
    }

    private fun say(message: String) {
        if (messageQueue.trySend(message).isFailure) Log.w("KankiBox", "ui: message dropped")
    }

    private fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    private fun plural(id: Int, count: Int, vararg more: Any): String =
        getApplication<Application>().resources.getQuantityString(id, count, count, *more)

    companion object {
        const val DEEP_LINK_SCHEME = "kankibox"
        const val GEOIP = "MMDB"
        const val GEOSITE = "GEOSITE"
        const val TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"
        const val PROBE_TIMEOUT_MS = 8_000L
        const val MAX_LOGS = 1000
        const val MAX_NAME = 64
        private const val SERVICE_TIMEOUT_MS = 8_000L

        /** The services the check asks the core about, in the order they are shown. */
        val SERVICES = listOf("google", "youtube", "chatgpt", "gemini", "claude", "github", "netflix", "spotify", "discord", "tiktok")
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
