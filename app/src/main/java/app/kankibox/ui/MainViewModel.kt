package app.kankibox.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.app.Diagnostics
import app.kankibox.app.describeDevice
import app.kankibox.app.toDelay
import app.kankibox.app.graph
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.DelayResult
import app.kankibox.core.GroupInfo
import app.kankibox.core.ServiceCheck
import app.kankibox.core.Traffic
import app.kankibox.core.resubscribing
import app.kankibox.importer.ImportException
import app.kankibox.importer.Imported
import app.kankibox.importer.LinkGaps
import app.kankibox.importer.ShareText
import app.kankibox.importer.SubscriptionFetcher
import app.kankibox.model.CoreOptions
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.profile.CoreOverride
import app.kankibox.profile.OverrideException
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.activeProfile
import app.kankibox.store.choice
import app.kankibox.ui.screens.copySensitive
import app.kankibox.util.AppLog
import app.kankibox.util.LogFile
import app.kankibox.vpn.VpnControl
import app.kankibox.vpn.VpnState
import java.io.IOException
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Where a server's traffic leaves, from Cloudflare's trace: the two-letter country (the address is never shown). */
data class ExitInfo(val country: String)

/** A connection test through the tunnel: where traffic leaves and its real delay (v2rayNG's "tap to check"). */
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
    val testedAt = graph.delays.testedAt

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

    private val link = MutableStateFlow<Delay?>(null)
    /**
     * The running connection's delay. It is tested through the main group every [LIVE_MS] only
     * while connected and while a screen watches it, backing off on failures; one small request
     * on the core's own connection, so the tunnel's traffic is never held up.
     */
    val connectionDelay: StateFlow<Delay?> = link.asStateFlow()

    /** The running profile's groups, live while connected and while a screen shows them. */
    val liveGroups: StateFlow<Map<String, GroupInfo>> = vpn.map { it is VpnState.Connected }.distinctUntilChanged()
        .flatMapLatest { up -> if (up) graph.core.watchGroups().resubscribing("groups") else flowOf(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyMap())

    private val serviceResults = MutableStateFlow<Map<String, ServiceCheck>>(emptyMap())
    /** The last service check through the connection, by service name. */
    val services: StateFlow<Map<String, ServiceCheck>> = serviceResults.asStateFlow()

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
            // A test result belongs to one server's connection; a new connection checks its exit once.
            vpn.map { (it as? VpnState.Connected)?.node }.distinctUntilChanged().collect { node ->
                exitInfo.value = null
                if ("services" !in busy.value) serviceResults.value = emptyMap()
                if (node != null) action("exit") { checkExit(quiet = true) }
            }
        }
        viewModelScope.launch {
            combine(
                vpn.map { it is VpnState.Connected }.distinctUntilChanged(),
                link.subscriptionCount.map { it > 0 }.distinctUntilChanged(),
                state.map { it.choice() }.distinctUntilChanged(),
            ) { up, watched, choice -> Triple(up, watched, choice) }
                .collectLatest { (up, watched, _) ->
                    if (!up) link.value = null
                    if (up && watched) watchDelay()
                }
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

    /**
     * Tests the running connection the way traffic takes it: a real delay test of the main group
     * (v2rayNG's delay: a request on a warm connection) and, at the same time, the exit it left from.
     */
    fun probeExit() = action("exit") { checkExit(quiet = false) }

    /** [probeExit]'s work; [quiet] keeps the automatic check after connecting from showing messages. */
    private suspend fun checkExit(quiet: Boolean) {
        if (vpn.value !is VpnState.Connected) return
        exitInfo.value = null
        val settings = state.value.settings
        val (delay, trace) = coroutineScope {
            val trace = async { graph.core.probeOutboundIp(mainGroup, listOf(TRACE_URL), PROBE_TIMEOUT_MS) }
            graph.core.delayTest(mainGroup, settings.testUrl, settings.delayTimeoutMs.toLong()) to trace.await()
        }
        link.value = delay.toDelay()
        if (delay.value <= 0) {
            val why = text(if (delay.value == DelayResult.TIMEOUT) R.string.delay_timeout else R.string.delay_failed)
            AppLog.w("ui: connection test through $mainGroup: $why")
            if (!quiet) say(text(R.string.connection_failed, why))
            return
        }
        trace.fold(
            onSuccess = { body ->
                val exit = parseTrace(body)
                if (exit == null) {
                    AppLog.w("ui: connection test answered without an exit address")
                    if (!quiet) say(text(R.string.exit_unknown))
                    return@fold
                }
                AppLog.i("ui: connection test ok in ${delay.value} ms, exit country ${exit.country.ifEmpty { "unknown" }}")
                exitInfo.value = ExitCheck(exit, delay.value.toLong())
            },
            onFailure = { error ->
                AppLog.w("ui: connection test: exit address", error)
                if (!quiet) say(text(R.string.exit_failed, error.message.orEmpty()))
            },
        )
    }

    /**
     * Tests the connection's delay until cancelled: every [LIVE_MS] while it answers, then less and
     * less often (up to [LIVE_MAX_MS]) while it does not, with jitter so tests never line up. Only
     * a change between answering and not is logged.
     */
    private suspend fun watchDelay() {
        var wait = LIVE_MS
        var answering = true
        while (true) {
            val settings = state.value.settings
            val result = try {
                graph.core.delayTest(mainGroup, settings.testUrl, settings.delayTimeoutMs.toLong()).toDelay()
            } catch (error: CoreCallException) {
                if (answering) AppLog.w("ui: live delay test failed in the core", error)
                Delay.Failed
            } catch (error: CoreUnavailableException) {
                if (answering) AppLog.w("ui: live delay test: the core is not running", error)
                Delay.Failed
            }
            link.value = result
            val ok = result is Delay.Ms
            if (answering && !ok) AppLog.w("ui: live delay through $mainGroup: no answer, testing less often")
            if (!answering && ok) AppLog.i("ui: live delay through $mainGroup answers again")
            answering = ok
            wait = if (ok) LIVE_MS else (wait * 2).coerceAtMost(LIVE_MAX_MS)
            delay(wait + Random.nextLong(LIVE_JITTER_MS))
        }
    }

    /** Checks which everyday services (ChatGPT, YouTube, …) answer through the running connection. */
    fun checkServices() = action("services") {
        if (vpn.value !is VpnState.Connected) return@action
        serviceResults.value = emptyMap()
        val found = graph.core.probeServices(mainGroup, SERVICES, SERVICE_TIMEOUT_MS)
        AppLog.i("ui: service check: ${found.count { it.status == "available" }} of ${found.size} available")
        serviceResults.value = found.associateBy(ServiceCheck::name)
    }

    /** Tests the selected server's delay while disconnected (the status bar's tap). */
    fun testSelected() {
        val id = state.value.settings.selectedNodeId ?: return say(text(R.string.error_no_servers))
        test(setOf(id))
    }

    /**
     * The diagnostics file to send for help (`Diagnostics`), handed to [onReady] for the share sheet:
     * what the core runs and has in force, settings in counts, the log with addresses and keys hidden.
     */
    fun shareDiagnostics(onReady: (Uri) -> Unit) = action("log") {
        val capabilities = coreAnswer("capabilities") { graph.core.capabilities() }
        val general = coreAnswer("general state") { graph.core.general() }
        val text = Diagnostics.render(logHeader(), capabilities, general, state.value, AppLog.export(""))
        val uri = withContext(Dispatchers.IO) { LogFile.write(getApplication(), text) }
        onReady(uri)
    }

    /** [ask]'s answer, or why the core gave none (logged once here). */
    private suspend fun coreAnswer(what: String, ask: suspend () -> JsonObject): Result<JsonObject> = try {
        Result.success(ask())
    } catch (error: CoreCallException) {
        AppLog.w("ui: core $what unavailable", error)
        Result.failure(error)
    } catch (error: CoreUnavailableException) {
        AppLog.w("ui: core $what unavailable", error)
        Result.failure(error)
    }

    /** Device, app and core versions and the time: the first lines of a log that is sent. */
    fun logHeader(): String = "${describeDevice()}\nexported ${Instant.now()}"

    /** The log to copy: header on top, servers, keys and links hidden as in the shared file. */
    fun copyableLog(maxChars: Int): String = Diagnostics.log(AppLog.export(logHeader(), maxChars), state.value)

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
        val resolver = getApplication<Application>().contentResolver
        val text = withContext(Dispatchers.IO) {
            try {
                resolver.openInputStream(uri)?.use(ShareText::readCapped)
            } catch (error: IOException) {
                AppLog.w("ui: cannot read the opened file", error)
                null
            } catch (error: SecurityException) {
                // The app that shared the file took its permission back.
                AppLog.w("ui: no permission to read the opened file", error)
                null
            } ?: throw ImportException(text(R.string.error_file))
        }
        importTextNow(text, withContext(Dispatchers.IO) { displayName(uri) })
    }

    /** The file's name without its extension, for a Clash profile it holds; empty when the provider gives none. */
    private fun displayName(uri: Uri): String = try {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }?.substringBeforeLast('.')?.trim()?.take(MAX_NAME).orEmpty()
    } catch (error: SecurityException) {
        AppLog.w("ui: no permission to read the opened file's name", error)
        ""
    }

    private suspend fun importTextNow(text: String, name: String = "") {
        val result = graph.importer.import(text, name)
        val profile = result.profile
        val added = if (profile != null) {
            graph.library.addProfile(name.ifEmpty { text(R.string.profile_default_name) }, result.proxies, profile)
            result.proxies.size
        } else {
            graph.library.addNodes(result.proxies).size
        }
        val message = if (result.skipped.isEmpty()) plural(R.plurals.imported_servers, added)
        else plural(R.plurals.imported_servers_skipped, added, result.skipped.size, result.skipped.first())
        val repeated = result.proxies.size - added
        say(if (repeated == 0) message else message + " · " + plural(R.plurals.already_listed, repeated))
    }

    /**
     * Saves a server from the editor page: [id] null adds it. The core checks it first, so nothing
     * it cannot run is stored, and [onSaved] runs once it is. A Clash profile's server keeps its
     * own name in the proxy, which the profile's groups and rules go by; only the name shown changes.
     */
    fun saveServer(id: String?, name: String, proxy: JsonObject, onSaved: () -> Unit) = action(SAVE_SERVER) {
        val clean = name.trim().take(MAX_NAME)
        val existing = id?.let { key -> state.value.nodes.firstOrNull { it.id == key } }
        val inProfile = existing != null && state.value.subscriptions.any { it.id == existing.group && it.profile != null }
        val named = when {
            inProfile -> existing?.proxy?.get("name")?.let { JsonObject(proxy + ("name" to it)) } ?: proxy
            clean.isNotEmpty() -> JsonObject(proxy + ("name" to JsonPrimitive(clean)))
            else -> JsonObject(proxy - "name")
        }
        val prepared = graph.importer.prepare(named)
        if (existing == null) {
            if (graph.library.addNodes(listOf(Imported(prepared))).isEmpty()) return@action say(plural(R.plurals.already_listed, 1))
        } else {
            graph.library.updateNode(existing.id, clean.ifEmpty { existing.name }, prepared)
            if (prepared != existing.proxy) graph.delays.forget(setOf(existing.id))
        }
        say(text(R.string.saved))
        onSaved()
    }

    fun delete(ids: Set<String>) = launchSaving { graph.library.deleteNodes(ids) }

    /** Removes every server whose last test failed or timed out (v2rayNG's "remove invalid"). */
    fun deleteDead() = launchSaving {
        val dead = delays.value.filterValues { it == Delay.Timeout || it == Delay.Failed }.keys
        graph.library.deleteNodes(dead)
        say(plural(R.plurals.deleted_dead, dead.size))
    }

    /** Removes servers that are the same server twice (v2rayNG's "remove duplicates"). */
    fun deleteDuplicates() = launchSaving {
        say(plural(R.plurals.deleted_duplicates, graph.library.deleteDuplicates()))
    }

    /** Copies the share links of [ids] to the clipboard, one per line (v2rayNG's "export to clipboard"). */
    fun copyLinks(ids: Set<String>) = action("export") {
        val links = linksOf(state.value.nodes.filter { it.id in ids })
        if (links.isEmpty()) return@action say(text(R.string.error_no_links))
        copySensitive(getApplication(), links.joinToString("\n"))
        say(plural(R.plurals.copied_links, links.size))
    }

    /**
     * Hands [onReady] what to share [node] with: its link (the core writes one for a server that came
     * in a file), else its profile entry, so a server with no link form can still be passed on.
     */
    fun shareText(node: Node, onReady: (String) -> Unit) = action("share") { onReady(linkOf(node) ?: node.proxy.toString()) }

    /** The link to share [node] with: the one it was imported from, or the core's encoding of it; null when it has none. */
    suspend fun linkOf(node: Node): String? = try {
        linksOf(listOf(node)).firstOrNull()
    } catch (error: CoreCallException) {
        AppLog.w("ui: no share link for '${node.name}'", error)
        null
    } catch (error: CoreUnavailableException) {
        AppLog.w("ui: no share link for '${node.name}'", error)
        null
    }

    private suspend fun linksOf(nodes: List<Node>): List<String> {
        val missing = nodes.filter { it.link == null }
        val encoded = if (missing.isEmpty()) {
            emptyMap()
        } else {
            val named = missing.map { JsonObject(it.proxy + ("name" to JsonPrimitive(it.name))) }
            val links = graph.core.encodeLinks(named).zip(named) { link, proxy -> LinkGaps.shareable(proxy, link) }
            missing.map(Node::id).zip(links).toMap()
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
        state.value.subscriptions.filterNot { it.isLocal }.forEach { subscription ->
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

    /**
     * Changes the core's own options once the core has read the profile they make: a change it
     * refuses is not saved, and its reason is shown. [onSaved] runs once it is.
     */
    fun updateCoreOptions(transform: (CoreOptions) -> CoreOptions, onSaved: () -> Unit = {}) = action(CORE_OPTIONS) {
        val current = state.value
        val next = current.copy(settings = current.settings.copy(core = transform(current.settings.core)))
        val issues = graph.controller.check(next)
        if (issues.isNotEmpty()) {
            AppLog.w("ui: core options refused: ${issues.first()}")
            return@action say(text(R.string.core_refused, issues.first()))
        }
        graph.library.updateSettings { it.copy(core = transform(it.core)) }
        onSaved()
    }

    /** Saves [text] as the core option override (`CoreOverride`), checked like any other core option. */
    fun saveCoreOverride(text: String, onSaved: () -> Unit) {
        val override = try {
            CoreOverride.parse(text)
        } catch (error: OverrideException) {
            return say(error.message.orEmpty())
        }
        updateCoreOptions({ it.copy(override = override) }) {
            say(text(R.string.saved))
            onSaved()
        }
    }

    fun updateGeo(type: String) = action("geo:$type") {
        graph.core.updateGeo(type)
        // Rules name a geo database only once it is in the core's home: a running profile built
        // without it (Iran by GeoIP, the ad block) takes it now, without reconnecting.
        if (vpn.value is VpnState.Connected) graph.controller.apply(state.value)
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
        const val DEEP_LINK_SCHEME = "kankibox"
        const val SAVE_SERVER = "save-server"
        const val CORE_OPTIONS = "core-options"
        const val TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"
        const val PROBE_TIMEOUT_MS = 8_000L
        const val MAX_NAME = 64
        private const val MESSAGES = 16
        private const val STOP_MS = 5_000L
        private const val SERVICE_TIMEOUT_MS = 8_000L
        private const val LIVE_MS = 15_000L
        private const val LIVE_MAX_MS = 120_000L
        private const val LIVE_JITTER_MS = 2_000L

        /** The services the check asks the core about, in the order the page lists them. */
        val SERVICES = listOf("google", "youtube", "chatgpt", "gemini", "claude", "github", "netflix", "spotify", "discord", "tiktok")

        /** The `loc=DE` line of a Cloudflare trace; a body without its `ip=` line is no trace. */
        fun parseTrace(body: String): ExitInfo? {
            val fields = body.lineSequence().mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            if (fields["ip"].isNullOrEmpty()) return null
            return ExitInfo(fields["loc"].orEmpty())
        }
    }
}
