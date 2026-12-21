package app.kankibox.importer

import app.kankibox.core.CoreJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Xray client configs (what v2rayNG and Xray-based generators export) as Concord proxies: every
 * proxy outbound of one config, or of a JSON array of configs. Routing and DNS of the file are not
 * taken; the app's own settings apply.
 */
object XrayJson {
    fun isXray(text: String): Boolean {
        val trimmed = text.trimStart()
        return (trimmed.startsWith("{") || trimmed.startsWith("[")) && trimmed.contains("\"outbounds\"")
    }

    /** Returns the proxies and a note for each outbound that could not be taken. */
    fun parse(text: String): Pair<List<JsonObject>, List<String>> {
        val root = try {
            CoreJson.parseToJsonElement(text)
        } catch (error: SerializationException) {
            throw ImportException("JSON is malformed: ${error.message.orEmpty().take(MAX_ERROR)}")
        }
        val configs = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(root)
            else -> emptyList()
        }
        val proxies = mutableListOf<JsonObject>()
        val skipped = mutableListOf<String>()
        configs.forEach { config ->
            val remarks = config.str("remarks")
            val outbounds = (config["outbounds"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            // sing-box names an outbound's protocol `type`, where Xray writes `protocol`.
            if (outbounds.isNotEmpty() && outbounds.all { it["protocol"] == null && it["type"] != null }) {
                throw ImportException("sing-box JSON is not supported: import its share links or a Clash profile")
            }
            val usable = outbounds.filter { it.str("protocol")?.lowercase() !in NON_PROXY }
            usable.forEachIndexed { index, outbound ->
                val protocol = outbound.str("protocol")?.lowercase().orEmpty()
                val name = outbound.str("tag")?.takeUnless { it == "proxy" || it.isBlank() }
                    ?: remarks?.let { if (usable.size > 1) "$it ${index + 1}" else it }
                    ?: "$protocol ${index + 1}"
                try {
                    proxies += convert(outbound, protocol, name)
                } catch (error: ImportException) {
                    skipped += "$name: ${error.message}"
                }
            }
        }
        return proxies to skipped
    }

    private fun convert(out: JsonObject, protocol: String, name: String): JsonObject {
        val settings = out.objOf("settings") ?: JsonObject(emptyMap())
        val stream = out.objOf("streamSettings") ?: JsonObject(emptyMap())
        return when (protocol) {
            "vless" -> vless(settings, stream, name)
            "vmess" -> vmess(settings, stream, name)
            "trojan" -> trojan(settings, stream, name)
            "shadowsocks" -> shadowsocks(settings, name)
            "socks", "http" -> plain(protocol, settings, stream, name)
            "wireguard" -> wireguard(settings, name)
            "masque" -> masque(settings, stream, name)
            else -> throw ImportException("protocol '$protocol' in Xray JSON is not supported")
        }
    }

    private fun vless(settings: JsonObject, stream: JsonObject, name: String): JsonObject {
        val (server, user) = endpoint(settings, "vnext")
        val id = user?.str("id") ?: settings.str("id") ?: throw ImportException("VLESS has no id")
        return proxy("vless", name, server) {
            put("uuid", id)
            (user?.str("flow") ?: settings.str("flow"))?.takeIf { it.isNotEmpty() }?.let { put("flow", it) }
            (user?.str("encryption") ?: settings.str("encryption"))?.takeIf { it.isNotEmpty() && it != "none" }
                ?.let { put("encryption", it) }
            streamOpts(stream, sniKey = "servername")
        }
    }

    private fun vmess(settings: JsonObject, stream: JsonObject, name: String): JsonObject {
        val (server, user) = endpoint(settings, "vnext")
        val id = user?.str("id") ?: throw ImportException("VMess has no id")
        return proxy("vmess", name, server) {
            put("uuid", id)
            put("alterId", user.int("alterId") ?: 0)
            put("cipher", user.str("security")?.ifEmpty { null } ?: "auto")
            streamOpts(stream, sniKey = "servername")
        }
    }

    private fun trojan(settings: JsonObject, stream: JsonObject, name: String): JsonObject {
        val (server, entry) = endpoint(settings, "servers")
        val password = entry?.str("password") ?: settings.str("password") ?: throw ImportException("Trojan has no password")
        return proxy("trojan", name, server) {
            put("password", password)
            streamOpts(stream, sniKey = "sni", tlsDefault = true)
        }
    }

    private fun shadowsocks(settings: JsonObject, name: String): JsonObject {
        val (server, entry) = endpoint(settings, "servers")
        val source = entry ?: settings
        val method = source.str("method") ?: throw ImportException("Shadowsocks has no method")
        val password = source.str("password") ?: throw ImportException("Shadowsocks has no password")
        return proxy("ss", name, server) {
            put("cipher", method)
            put("password", password)
        }
    }

    private fun plain(protocol: String, settings: JsonObject, stream: JsonObject, name: String): JsonObject {
        val (server, entry) = endpoint(settings, "servers")
        val user = (entry?.get("users") as? JsonArray)?.firstOrNull() as? JsonObject
        return proxy(if (protocol == "socks") "socks5" else "http", name, server) {
            user?.str("user")?.let { put("username", it) }
            user?.str("pass")?.let { put("password", it) }
            if (stream.str("security") == "tls") streamOpts(stream, sniKey = "sni")
        }
    }

    private fun wireguard(settings: JsonObject, name: String): JsonObject {
        val peer = (settings["peers"] as? JsonArray)?.firstOrNull() as? JsonObject ?: throw ImportException("WireGuard has no peer")
        val endpoint = peer.str("endpoint") ?: throw ImportException("WireGuard peer has no endpoint")
        val host = endpoint.substringBeforeLast(':').trim('[', ']')
        val port = endpoint.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw ImportException("WireGuard endpoint has no valid port")
        val addresses = strings(settings["address"]).map { it.substringBefore('/') }
        val ip = addresses.firstOrNull { ':' !in it } ?: throw ImportException("WireGuard has no IPv4 address")
        return buildJsonObject {
            put("name", name)
            put("type", "wireguard")
            put("server", host)
            put("port", port)
            put("ip", ip)
            addresses.firstOrNull { ':' in it }?.let { put("ipv6", it) }
            put("private-key", settings.str("secretKey") ?: throw ImportException("WireGuard has no secretKey"))
            put("public-key", peer.str("publicKey") ?: throw ImportException("WireGuard peer has no publicKey"))
            peer.str("preSharedKey")?.let { put("pre-shared-key", it) }
            strings(peer["allowedIPs"]).takeIf { it.isNotEmpty() }?.let { ips ->
                putJsonArray("allowed-ips") { ips.forEach { add(JsonPrimitive(it)) } }
            }
            settings.int("mtu")?.let { put("mtu", it) }
            peer.int("keepAlive")?.let { put("persistent-keepalive", it) }
            (settings["reserved"] as? JsonArray)?.let { put("reserved", it) }
            put("udp", true)
        }
    }

    private fun masque(settings: JsonObject, stream: JsonObject, name: String): JsonObject {
        val warp = stream.objOf("masqueSettings")?.objOf("warp") ?: throw ImportException("MASQUE has no warp settings")
        val host = settings.str("address") ?: throw ImportException("MASQUE has no address")
        val port = settings.int("port") ?: throw ImportException("MASQUE has no port")
        val tls = stream.objOf("tlsSettings")
        val alpn = strings(tls?.get("alpn")).firstOrNull()?.lowercase() ?: "h3"
        if (alpn != "h3" && alpn != "h2") throw ImportException("MASQUE alpn must be h3 or h2, not $alpn")
        val addresses = strings(warp["address"]).map { it.substringBefore('/') }
        val dns = strings(settings["remoteDNS"])
        return buildJsonObject {
            put("name", name)
            put("type", "masque")
            put("server", host)
            put("port", port)
            put("network", alpn)
            put("private-key", warp.str("privateKey") ?: throw ImportException("MASQUE has no privateKey"))
            put("public-key", warp.str("publicKey") ?: throw ImportException("MASQUE has no publicKey"))
            addresses.firstOrNull { ':' !in it }?.let { put("ip", it) }
            addresses.firstOrNull { ':' in it }?.let { put("ipv6", it) }
            tls?.str("serverName")?.let { put("sni", it) }
            if (dns.isNotEmpty()) {
                put("remote-dns-resolve", true)
                putJsonArray("dns") { dns.forEach { add(JsonPrimitive(it)) } }
            }
            put("udp", true)
        }
    }

    /** Transport and TLS/REALITY of `streamSettings`, as Clash keys. */
    private fun JsonObjectBuilder.streamOpts(stream: JsonObject, sniKey: String, tlsDefault: Boolean = false) {
        val named = when (val raw = stream.str("network")?.lowercase() ?: "tcp") {
            "raw" -> "tcp"
            "splithttp" -> "xhttp"
            "http" -> "h2"
            else -> raw
        }
        // TCP with the HTTP header disguise is the core's `http` network (Xray's `http` is h2, above).
        val tcpHeader = (stream.objOf("rawSettings") ?: stream.objOf("tcpSettings"))?.objOf("header")
        val network = if (named == "tcp" && tcpHeader?.str("type")?.lowercase() == "http") "http" else named
        if (network !in SUPPORTED_NETWORKS) throw ImportException("transport '$network' is not supported")
        if (network != "tcp") put("network", network)
        when (network) {
            "ws", "httpupgrade" -> {
                val ws = stream.objOf(if (network == "ws") "wsSettings" else "httpupgradeSettings")
                putJsonObject("ws-opts") {
                    ws?.str("path")?.let { put("path", it) }
                    val host = ws?.str("host") ?: ws?.objOf("headers")?.str("Host")
                    host?.let { putJsonObject("headers") { put("Host", it) } }
                }
            }
            "grpc" -> putJsonObject("grpc-opts") {
                stream.objOf("grpcSettings")?.str("serviceName")?.let { put("grpc-service-name", it) }
            }
            "http" -> putJsonObject("http-opts") {
                val request = tcpHeader?.objOf("request")
                request?.str("method")?.let { put("method", it) }
                strings(request?.get("path")).takeIf { it.isNotEmpty() }?.let { paths ->
                    putJsonArray("path") { paths.forEach { add(JsonPrimitive(it)) } }
                }
                request?.objOf("headers")?.let { headers ->
                    putJsonObject("headers") {
                        headers.forEach { (key, value) ->
                            strings(value).takeIf { it.isNotEmpty() }?.let { values -> putJsonArray(key) { values.forEach { add(JsonPrimitive(it)) } } }
                        }
                    }
                }
            }
            "h2" -> putJsonObject("h2-opts") {
                val h2 = stream.objOf("httpSettings")
                h2?.str("path")?.let { put("path", it) }
                strings(h2?.get("host")).takeIf { it.isNotEmpty() }?.let { hosts ->
                    putJsonArray("host") { hosts.forEach { add(JsonPrimitive(it)) } }
                }
            }
            "xhttp" -> putJsonObject("xhttp-opts") {
                val xhttp = stream.objOf("xhttpSettings") ?: stream.objOf("splithttpSettings")
                xhttp?.str("path")?.let { put("path", it) }
                xhttp?.str("host")?.let { put("host", it) }
                xhttp?.str("mode")?.let { put("mode", it) }
                val extra = xhttp?.objOf("extra")
                extra?.str("xPaddingBytes")?.let { put("x-padding-bytes", it) }
                extra?.bool("noGRPCHeader")?.let { put("no-grpc-header", it) }
                extra?.str("scMaxEachPostBytes")?.let { put("sc-max-each-post-bytes", it) }
                extra?.str("scMinPostsIntervalMs")?.let { put("sc-min-posts-interval-ms", it) }
            }
        }
        when (stream.str("security")?.lowercase() ?: if (tlsDefault) "tls" else "none") {
            "tls" -> {
                val tls = stream.objOf("tlsSettings")
                put("tls", true)
                tls?.str("serverName")?.let { put(sniKey, it) }
                tls?.str("fingerprint")?.let { put("client-fingerprint", it) }
                if (tls?.bool("allowInsecure") == true) put("skip-cert-verify", true)
                strings(tls?.get("alpn")).takeIf { it.isNotEmpty() }?.let { alpn ->
                    putJsonArray("alpn") { alpn.forEach { add(JsonPrimitive(it)) } }
                }
            }
            "reality" -> {
                val reality = stream.objOf("realitySettings") ?: throw ImportException("REALITY has no settings")
                put("tls", true)
                reality.str("serverName")?.let { put(sniKey, it) }
                put("client-fingerprint", reality.str("fingerprint")?.ifEmpty { null } ?: "chrome")
                putJsonObject("reality-opts") {
                    put("public-key", reality.str("publicKey") ?: reality.str("password") ?: throw ImportException("REALITY has no public key"))
                    reality.str("shortId")?.let { put("short-id", it) }
                }
            }
            "none", "" -> Unit
            else -> throw ImportException("security '${stream.str("security")}' is not supported")
        }
    }

    private fun proxy(type: String, name: String, server: Pair<String, Int>, body: JsonObjectBuilder.() -> Unit) =
        buildJsonObject {
            put("name", name)
            put("type", type)
            put("server", server.first)
            put("port", server.second)
            put("udp", true)
            body()
        }

    /** The server of a `vnext`/`servers` list (or the flat form newer Xray writes) and its first user. */
    private fun endpoint(settings: JsonObject, listKey: String): Pair<Pair<String, Int>, JsonObject?> {
        val entry = (settings[listKey] as? JsonArray)?.firstOrNull() as? JsonObject
        val source = entry ?: settings
        val address = source.str("address") ?: throw ImportException("outbound has no address")
        val port = source.int("port")?.takeIf { it in 1..65535 } ?: throw ImportException("outbound has no valid port")
        val user = (entry?.get("users") as? JsonArray)?.firstOrNull() as? JsonObject
        return (address to port) to (user ?: entry)
    }

    private fun strings(value: JsonElement?): List<String> = when (value) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it.isNotEmpty() }
        is JsonPrimitive -> value.contentOrNull.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.objOf(key: String): JsonObject? = this[key] as? JsonObject

    private val NON_PROXY = setOf("freedom", "blackhole", "dns", "loopback")
    private val SUPPORTED_NETWORKS = setOf("tcp", "http", "ws", "httpupgrade", "grpc", "h2", "xhttp")
    private const val MAX_ERROR = 200
}
