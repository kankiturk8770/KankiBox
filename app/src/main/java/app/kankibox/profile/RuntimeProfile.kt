package app.kankibox.profile

import app.kankibox.importer.Hardening
import app.kankibox.model.DnsMode
import app.kankibox.model.Node
import app.kankibox.model.RoutingMode
import app.kankibox.model.Settings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Which geo databases are in the core's home, so rules only name what can be matched. */
data class GeoFiles(val geoip: Boolean, val geosite: Boolean)

/**
 * The profile the core runs, built from the user's [Settings] and nodes. [nameOf] maps a node id
 * to its proxy name in the profile, which is unique even when two nodes share a display name.
 */
class RuntimeProfile private constructor(val json: JsonObject, val nameOf: Map<String, String>, private val firstName: String?) {
    /**
     * The `proxy.select` choice for the main group: [AUTO] when asked, else the chosen node, else
     * the first one, so what runs is always the server the app shows.
     */
    fun selection(settings: Settings): Map<String, String> =
        target(settings.selectedNodeId, settings.autoSelect)?.let { mapOf(PROXY to it) }.orEmpty()

    /** What [PROXY] picks for [nodeId] and [auto]; null only when there are no servers. */
    fun target(nodeId: String?, auto: Boolean): String? = when {
        auto && nameOf.size > 1 -> AUTO
        else -> nodeId?.let(nameOf::get) ?: firstName
    }

