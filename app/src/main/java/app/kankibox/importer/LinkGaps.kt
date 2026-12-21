package app.kankibox.importer

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.util.Base64

/**
 * What the core's share-link readers leave out of links that v2rayNG reads, so a server from a
 * panel's subscription works here as it does there. The core still reads every link: [prepare]
 * only respells what it does not know before it reads a line, and [complete] adds back the options
 * its reader dropped.
 */
object LinkGaps {
    /** Xray's later names for transports the core reads by their first name. */
    private val RENAMED_NETWORKS = mapOf("splithttp" to "xhttp", "raw" to "tcp")
    private val QUERY_SCHEMES = setOf("vless", "vmess", "trojan")
    /** Schemes whose servers always speak TLS and whose core reader drops some or all insecure spellings. */
    private val TLS_SCHEMES = setOf("tuic", "hysteria", "hysteria2", "hy2", "hysteria2+realm", "hy2+realm", "anytls")
    private val INSECURE_KEYS = listOf("allowinsecure", "insecure", "allow_insecure")
    private val INSECURE_JSON_KEYS = listOf("allowInsecure", "insecure")
    private val TRUE = setOf("1", "true")
    private val XHTTP_MODES = setOf("auto", "packet-up", "stream-up", "stream-one")
    private val DOMAIN = Regex("^(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")

    /**
     * [line] as the core can read it:
     * - `type=splithttp` and `type=raw` (VLESS, VMess and Trojan links) become `xhttp` and `tcp`,
     *   so the core reads their XHTTP options and the HTTP header of `raw` with `headerType=http`;
     * - a VMess JSON link with no `ps` gets an empty one (the core drops it otherwise; the server
     *   is then named after its address) and its `net` is respelled the same way.
     */
    fun prepare(line: String): String {
        val scheme = schemeOf(line)
        if (scheme == "vmess") vmessJson(line)?.let { return prepareVmessJson(line, it) }
        return if (scheme in QUERY_SCHEMES) respellType(line) else line
    }

    /** [proxy], read by the core from [line] (as [prepare] returned it), with what its reader dropped. */
    fun complete(line: String, proxy: JsonObject): JsonObject {
        val scheme = schemeOf(line)
        if (scheme == "vmess") vmessJson(line)?.let { return completeVmessJson(it, proxy) }
        if (scheme in TLS_SCHEMES) return completeInsecure(line, proxy)
        if (scheme !in QUERY_SCHEMES) return proxy
        val query = LinkQuery.parseLenient(LinkQuery.rawOf(line))
        val out = proxy.toMutableMap()
        val trojan = out.text("type")?.lowercase() == "trojan"
        // v2rayNG skips certificate checks on `allowInsecure=1`; the core reads only Trojan's `allowInsecure`.
        if ((trojan || out.bool("tls") == true) && out.bool("skip-cert-verify") != true &&
            INSECURE_KEYS.any { query[it]?.lowercase() in TRUE }
        ) {
            out["skip-cert-verify"] = JsonPrimitive(true)
        }
        if (trojan) completeTrojan(query, out)
        if (trojan || out.bool("tls") == true) {
            val network = query["type"]?.lowercase().orEmpty().ifEmpty { "tcp" }
            withServerName(out, transportHost(network, query["host"], query["authority"], query["headertype"]))
        }
        return JsonObject(out)
    }

