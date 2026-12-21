package app.kankibox.profile

import app.kankibox.core.CoreApi
import app.kankibox.importer.Hardening
import app.kankibox.model.ClashProfile
import app.kankibox.model.DnsMode
import app.kankibox.model.FakeIpFilterMode
import app.kankibox.model.Node
import app.kankibox.model.RoutingMode
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.model.bool
import app.kankibox.model.text
import app.kankibox.store.AppState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Which geo databases are in the core's home, so rules only name what can be matched. */
data class GeoFiles(val geoip: Boolean, val geosite: Boolean)

/**
 * The profile the core runs, built from the user's [Settings] and nodes. [nameOf] maps a node id
 * to its proxy name in the profile, which is unique even when two nodes share a display name.
 *
 * Two shapes, one safety layer: KankiBox's own (one [PROXY] select group over every server, and
 * [AUTO]), or, when the selected server's subscription is a Clash profile that is on, that
 * profile's own groups, rules and providers ([profileId]; its servers run, and every other server
 * is only there for delay tests). Either way
 * DNS, sniffing, the TUN side and the first rules (ads, the user's rules, private ranges, Iran) are
 * KankiBox's. [main] is the group traffic goes to by default, as the connection test reaches it.
 */
class RuntimeProfile private constructor(
    val json: JsonObject,
    val nameOf: Map<String, String>,
    val main: String,
    val profileId: String?,
    private val plan: ClashPlan?,
    private val firstName: String?,
) {
    /**
     * The part `config.apply` reads from the profile file: Concord takes only [SECTIONS] from it
     * (`crates/config/src/merge.rs`) and every other key from [overlay].
     */
    val sections: JsonObject get() = JsonObject(json.filterKeys { it in SECTIONS })

    /** Everything else (DNS, mode, IPv6, delay semantics, sniffing, providers…), which the core reads only from the overlay. */
    val overlay: JsonObject get() = JsonObject(json.filterKeys { it !in SECTIONS })

    /**
     * What the core should have picked: a Clash profile's stored picks that still fit it, or in
     * KankiBox's own shape [PROXY] on [target].
     */
    fun selection(state: AppState): Map<String, String> {
        if (plan != null) {
            val picks = state.subscriptions.firstOrNull { it.id == profileId }?.picks.orEmpty()
            return picks.filter { (group, member) -> plan.canPick(group, member) }
        }
        val settings = state.settings
        return target(settings.selectedNodeId, settings.autoSelect)?.let { mapOf(PROXY to it) }.orEmpty()
    }

    /**
     * What [PROXY] picks in KankiBox's own shape for [nodeId] and [auto]: [AUTO] when asked, else
     * the chosen node, else the first one, so what runs is always the server the app shows; null
     * only when there are no servers.
     */
    fun target(nodeId: String?, auto: Boolean): String? = when {
        auto && nameOf.size > 1 -> AUTO
        else -> nodeId?.let(nameOf::get) ?: firstName
    }

    /** What a Clash profile lost to servers and providers that are gone; empty for KankiBox's own shape. */
    val dropped: List<String> get() = plan?.dropped.orEmpty()

    companion object {
        /** What the core reads from a profile file when a host applies it with an overlay. */
        val SECTIONS = setOf("proxies", "proxy-groups", "sub-rules", "rules")

        const val PROXY = "PROXY"
        const val AUTO = "AUTO"
        const val AUTO_INTERVAL_S = 300
        const val AUTO_TOLERANCE_MS = 50

        /** How the servers outside a running Clash profile are named in it: only delay tests reach them. */
        const val TEST_PREFIX = "kankibox-test · "
        private const val TEST_FILTER = "^kankibox-test · "

        private val PRIVATE_V4 = listOf("10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16", "224.0.0.0/4")
        private val PRIVATE_V6 = listOf("::1/128", "fc00::/7", "fe80::/10", "ff00::/8")
        private val FAKE_IP_FILTER = listOf(
            "+.lan", "+.local", "+.localdomain", "+.home.arpa",
            "+.msftconnecttest.com", "+.msftncsi.com", "connectivitycheck.gstatic.com", "+.connectivitycheck.android.com",
            "time.*.com", "time.*.gov", "+.ntp.org", "+.pool.ntp.org", "+.stun.*.*", "+.stun.*.*.*",
        )

        /** [active] is the subscription whose Clash profile runs, from [AppState.activeProfile]; null for KankiBox's own shape. */
        fun build(settings: Settings, nodes: List<Node>, geo: GeoFiles, active: Subscription? = null): RuntimeProfile {
            val profile = active?.activeProfile?.takeIf { it.groups.isNotEmpty() }
            if (active != null && profile != null) return buildProfile(settings, nodes, geo, active.id, profile)
            val names = uniqueNames(nodes, setOf(PROXY, AUTO) + ClashProfile.BUILTINS, Node::name)
            val proxyNames = nodes.map { names.getValue(it.id) }
            val json = buildJsonObject {
                general(settings, geo)
                put("proxies", proxies(nodes, names, outbounds = names.values.toSet()))
                put("proxy-groups", groups(proxyNames, settings))
                putJsonArray("rules") { addStrings(rules(settings, geo, PROXY)) }
            }
            return RuntimeProfile(CoreOverride.merge(json, settings.core.override), names, PROXY, null, null, proxyNames.firstOrNull())
        }

        /**
         * A Clash profile's servers, groups, providers and rules, behind KankiBox's own first rules.
         * Every other server is in it too, under a [TEST_PREFIX] name that no group or rule names,
         * so a delay test reaches it while this profile runs without changing where traffic goes.
         */
        private fun buildProfile(settings: Settings, nodes: List<Node>, geo: GeoFiles, id: String, profile: ClashProfile): RuntimeProfile {
            val own = nodes.filter { it.group == id }
            val others = nodes.filterNot { it.group == id }
            // A profile's groups and rules name its servers as written, not as the list shows them.
            val names = uniqueNames(own, profile.groupNames.toSet() + ClashProfile.BUILTINS) { it.profileName }
            val plan = ClashPlan.of(profile, names.values.toSet())
            val testNames = uniqueNames(others, names.values.toSet() + profile.groupNames + ClashProfile.BUILTINS) { TEST_PREFIX + it.name }
            val json = buildJsonObject {
                general(settings, geo)
                val outbounds = names.values.toSet() + profile.groupNames + ClashProfile.BUILTINS
                // Tested on their own: a chain through another server is left off them.
                val tested = proxies(others, testNames, outbounds = emptySet()).map { JsonObject(it.jsonObject - "dialer-proxy") }
                put("proxies", JsonArray(proxies(own, names, outbounds) + tested))
                // Global mode routes through GLOBAL, which the core starts on DIRECT: here it holds the main group.
                put("proxy-groups", JsonArray(plan.groups.map(::withoutTestServers) + globalGroup(plan.main)))
                if (plan.proxyProviders.isNotEmpty()) put("proxy-providers", JsonObject(plan.proxyProviders))
                if (plan.ruleProviders.isNotEmpty()) put("rule-providers", JsonObject(plan.ruleProviders))
                if (plan.subRules.isNotEmpty()) put("sub-rules", JsonObject(plan.subRules.mapValues { (_, rules) -> JsonArray(rules.map(::JsonPrimitive)) }))
                putJsonArray("rules") {
                    addStrings(rules(settings, geo, plan.main).dropLast(1))
                    addStrings(plan.rules)
                }
            }
            return RuntimeProfile(CoreOverride.merge(json, settings.core.override), names + testNames, plan.main, id, plan, firstName = null)
        }

        /** A group that takes every server (`include-all`, `include-all-proxies`) leaves the test-only ones out. */
        private fun withoutTestServers(group: JsonObject): JsonObject {
            if (group.bool("include-all") != true && group.bool("include-all-proxies") != true) return group
            val excluded = group.text("exclude-filter").orEmpty()
            val filter = if (excluded.isBlank()) TEST_FILTER else "$excluded`$TEST_FILTER"
            return JsonObject(group + ("exclude-filter" to JsonPrimitive(filter)))
        }

        private fun JsonObjectBuilder.general(settings: Settings, geo: GeoFiles) {
            val core = settings.core
            put("mode", settings.routing.name.lowercase())
            put("log-level", settings.logLevel)
            put("ipv6", settings.ipv6)
            put("unified-delay", core.unifiedDelay)
            put("tcp-concurrent", core.tcpConcurrent)
            if (core.keepAliveIntervalS > 0) put("keep-alive-interval", core.keepAliveIntervalS)
            if (core.keepAliveIdleS > 0) put("keep-alive-idle", core.keepAliveIdleS)
            if (core.disableKeepAlive) put("disable-keep-alive", true)
            if (core.globalUa.isNotBlank()) put("global-ua", core.globalUa.trim())
            put("allow-lan", settings.localProxy && settings.allowLan)
            if (settings.localProxy) {
                put("mixed-port", settings.localProxyPort)
                put("bind-address", if (settings.allowLan) "*" else "127.0.0.1")
            }
            put("sniffer", sniffer(settings))
            put("dns", dns(settings, geo))
            hosts(core.hosts)?.let { put("hosts", it) }
            if (core.ntp) {
                putJsonObject("ntp") {
                    put("enable", true)
                    put("server", core.ntpServer.trim())
                    put("port", core.ntpPort)
                    put("interval", core.ntpIntervalMin)
                    // Android gives an app no way to set the clock: the core keeps its own.
                    put("write-to-system", false)
                }
            }
            val geoUrls = listOf("mmdb" to core.geoMmdbUrl, "asn" to core.geoAsnUrl, "geosite" to core.geoSiteUrl).filter { it.second.isNotBlank() }
            if (geoUrls.isNotEmpty()) putJsonObject("geox-url") { geoUrls.forEach { (key, url) -> put(key, url.trim()) } }
            if (core.geoAutoUpdate) {
                put("geo-auto-update", true)
                put("geo-update-interval", core.geoUpdateHours)
            }
            if (core.storeFakeIp) putJsonObject("profile") { put("store-fake-ip", true) }
        }

        /** `domain=address[,address]` lines as the core's `hosts` map; null when there are none. */
        private fun hosts(lines: List<String>): JsonObject? {
            val entries = pairs(lines).map { (domain, addresses) -> domain to if (addresses.size == 1) JsonPrimitive(addresses.single()) else JsonArray(addresses.map(::JsonPrimitive)) }
            return if (entries.isEmpty()) null else JsonObject(entries.toMap())
        }

        /** `key=value[,value]` lines, as written in the settings; a line without both sides is not one. */
        fun pairs(lines: List<String>): List<Pair<String, List<String>>> = lines.mapNotNull { line ->
            val key = line.substringBefore('=', "").trim()
            val values = line.substringAfter('=', "").split(',').map(String::trim).filter(String::isNotEmpty)
            if (key.isEmpty() || values.isEmpty()) null else key to values
        }

        /**
         * The servers under their profile names. A `dialer-proxy` (a chain through another server or
         * group) is given the name that server has here; one that is gone is dropped.
         */
        private fun proxies(nodes: List<Node>, names: Map<String, String>, outbounds: Set<String>): JsonArray {
            val renamed = nodes.groupBy(Node::group).mapValues { (_, same) ->
                same.associate { it.profileName to names.getValue(it.id) }
            }
            return JsonArray(nodes.map { node ->
                // Hardened again here, so servers saved before a hardening rule existed run with it too.
                val out = Hardening.apply(node.proxy).toMutableMap()
                out["name"] = JsonPrimitive(names.getValue(node.id))
                node.proxy.text("dialer-proxy")?.let { via ->
                    val target = renamed[node.group]?.get(via) ?: via.takeIf(outbounds::contains)
                    if (target == null) out.remove("dialer-proxy") else out["dialer-proxy"] = JsonPrimitive(target)
                }
                JsonObject(out)
            })
        }

        private fun uniqueNames(nodes: List<Node>, reserved: Set<String>, nameOf: (Node) -> String): Map<String, String> {
            val taken = reserved.toMutableSet()
            return nodes.associate { node ->
                val base = nameOf(node).ifBlank { node.type }
                var name = base
                var n = 2
                while (!taken.add(name)) name = "$base (${n++})"
                node.id to name
            }
        }

        private fun sniffer(settings: Settings) = buildJsonObject {
            val core = settings.core
            put("enable", settings.sniffing)
            put("force-dns-mapping", core.forceDnsMapping)
            put("parse-pure-ip", core.parsePureIp)
            put("override-destination", core.overrideDestination)
            putJsonObject("sniff") {
                listOf("HTTP" to core.sniffHttpPorts, "TLS" to core.sniffTlsPorts, "QUIC" to core.sniffQuicPorts).forEach { (protocol, ports) ->
                    if (ports.isNotEmpty()) putJsonObject(protocol) { putJsonArray("ports") { ports.forEach { port -> port.toIntOrNull()?.let(::add) ?: add(port) } } }
                }
            }
            if (core.sniffForceDomains.isNotEmpty()) putJsonArray("force-domain") { addStrings(core.sniffForceDomains) }
            if (core.sniffSkipDomains.isNotEmpty()) putJsonArray("skip-domain") { addStrings(core.sniffSkipDomains) }
        }

        private fun dns(settings: Settings, geo: GeoFiles) = buildJsonObject {
            val direct = settings.directDns
            val core = settings.core
            put("enable", true)
            put("ipv6", settings.ipv6)
            put("enhanced-mode", if (settings.dnsMode == DnsMode.FAKE_IP) "fake-ip" else "redir-host")
            if (settings.dnsMode == DnsMode.FAKE_IP) {
                if (core.fakeIpRange.isNotBlank()) put("fake-ip-range", core.fakeIpRange.trim())
                // A whitelist names the only domains given fake IPs: KankiBox's own exceptions do not belong in it.
                val whitelist = core.fakeIpFilterMode == FakeIpFilterMode.WHITELIST
                if (whitelist) put("fake-ip-filter-mode", "whitelist")
                putJsonArray("fake-ip-filter") { addStrings(if (whitelist) core.fakeIpFilter else FAKE_IP_FILTER + core.fakeIpFilter) }
            }
            if (!core.useHosts) put("use-hosts", false)
            if (!core.useSystemHosts) put("use-system-hosts", false)
            if (core.preferH3) put("prefer-h3", true)
            if (core.cacheAlgorithm.isNotEmpty()) put("cache-algorithm", core.cacheAlgorithm)
            if (core.fallbackDns.isNotEmpty()) {
                putJsonArray("fallback") { addStrings(core.fallbackDns) }
                putJsonObject("fallback-filter") {
                    // GeoIP needs the database; without it the filter goes by addresses and domains only.
                    val geoip = core.fallbackGeoip && geo.geoip
                    put("geoip", geoip)
                    if (geoip && core.fallbackGeoipCode.isNotBlank()) put("geoip-code", core.fallbackGeoipCode.trim())
                    if (core.fallbackIpcidr.isNotEmpty()) putJsonArray("ipcidr") { addStrings(core.fallbackIpcidr) }
                    if (core.fallbackDomain.isNotEmpty()) putJsonArray("domain") { addStrings(core.fallbackDomain) }
                }
            }
            // Through the tunnel the remote resolvers are reached the way traffic is (rules, or the
            // GLOBAL group); with nothing proxied they would be dialed directly, where DoH is often
            // blocked, so DIRECT mode resolves with the direct servers.
            put("respect-rules", settings.routing != RoutingMode.DIRECT)
            putJsonArray("default-nameserver") { addStrings(direct.filter(::isPlainIp).ifEmpty { listOf("1.1.1.1") }) }
            putJsonArray("nameserver") { addStrings(if (settings.routing == RoutingMode.DIRECT) direct else settings.remoteDns) }
            putJsonArray("proxy-server-nameserver") { addStrings(direct) }
            putJsonArray("direct-nameserver") { addStrings(direct) }
            val policy = pairs(core.nameserverPolicy).map { (pattern, servers) -> pattern to JsonArray(servers.map(::JsonPrimitive)) }.toMap()
            // A policy's servers follow the rules like the remote ones (respect-rules): an Iranian
            // name would be asked of an Iranian resolver from abroad, which often refuses it. `#DIRECT`
            // dials them directly; a server that names its own way keeps it.
            val iran = if (settings.iranDirect) mapOf("+.ir" to JsonArray(direct.map { JsonPrimitive(if ('#' in it) it else "$it#DIRECT") })) else emptyMap()
            // The user's own entries win over KankiBox's for the same pattern.
            if (iran.isNotEmpty() || policy.isNotEmpty()) put("nameserver-policy", JsonObject(iran + policy))
        }

        private fun globalGroup(main: String) = buildJsonObject {
            put("name", CoreApi.GLOBAL)
            put("type", "select")
            putJsonArray("proxies") { add(main) }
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
            add(globalGroup(PROXY))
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

        /** KankiBox's rules, ending in `MATCH` to [main]; the user's rules name the main group as `PROXY`. */
        private fun rules(settings: Settings, geo: GeoFiles, main: String): List<String> = buildList {
            if (settings.blockAds && geo.geosite) add("GEOSITE,category-ads-all,REJECT")
            settings.customRules.forEach { rule -> add(if (main == PROXY) rule else toMain(rule, main)) }
            PRIVATE_V4.forEach { add("IP-CIDR,$it,DIRECT,no-resolve") }
            PRIVATE_V6.forEach { add("IP-CIDR6,$it,DIRECT,no-resolve") }
            if (settings.iranDirect) {
                add("DOMAIN-SUFFIX,ir,DIRECT")
                if (geo.geosite) add("GEOSITE,category-ir,DIRECT")
                if (geo.geoip) add("GEOIP,IR,DIRECT")
            }
            add("MATCH,$main")
        }

        private fun toMain(rule: String, main: String): String {
            val parts = rule.split(',')
            return if (parts.getOrNull(2) == PROXY) (parts.take(2) + main + parts.drop(3)).joinToString(",") else rule
        }

        private fun isPlainIp(server: String): Boolean = server.all { it.isDigit() || it == '.' } || (':' in server && '/' !in server)
    }
}

private fun JsonArrayBuilder.addStrings(values: Collection<String>) = values.forEach { add(it) }