    companion object {
        const val PROXY = "PROXY"
        const val AUTO = "AUTO"
        const val GLOBAL = "GLOBAL"
        const val AUTO_INTERVAL_S = 300
        const val AUTO_TOLERANCE_MS = 50

        private val PRIVATE_V4 = listOf("10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16", "224.0.0.0/4")
        private val PRIVATE_V6 = listOf("::1/128", "fc00::/7", "fe80::/10", "ff00::/8")
        private val FAKE_IP_FILTER = listOf(
            "+.lan", "+.local", "+.localdomain", "+.home.arpa",
            "+.msftconnecttest.com", "+.msftncsi.com", "connectivitycheck.gstatic.com", "+.connectivitycheck.android.com",
            "time.*.com", "time.*.gov", "+.ntp.org", "+.pool.ntp.org", "+.stun.*.*", "+.stun.*.*.*",
        )

        fun build(settings: Settings, nodes: List<Node>, geo: GeoFiles): RuntimeProfile {
            val names = uniqueNames(nodes)
            val proxyNames = nodes.map { names.getValue(it.id) }
            val json = buildJsonObject {
                put("mode", settings.routing.name.lowercase())
                put("log-level", settings.logLevel)
                put("ipv6", settings.ipv6)
                put("unified-delay", true)
                put("tcp-concurrent", true)
                put("allow-lan", settings.localProxy && settings.allowLan)
                if (settings.localProxy) {
                    put("mixed-port", settings.localProxyPort)
                    put("bind-address", if (settings.allowLan) "*" else "127.0.0.1")
                }
                put("sniffer", sniffer(settings))
                put("dns", dns(settings))
                // Hardened again here, so servers saved before a hardening rule existed run with it too.
                put("proxies", JsonArray(nodes.map { node -> JsonObject(Hardening.apply(node.proxy) + ("name" to JsonPrimitive(names.getValue(node.id)))) }))
                put("proxy-groups", groups(proxyNames, settings))
                putJsonArray("rules") { addStrings(rules(settings, geo)) }
            }
            return RuntimeProfile(json, names, proxyNames.firstOrNull())
        }

        private fun uniqueNames(nodes: List<Node>): Map<String, String> {
            val taken = mutableSetOf(PROXY, AUTO, GLOBAL, "DIRECT", "REJECT")
            return nodes.associate { node ->
                val base = node.name.ifBlank { node.type }
                var name = base
                var n = 2
                while (!taken.add(name)) name = "$base (${n++})"
                node.id to name
            }
        }

        private fun sniffer(settings: Settings) = buildJsonObject {
            put("enable", settings.sniffing)
            put("force-dns-mapping", true)
            put("parse-pure-ip", true)
            put("override-destination", true)
            putJsonObject("sniff") {
                putJsonObject("HTTP") { putJsonArray("ports") { add(80); add("8080-8880") } }
                putJsonObject("TLS") { putJsonArray("ports") { add(443); add(8443) } }
                putJsonObject("QUIC") { putJsonArray("ports") { add(443); add(8443) } }
            }
        }

        private fun dns(settings: Settings) = buildJsonObject {
            val direct = settings.directDns
            put("enable", true)
            put("ipv6", settings.ipv6)
            put("enhanced-mode", if (settings.dnsMode == DnsMode.FAKE_IP) "fake-ip" else "redir-host")
            if (settings.dnsMode == DnsMode.FAKE_IP) putJsonArray("fake-ip-filter") { addStrings(FAKE_IP_FILTER) }
            // Through the tunnel the remote resolvers are reached the way traffic is (rules, or the
            // GLOBAL group); with nothing proxied they would be dialed directly, where DoH is often
            // blocked, so DIRECT mode resolves with the direct servers.
            put("respect-rules", settings.routing != RoutingMode.DIRECT)
            putJsonArray("default-nameserver") { addStrings(direct.filter(::isPlainIp).ifEmpty { listOf("1.1.1.1") }) }
            putJsonArray("nameserver") { addStrings(if (settings.routing == RoutingMode.DIRECT) direct else settings.remoteDns) }
            putJsonArray("proxy-server-nameserver") { addStrings(direct) }
            putJsonArray("direct-nameserver") { addStrings(direct) }
            if (settings.iranDirect) putJsonObject("nameserver-policy") { put("+.ir", JsonArray(direct.map(::JsonPrimitive))) }
        }

        private fun groups(names: List<String>, settings: Settings) = buildJsonArray {
            val auto = names.size > 1
            add(buildJsonObject {
                put("name", PROXY)
                put("type", "select")
                putJsonArray("proxies") {
                    if (auto) add(AUTO)
                    addStrings(names)
                    if (names.isEmpty()) add("DIRECT")
                }
            })
            // Global mode routes through the group named GLOBAL. The core's own one starts on
            // DIRECT, which would send everything outside the tunnel; this one only holds PROXY.
            add(buildJsonObject {
                put("name", GLOBAL)
                put("type", "select")
                putJsonArray("proxies") { add(PROXY) }
            })
            if (auto) {
                add(buildJsonObject {
                    put("name", AUTO)
                    put("type", "url-test")
                    putJsonArray("proxies") { addStrings(names) }
                    put("url", settings.testUrl)
                    put("interval", AUTO_INTERVAL_S)
                    put("tolerance", AUTO_TOLERANCE_MS)
                    put("lazy", true)
                })
            }
        }

        private fun rules(settings: Settings, geo: GeoFiles): List<String> = buildList {
            if (settings.blockAds && geo.geosite) add("GEOSITE,category-ads-all,REJECT")
            addAll(settings.customRules)
            PRIVATE_V4.forEach { add("IP-CIDR,$it,DIRECT,no-resolve") }
            PRIVATE_V6.forEach { add("IP-CIDR6,$it,DIRECT,no-resolve") }
            if (settings.iranDirect) {
                add("DOMAIN-SUFFIX,ir,DIRECT")
                if (geo.geosite) add("GEOSITE,category-ir,DIRECT")
                if (geo.geoip) add("GEOIP,IR,DIRECT")
            }
            add("MATCH,$PROXY")
        }

        private fun isPlainIp(server: String): Boolean = server.all { it.isDigit() || it == '.' } || (':' in server && '/' !in server)
    }
}

private fun JsonArrayBuilder.addStrings(values: Collection<String>) = values.forEach { add(it) }
