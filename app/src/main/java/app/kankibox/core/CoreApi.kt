package app.kankibox.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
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
data class EngineStatus(val state: String, val kind: String? = null)

@Serializable
data class ConfigWarning(val level: String, val code: String? = null, val path: String = "", val message: String)

/** One `delay.run` result: milliseconds when positive, -1 timeout, -2 failure. */
data class DelayResult(val proxy: String, val value: Int)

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
                        putJsonObject("client") { put("name", "KankiBox"); put("version", CLIENT_VERSION) }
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

    private fun stream(method: String, params: JsonObject? = null): Flow<JsonElement> = flow {
        emitAll(rpc.stream(method, params, session = readySession()))
    }

    /** Applies the profile at the absolute [path] (a file in the home directory), selecting [selection]. */
    suspend fun applyConfig(path: String, selection: Map<String, String>, testUrl: String, delayTimeoutMs: Long): List<ConfigWarning> {
        val result = call(
            "config.apply",
            buildJsonObject {
                putJsonObject("profile") { put("path", path) }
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

    /** Decodes share links, one result per line: a proxy map, or null where the line is no link. */
    suspend fun decodeLinks(lines: List<String>): List<JsonObject?> {
        val result = call("convert.decodeLinks", buildJsonObject {
            put("lines", JsonArray(lines.map(::JsonPrimitive)))
        })
        return result.jsonObject["results"]?.jsonArray.orEmpty().map { entry ->
            entry.jsonArray.firstOrNull() as? JsonObject
        }
    }

    /** Reads every proxy of a subscription body (Clash YAML, base64 or plain links) saved at the absolute [path]. */
    suspend fun convertSubscription(path: String): List<JsonObject> {
        val result = call("convert.subscription", buildJsonObject { putJsonObject("profile") { put("path", path) } })
        return result.jsonObject["proxies"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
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

    fun watchTraffic(): Flow<Traffic> =
        stream("traffic.watch", buildJsonObject { put("intervalMs", 1000) })
            .map { CoreJson.decodeFromJsonElement<Traffic>(it) }

    fun watchLogs(level: String): Flow<LogEntry> =
        stream("log.watch", buildJsonObject { put("level", level); put("ignoreLogLevel", true) })
            .mapNotNull { it as? JsonObject }
            .map { CoreJson.decodeFromJsonElement<LogEntry>(it) }

    fun watchEngine(): Flow<EngineStatus> =
        stream("engine.state").map { CoreJson.decodeFromJsonElement<EngineStatus>(it) }

    suspend fun networkChanged(dnsServers: List<String>?, interfaceChanged: Boolean) {
        call(
            "network.update",
            buildJsonObject {
                if (dnsServers != null) putJsonArray("dnsServers") { dnsServers.forEach { add(JsonPrimitive(it)) } }
                put("interfaceChanged", interfaceChanged)
            },
        )
    }

    /** Downloads one geo database: `MMDB`, `ASN` or `GEOSITE`. */
    suspend fun updateGeo(type: String) {
        call("geo.update", buildJsonObject { put("type", type) }, timeoutMs = GEO_TIMEOUT_MS)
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

    suspend fun releaseMemory() {
        call("core.releaseMemory")
    }

    companion object {
        const val PROTOCOL = 1
        const val CLIENT_VERSION = "0.1.0"
        /** The Concord release `scripts/build-core.sh` pins. */
        const val CORE_VERSION = "v0.1.0+3"
        private const val APPLY_TIMEOUT_MS = 60_000L
        private const val GEO_TIMEOUT_MS = 180_000L
        private const val RPC_SLACK_MS = 5_000L
        private const val NO_SESSION = 0L
    }
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