    /**
     * [link], the core's share link of [proxy], with what its writer leaves out that [complete] and
     * v2rayNG read back: the insecure flag of VLESS, VMess and TUIC links, and the REALITY keys and
     * XHTTP options of Trojan links, which it would otherwise share as TLS over plain TCP. A key the
     * core wrote is never changed.
     */
    fun shareable(proxy: JsonObject, link: String): String {
        val scheme = schemeOf(link)
        val insecure = proxy.bool("skip-cert-verify") == true && proxy["reality-opts"] == null
        // The core writes VMess with an alterId in v2rayN's JSON, without one as a URL like VLESS.
        if (scheme == "vmess") vmessJson(link)?.let { json ->
            if (!insecure || INSECURE_JSON_KEYS.any { json[it] != null }) return link
            val sealed = JsonObject(json + (INSECURE_JSON_KEYS.first() to JsonPrimitive(true)))
            return "vmess://" + Base64.getEncoder().encodeToString(sealed.toString().encodeToByteArray())
        }
        val added = linkedMapOf<String, String>()
        when (scheme) {
            "vless", "vmess" -> if (insecure && proxy.bool("tls") == true) added["allowInsecure"] = "1"
            "tuic" -> if (insecure) added["allow_insecure"] = "1"
            "trojan" -> shareableTrojan(proxy, added)
        }
        val written = LinkQuery.parseLenient(LinkQuery.rawOf(link)).keys.mapTo(HashSet()) { it.lowercase() }
        added.keys.removeAll { it.lowercase() in written }
        if (added.isEmpty() || link.isBlank()) return link
        val pairs = added.entries.joinToString("&") { (key, value) -> "$key=" + URLEncoder.encode(value, "UTF-8").replace("+", "%20") }
        val fragment = link.indexOf('#').let { if (it < 0) link.length else it }
        val head = link.substring(0, fragment)
        val joiner = when {
            '?' !in head -> "?"
            head.endsWith("?") || head.endsWith("&") -> ""
            else -> "&"
        }
        return head + joiner + pairs + link.substring(fragment)
    }

    private fun shareableTrojan(proxy: JsonObject, added: MutableMap<String, String>) {
        val reality = proxy["reality-opts"] as? JsonObject
        reality?.text("public-key")?.takeIf { it.isNotEmpty() }?.let { key ->
            added["security"] = "reality"
            added["pbk"] = key
            reality.text("short-id")?.takeIf { it.isNotEmpty() }?.let { added["sid"] = it }
        }
        if (proxy.text("network")?.lowercase() == "xhttp") {
            added["type"] = "xhttp"
            val opts = proxy["xhttp-opts"] as? JsonObject
            for (key in listOf("path", "host", "mode")) opts?.text(key)?.takeIf { it.isNotEmpty() }?.let { added[key] = it }
        }
    }

    /** The core reads REALITY keys and the Host header for VLESS and VMess, not for Trojan. */
    private fun completeTrojan(query: Map<String, String>, out: MutableMap<String, JsonElement>) {
        val publicKey = query["pbk"].orEmpty()
        if (query["security"]?.lowercase() == "reality" && publicKey.isNotEmpty() && out["reality-opts"] == null) {
            out["reality-opts"] = buildJsonObject {
                put("public-key", publicKey)
                put("short-id", query["sid"].orEmpty())
            }
        }
        val host = query["host"].orEmpty()
        when (out.text("network")?.lowercase()) {
            // `httpupgrade` is read as `ws` with `v2ray-http-upgrade`.
            "ws" -> if (host.isNotEmpty()) {
                val ws = out["ws-opts"] as? JsonObject ?: JsonObject(emptyMap())
                val headers = ws["headers"] as? JsonObject ?: JsonObject(emptyMap())
                if (headers["Host"] == null) {
                    out["ws-opts"] = JsonObject(ws + ("headers" to JsonObject(headers + ("Host" to JsonPrimitive(host)))))
                }
            }
            "xhttp" -> if (out["xhttp-opts"] == null) {
                xhttpOpts(query["path"], host, query["mode"])?.let { out["xhttp-opts"] = it }
            }
        }
    }

    /**
     * The core's TUIC reader reads no insecure flag, its Hysteria readers only `insecure` and its
     * AnyTLS reader only `insecure=1`; v2rayNG skips the certificate check on each spelling.
     */
    private fun completeInsecure(line: String, proxy: JsonObject): JsonObject {
        if (proxy.bool("skip-cert-verify") == true) return proxy
        val query = LinkQuery.parseLenient(LinkQuery.rawOf(line))
        if (INSECURE_KEYS.none { query[it]?.lowercase() in TRUE }) return proxy
        return JsonObject(proxy + ("skip-cert-verify" to JsonPrimitive(true)))
    }

