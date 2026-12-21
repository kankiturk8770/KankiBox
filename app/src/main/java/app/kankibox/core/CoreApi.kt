package app.kankibox.core

import app.kankibox.BuildConfig
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
data class Traffic(val up: Long = 0, val down: Long = 0, val totalUp: Long = 0, val totalDown: Long = 0)

@Serializable
data class LogEntry(val level: String, val time: Long, val text: String)

@Serializable
data class ConfigWarning(val level: String, val code: String? = null, val path: String = "", val message: String)

/** One `delay.run` or `delay.test` result: milliseconds when positive, [TIMEOUT] or [FAILED]. */
data class DelayResult(val proxy: String, val value: Int) {
    companion object {
        const val TIMEOUT = -1
        const val FAILED = -2
    }
}

/** A group of the running profile: [now] is its current member (none for load balancing). */
data class GroupInfo(val name: String, val type: String, val now: String?, val members: List<String>, val hidden: Boolean)

/** One service check: [status] is the core's (`available`, `blocked`, `unsupported-region`, …). */
data class ServiceCheck(val name: String, val status: String, val region: String)

/** The TUN as the VpnService established it. */
data class TunSpec(val handle: Long, val mtu: Int, val address: List<String>, val dns: List<String>)

/**
 * The typed methods of Concord's control API that the app uses. Every request first makes sure
 * its session has had `core.hello` and `core.init` ([ensureReady]): the core asks for both on
 * each session, and a session it closed is replaced by a new one that has had neither.
 */
class CoreApi(private val rpc: RpcClient, private val home: String, private val sdkInt: Int) {
    private val ready = Mutex()

    /** The session the handshake was done on; none yet. */
    @Volatile private var readySession = NO_SESSION

    suspend fun ensureReady() {
        readySession()
    }

    /** The number of a session that has had the handshake, doing it first when needed. */
    private suspend fun readySession(): Long {
        val open = rpc.sessionNumber()
        if (open == readySession) return open
        return ready.withLock {
            val now = rpc.sessionNumber()
            if (now != readySession) {
                rpc.call(
                    "core.hello",
                    buildJsonObject {
                        putJsonObject("protocol") { put("min", PROTOCOL); put("max", PROTOCOL) }
                        putJsonObject("client") { put("name", "KankiBox"); put("version", BuildConfig.VERSION_NAME) }
                    },
                    session = now,
                )
                rpc.call("core.init", buildJsonObject { put("home", home); put("sdkInt", sdkInt) }, session = now)
                readySession = now
            }
            now
        }
    }

    private suspend fun call(method: String, params: JsonObject? = null, timeoutMs: Long = RpcClient.DEFAULT_TIMEOUT_MS): JsonElement =
        rpc.call(method, params, timeoutMs, session = readySession())

    private fun stream(method: String, params: JsonObject? = null, onSubscribed: (suspend () -> Unit)? = null): Flow<JsonElement> = flow {
        emitAll(rpc.stream(method, params, session = readySession(), onSubscribed = onSubscribed))
    }

    /** Applies the profile at the absolute [path] (a file in the home directory), selecting [selection]. */
    /**
     * Applies the profile at [path], which gives only `proxies`, `proxy-groups`, `sub-rules` and
     * `rules`, with every other key (DNS, mode, delay semantics, listeners…) from [overlay].
     */
    suspend fun applyConfig(
        path: String,
        overlay: JsonObject,
        selection: Map<String, String>,
        testUrl: String,
        delayTimeoutMs: Long,
    ): List<ConfigWarning> {
        val result = call(
            "config.apply",
            buildJsonObject {
                putJsonObject("profile") { put("path", path) }
                put("overlay", overlay)
                putJsonObject("selection") { selection.forEach { (group, proxy) -> put(group, proxy) } }
                putJsonObject("options") {
                    put("testUrl", testUrl)
                    put("delayTestTimeout", delayTimeoutMs)
                }
            },
            timeoutMs = APPLY_TIMEOUT_MS,
        )
        return result.jsonObject["warnings"]?.jsonArray.orEmpty().map { CoreJson.decodeFromJsonElement(it) }
    }

    suspend fun startEngine() {
        call("engine.start")
    }

    suspend fun stopEngine() {
        call("engine.stop")
    }

    suspend fun startTun(spec: TunSpec) {
        call(
            "tun.start",
            buildJsonObject {
                putJsonObject("source") { put("kind", "inherited"); put("handle", spec.handle) }
                put("mtu", spec.mtu)
                putJsonArray("address") { spec.address.forEach { add(JsonPrimitive(it)) } }
                putJsonArray("dns") { spec.dns.forEach { add(JsonPrimitive(it)) } }
            },
        )
    }

    suspend fun stopTun() {
        call("tun.stop")
    }

    suspend fun select(group: String, proxy: String) {
        call("proxy.select", buildJsonObject { put("group", group); put("proxy", proxy) })
    }

