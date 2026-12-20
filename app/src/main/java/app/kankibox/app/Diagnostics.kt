package app.kankibox.app

import app.kankibox.model.CoreOptions
import app.kankibox.model.Settings
import app.kankibox.store.AppState
import app.kankibox.util.Redact
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The file sent for help: device and versions, what the core can run (`core.capabilities`), the
 * settings and servers as counts and names of options (no address, key or link), and the log with
 * [Redact.log] applied. Pure: the caller fetches the capabilities.
 */
object Diagnostics {
    private val pretty = Json { prettyPrint = true }
    private val all = Json { encodeDefaults = true }

    fun render(header: String, capabilities: Result<JsonObject>, general: Result<JsonObject>, state: AppState, logText: String): String = buildString {
        appendLine("== KankiBox diagnostics ==")
        appendLine(header)
        appendLine()
        appendLine("== Core capabilities ==")
        capabilities.fold(
            onSuccess = { appendLine(pretty.encodeToString(JsonObject.serializer(), it)) },
            onFailure = { appendLine("unavailable: ${it.message.orEmpty()}") },
        )
        appendLine()
        appendLine("== Core in force ==")
        general.fold(
            onSuccess = { state -> appendLine(GENERAL_KEYS.joinToString { key -> "$key ${state[key] ?: "-"}" }) },
            onFailure = { appendLine("unavailable: ${it.message.orEmpty()}") },
        )
        appendLine()
        appendLine("== Settings ==")
        val s = state.settings
        appendLine("routing ${s.routing}, iran direct ${s.iranDirect}, ads ${s.blockAds}, ${s.customRules.size} custom rules")
        appendLine("dns ${s.dnsMode}, ${s.remoteDns.size} remote and ${s.directDns.size} direct servers, ipv6 ${s.ipv6}, mtu ${s.mtu}, sniffing ${s.sniffing}")
        appendLine("per-app ${s.perAppMode} (${s.perAppPackages.size} apps), local proxy ${s.localProxy} (lan ${s.allowLan}), log ${s.logLevel}")
        appendLine("test url ${if (s.testUrl == Settings.DEFAULT_TEST_URL) "default" else "custom"}, timeout ${s.delayTimeoutMs} ms, auto select ${s.autoSelect}")
        val changed = changedOptions(s.core)
        appendLine("core options changed: ${changed.ifEmpty { listOf("none") }.joinToString()}")
        if (s.core.override.isNotEmpty()) appendLine("core override keys: ${s.core.override.keys.joinToString()}")
        appendLine()
        appendLine("== Servers ==")
        val types = state.nodes.groupingBy { it.type }.eachCount().entries.sortedByDescending { it.value }
        appendLine("${state.nodes.size} servers: ${types.joinToString { "${it.key} ${it.value}" }}")
        val profiles = state.subscriptions.count { it.profile != null }
        appendLine("${state.subscriptions.size} subscriptions, $profiles with a Clash profile (${state.subscriptions.count { it.activeProfile != null }} on)")
        appendLine()
        appendLine("== Log ==")
        append(log(logText, state))
    }

    /** [text] with what [Redact.log] finds hidden, and every secret [state] holds. */
    fun log(text: String, state: AppState): String = Redact.log(text, secretsOf(state))

    /** What `config.general` reports that says how the core behaves, none of it an address or credential. */
    private val GENERAL_KEYS = listOf(
        "mode", "logLevel", "ipv6", "tcpConcurrent", "unifiedDelay", "sniffing", "keepAliveIdle", "keepAliveInterval", "disableKeepAlive",
    )

    /** Keys whose values name a kind, not a secret: hiding them would hide plain words in the log. */
    private val PLAIN_KEYS = setOf(
        "name", "type", "server", "network", "cipher", "flow", "client-fingerprint", "obfs", "plugin", "mode",
        "packet-encoding", "udp-relay-mode", "congestion-controller", "ip-version",
    )

    /** Every text a saved server or subscription holds that could let someone in: keys, ids, paths, links. */
    fun secretsOf(state: AppState): Set<String> = buildSet {
        fun walk(element: JsonElement) {
            when (element) {
                is JsonObject -> element.forEach { (key, value) -> if (key !in PLAIN_KEYS) walk(value) }
                is JsonArray -> element.forEach(::walk)
                is JsonPrimitive -> if (element.isString) add(element.content)
            }
        }
        state.nodes.forEach { node ->
            walk(node.proxy)
            node.link?.let(::add)
        }
        state.subscriptions.forEach { if (it.url.isNotEmpty()) add(it.url) }
    }

    /** The core options set away from their defaults, by name only: their values can hold hosts. */
    fun changedOptions(options: CoreOptions): List<String> {
        val set = all.encodeToJsonElement(CoreOptions.serializer(), options).jsonObject
        val defaults = all.encodeToJsonElement(CoreOptions.serializer(), CoreOptions()).jsonObject
        return set.keys.filter { it != "override" && set[it] != defaults[it] }.sorted()
    }
}