    /** The core's VMess JSON reader drops `fp`, `allowInsecure` and every XHTTP option. */
    private fun completeVmessJson(json: JsonObject, proxy: JsonObject): JsonObject {
        val out = proxy.toMutableMap()
        if (out.bool("tls") == true) {
            json.text("fp")?.takeIf { it.isNotBlank() && out.text("client-fingerprint").isNullOrEmpty() }?.let {
                out["client-fingerprint"] = JsonPrimitive(it)
            }
            if (out.bool("skip-cert-verify") != true && INSECURE_JSON_KEYS.any { json.text(it)?.lowercase() in TRUE }) {
                out["skip-cert-verify"] = JsonPrimitive(true)
            }
        }
        if (out.bool("tls") == true) {
            // A VMess JSON link keeps a gRPC authority in `host`, as v2rayN writes it.
            val network = json.text("net")?.lowercase().orEmpty().ifEmpty { "tcp" }
            withServerName(out, transportHost(network, json.text("host"), json.text("host"), json.text("type")))
        }
        if (out.text("network") == "xhttp" && out["xhttp-opts"] == null) {
            // v2rayN writes the XHTTP mode where other transports keep their header type.
            val mode = json.text("mode") ?: json.text("type")?.takeIf { it in XHTTP_MODES }
            xhttpOpts(json.text("path"), json.text("host"), mode)?.let { out["xhttp-opts"] = it }
        }
        return JsonObject(out)
    }

    /**
     * The name v2rayNG sends in the TLS hello of a link that gives no `sni`
     * (`CoreOutboundBuilder.populateTlsSettings`): the transport's host when it is a domain. A CDN
     * server is often an IP with the real name only in the Host; the core would fall back to the
     * address there for XHTTP, gRPC, H2 and every Trojan transport, and the CDN refuses a hello
     * without the name.
     */
    private fun withServerName(out: MutableMap<String, JsonElement>, host: String?) {
        val key = if (out.text("type")?.lowercase() == "trojan") "sni" else "servername"
        if (out.text(key).isNullOrEmpty() && host != null && DOMAIN.matches(host)) out[key] = JsonPrimitive(host)
    }

    /** The host each transport names its server by, as v2rayNG reads it; none for mKCP and QUIC. */
    private fun transportHost(network: String, host: String?, authority: String?, headerType: String?): String? = when (network) {
        "ws", "httpupgrade", "xhttp", "splithttp" -> host
        "tcp", "raw" -> if (headerType?.lowercase() == "http") host?.substringBefore(',') else host
        "h2", "http" -> host?.substringBefore(',')
        "grpc" -> authority
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

    private fun xhttpOpts(path: String?, host: String?, mode: String?): JsonObject? {
        val opts = buildMap<String, JsonElement> {
            path?.takeIf { it.isNotEmpty() }?.let { put("path", JsonPrimitive(it)) }
            host?.takeIf { it.isNotEmpty() }?.let { put("host", JsonPrimitive(it)) }
            mode?.takeIf { it.isNotEmpty() }?.let { put("mode", JsonPrimitive(it)) }
        }
        return opts.takeIf { it.isNotEmpty() }?.let(::JsonObject)
    }

    private fun prepareVmessJson(line: String, json: JsonObject): String {
        val out = json.toMutableMap()
        val name = json["ps"] as? JsonPrimitive
        if (name == null || !name.isString) out["ps"] = JsonPrimitive(json.text("ps").orEmpty())
        json.text("net")?.lowercase()?.let(RENAMED_NETWORKS::get)?.let { out["net"] = JsonPrimitive(it) }
        if (out == json) return line
        return "vmess://" + Base64.getEncoder().encodeToString(JsonObject(out).toString().encodeToByteArray())
    }

    private fun respellType(line: String): String {
        val end = line.indexOf('#').let { if (it < 0) line.length else it }
        val start = line.indexOf('?').takeIf { it in 0 until end } ?: return line
        val query = line.substring(start + 1, end)
        val respelled = query.split('&').joinToString("&") { pair ->
            val network = RENAMED_NETWORKS[pair.substringAfter('=', "").lowercase()]
            if (pair.substringBefore('=') == "type" && network != null) "type=$network" else pair
        }
        return if (respelled == query) line else line.substring(0, start + 1) + respelled + line.substring(end)
    }

    /** The JSON of a `vmess://` link in the v2rayN format, or null for the URL format. */
    private fun vmessJson(line: String): JsonObject? {
        val bytes = ShareText.decodeBase64(line.substringAfter("://")) ?: return null
        return try {
            Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
        } catch (notJson: SerializationException) {
            // Base64 that is not JSON is no VMess JSON link; the core decides what else it is.
            null
        }
    }

    private fun schemeOf(line: String): String = line.substringBefore("://", "").lowercase()

    private fun Map<String, JsonElement>.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun Map<String, JsonElement>.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