    /** Decodes share links, one result per line: the proxies it holds (one for a link, none where it is no link). */
    suspend fun decodeLinks(lines: List<String>): List<List<JsonObject>> {
        val result = call("convert.decodeLinks", buildJsonObject {
            put("lines", JsonArray(lines.map(::JsonPrimitive)))
        })
        return result.jsonObject["results"]?.jsonArray.orEmpty().map { entry ->
            entry.jsonArray.filterIsInstance<JsonObject>()
        }
    }

    /**
     * Reads the Clash profile saved at [path] as the core reads it: `proxies`, `proxy-groups`,
     * `rules`, `sub-rules` and the providers, with anchors and merge keys resolved.
     */
    suspend fun readConfig(path: String): JsonObject {
        val result = call("config.read", buildJsonObject { putJsonObject("profile") { put("path", path) } })
        return result.jsonObject["config"] as? JsonObject ?: throw CoreCallException("config.read", 0, "data", "no config in the answer")
    }

    /** What this core build runs: protocols, transports, rule types, plugins, features (`core.capabilities`). */
    suspend fun capabilities(): JsonObject = call("core.capabilities").jsonObject

    /** What the core has in force from the applied profile (`config.general`): mode, delay semantics, keep-alive… */
    suspend fun general(): JsonObject = call("config.general").jsonObject

    /** Share links of [proxies], one per proxy in order; empty where the core has no link form for it. */
    suspend fun encodeLinks(proxies: List<JsonObject>): List<String> {
        val result = call("convert.encodeLinks", buildJsonObject { put("proxies", JsonArray(proxies)) })
        return result.jsonObject["links"]?.jsonArray.orEmpty().map { it.jsonPrimitive.contentOrNull.orEmpty() }
    }

    /** Checks [proxies] as the engine will parse them; returns why it cannot run each one it cannot, by index. */
    suspend fun validateProxies(proxies: List<JsonObject>): Map<Int, String> {
        if (proxies.isEmpty()) return emptyMap()
        val result = call("validate.proxies", buildJsonObject { put("proxies", JsonArray(proxies)) })
        return result.jsonObject["issues"]?.jsonArray.orEmpty().mapNotNull { issue ->
            val entry = issue as? JsonObject ?: return@mapNotNull null
            val index = entry["index"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val message = entry["message"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            index to message
        }.toMap()
    }

    suspend fun validate(path: String): List<String> {
        val result = call("config.validate", buildJsonObject { putJsonObject("profile") { put("path", path) } })
        return result.jsonObject["issues"]?.jsonArray.orEmpty().mapNotNull {
            it.jsonObject["message"]?.jsonPrimitive?.contentOrNull
        }
    }

    /** Tests every proxy in [proxies] at once (bounded by [concurrency]); emits each result. */
    fun delayRun(proxies: List<String>, url: String, timeoutMs: Long, concurrency: Int): Flow<DelayResult> =
        stream(
            "delay.run",
            buildJsonObject {
                put("proxies", buildJsonArray { proxies.forEach { add(JsonPrimitive(it)) } })
                put("url", url)
                put("timeout", timeoutMs)
                put("concurrency", concurrency)
            },
        ).transformWhile { event ->
            // The core sends no end-of-stream mark: `done` is the last event of a run.
            val body = event as? JsonObject ?: return@transformWhile true
            when (body["type"]?.jsonPrimitive?.contentOrNull) {
                "done" -> false
                "result" -> {
                    val name = body["name"]?.jsonPrimitive?.contentOrNull
                    val value = body["value"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    if (name != null && value != null) emit(DelayResult(name, value))
                    true
                }
                else -> true
            }
        }

    /** One delay test of [proxy]: a server, or a group as traffic reaches it (its current pick). */
    suspend fun delayTest(proxy: String, url: String, timeoutMs: Long): DelayResult {
        val result = call(
            "delay.test",
            buildJsonObject {
                put("proxy", proxy)
                put("url", url)
                put("timeout", timeoutMs)
            },
            timeoutMs = timeoutMs + RPC_SLACK_MS,
        ).jsonObject
        return DelayResult(proxy, result["value"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: DelayResult.FAILED)
    }

    fun watchTraffic(): Flow<Traffic> =
        stream("traffic.watch", buildJsonObject { put("intervalMs", 1000) })
            .map { CoreJson.decodeFromJsonElement<Traffic>(it) }

    fun watchLogs(level: String): Flow<LogEntry> =
        stream("log.watch", buildJsonObject { put("level", level); put("ignoreLogLevel", true) })
            .mapNotNull { it as? JsonObject }
            .map { CoreJson.decodeFromJsonElement<LogEntry>(it) }

    suspend fun networkChanged(dnsServers: List<String>?, interfaceChanged: Boolean) {
        call(
            "network.update",
            buildJsonObject {
                if (dnsServers != null) putJsonArray("dnsServers") { dnsServers.forEach { add(JsonPrimitive(it)) } }
                put("interfaceChanged", interfaceChanged)
            },
        )
    }

    /**
     * Downloads one geo database (`MMDB`, `ASN` or `GEOSITE`) and returns once it is installed.
     * `geo.update` only starts the download; its outcome comes on `events.watch`, so the watch is
     * open before the download starts and this waits for that database's final phase.
     */
    suspend fun updateGeo(type: String) {
        val outcome = try {
            withTimeout(GEO_TIMEOUT_MS) {
                stream("events.watch", onSubscribed = { startGeoUpdate(type) })
                    .mapNotNull { geoOutcome(it, type) }
                    .first()
            }
        } catch (timeout: TimeoutCancellationException) {
            throw CoreCallException("geo.update", 0, "timeout", "$type: no outcome within $GEO_TIMEOUT_MS ms")
        }
        if (outcome.isNotEmpty()) throw CoreCallException("geo.update", 0, "geo", "$type: $outcome")
    }

    /**
     * Starts the download of [type]. The core answers `conflict` only when that database is already
     * downloading (its own auto-update): that download's outcome is the one waited for, as Concord's
     * REST route does.
     */
    private suspend fun startGeoUpdate(type: String) {
        try {
            call("geo.update", buildJsonObject { put("type", type) })
        } catch (error: CoreCallException) {
            if (error.kind != CONFLICT) throw error
        }
    }

    /** For a final `resourceUpdate` of geo database [type]: "" on success, else why it failed; null for any other event. */
    private fun geoOutcome(event: JsonElement, type: String): String? {
        val body = event as? JsonObject ?: return null
        val field = { key: String -> body[key]?.jsonPrimitive?.contentOrNull }
        if (field("type") != "resourceUpdate" || field("kind") != "geo" || field("name") != type) return null
        return when (field("phase")) {
            "updated", "unchanged" -> ""
            "failed" -> field("error").orEmpty().ifEmpty { "download failed" }
            else -> null
        }
    }

    /** Fetches [urls] through [proxy] and returns the first body, or why none answered. */
    suspend fun probeOutboundIp(proxy: String, urls: List<String>, timeoutMs: Long): Result<String> {
        val result = call(
            "probe.outboundIp",
            buildJsonObject {
                put("proxy", proxy)
                put("urls", JsonArray(urls.map(::JsonPrimitive)))
                put("timeout", timeoutMs)
            },
            timeoutMs = timeoutMs + RPC_SLACK_MS,
        ).jsonObject
        val error = result["error"]?.jsonPrimitive?.contentOrNull
        return if (error.isNullOrEmpty()) Result.success(result["body"]?.jsonPrimitive?.contentOrNull.orEmpty()) else Result.failure(CoreCallException("probe.outboundIp", 0, "probe", error))
    }

    /**
     * The running profile's groups, `GLOBAL` left out, kept current: the core sends the whole list
     * first, then each group again whenever its pick or members change.
     */
    fun watchGroups(): Flow<Map<String, GroupInfo>> = flow {
        val groups = mutableMapOf<String, GroupInfo>()
        stream("proxy.watch").collect { event ->
            val body = event as? JsonObject ?: return@collect
            body["removed"]?.jsonArray.orEmpty().forEach { name -> name.jsonPrimitive.contentOrNull?.let(groups::remove) }
            body["groups"]?.jsonArray.orEmpty().mapNotNull(::groupInfo).forEach { groups[it.name] = it }
            emit(groups.toMap())
        }
    }

    private fun groupInfo(entry: JsonElement): GroupInfo? {
        val group = entry as? JsonObject ?: return null
        val name = group["name"]?.jsonPrimitive?.contentOrNull ?: return null
        if (name == GLOBAL) return null
        return GroupInfo(
            name = name,
            type = group["type"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase(),
            now = group["now"]?.jsonPrimitive?.contentOrNull,
            members = (group["all"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull },
            hidden = group["hidden"]?.jsonPrimitive?.booleanOrNull == true,
        )
    }

    /** Checks which of [names] (`chatgpt`, `youtube`, …) answer through [proxy], at once. */
    suspend fun probeServices(proxy: String, names: List<String>, timeoutMs: Long): List<ServiceCheck> {
        val result = call(
            "probe.services",
            buildJsonObject {
                put("proxy", proxy)
                put("names", JsonArray(names.map(::JsonPrimitive)))
                put("timeout", timeoutMs)
            },
            timeoutMs = timeoutMs * SERVICE_BUDGET + RPC_SLACK_MS,
        ).jsonObject
        return result["items"]?.jsonArray.orEmpty().mapNotNull { entry ->
            val item = entry as? JsonObject ?: return@mapNotNull null
            val name = item["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            ServiceCheck(name, item["status"]?.jsonPrimitive?.contentOrNull.orEmpty(), item["region"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
    }

    suspend fun releaseMemory() {
        call("core.releaseMemory")
    }

    companion object {
        const val PROTOCOL = 1
        /** The Concord release `scripts/build-core.sh` pins. */
        const val CORE_VERSION = "v0.1.0+3"
        private const val APPLY_TIMEOUT_MS = 60_000L
        private const val GEO_TIMEOUT_MS = 180_000L
        private const val CONFLICT = "conflict"
        private const val RPC_SLACK_MS = 5_000L
        /** The core gives a service sweep six timeouts in all (`SWEEP_BUDGET_FACTOR`). */
        private const val SERVICE_BUDGET = 6
        const val GLOBAL = "GLOBAL"
        private const val NO_SESSION = 0L
    }
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
