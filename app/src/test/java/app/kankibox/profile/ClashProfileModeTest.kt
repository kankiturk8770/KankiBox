package app.kankibox.profile

import app.kankibox.importer.Hardening
import app.kankibox.model.ClashProfile
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.store.AppState
import app.kankibox.store.activeProfile
import app.kankibox.store.choice
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Clash profiles run whole: their groups, rules and providers, behind KankiBox's safety rules,
 * still loading when servers were deleted or providers left out. The built profiles are written to
 * `app/build/test-profiles/` for `scripts/check-profiles.sh` and the real core.
 */
class ClashProfileModeTest {
    private fun group(name: String, type: String, vararg members: String, extra: JsonObject.() -> JsonObject = { this }) = buildJsonObject {
        put("name", name)
        put("type", type)
        put("proxies", buildJsonArray { members.forEach { add(it) } })
        if (type != ClashProfile.SELECT) {
            put("url", "https://www.gstatic.com/generate_204")
            put("interval", 300)
        }
    }.extra()

    private val profile = ClashProfile(
        groups = listOf(
            group("🚀 Proxy", "select", "♻️ Auto", "🇩🇪 Manual", "DIRECT"),
            group("♻️ Auto", "url-test", "DE 1", "NL 1", "Gone"),
            group("🇩🇪 Manual", "select", "DE 1", "NL 1"),
            group("📺 Stream", "select", "🇩🇪 Manual", "Gone"),
            group("🗑 Empty", "select", "Gone"),
        ),
        rules = listOf(
            "DOMAIN-SUFFIX,netflix.com,📺 Stream",
            "AND,((DOMAIN-KEYWORD,video),(NETWORK,UDP)),📺 Stream",
            "RULE-SET,ads,REJECT",
            "RULE-SET,missing,REJECT",
            "DOMAIN,old.example.com,Deleted Group",
            "SUB-RULE,(NETWORK,tcp),web",
            "GEOIP,IR,DIRECT",
        ),
        subRules = mapOf("web" to listOf("DST-PORT,443,🚀 Proxy", "MATCH,DIRECT")),
        ruleProviders = mapOf(
            "ads" to buildJsonObject {
                put("type", "http"); put("behavior", "domain"); put("format", "text"); put("url", "https://example.com/ads.txt"); put("interval", 86400)
            },
        ),
    )

    private fun node(id: String, name: String, group: String, port: Int = 443, extra: JsonObject.() -> JsonObject = { this }) =
        Node(id, name, Hardening.apply(buildJsonObject {
            put("name", name); put("type", "trojan"); put("server", "203.0.113.10"); put("port", port); put("password", "p")
        }.extra(), keepName = true), group)

    private val subscription = Subscription("sub", "Panel", "https://example.com/sub", profile = profile)
    private val nodes = listOf(
        node("de", "DE 1", "sub", 443),
        node("nl", "NL 1", "sub", 8443) { JsonObject(this + ("dialer-proxy" to JsonPrimitive("DE 1"))) },
        node("manual", "Home", Node.MANUAL, 9443),
    )

    private fun write(name: String, built: RuntimeProfile) {
        val dir = File("build/test-profiles").apply { mkdirs() }
        File(dir, "$name.yaml").writeText(built.json.toString())
    }

    private fun rules(built: RuntimeProfile) = built.json["rules"]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `rules split at commas outside parentheses, and their targets are found`() {
        assertEquals(listOf("AND", "((DOMAIN,a),(NETWORK,UDP))", "Proxy"), ClashPlan.fields("AND,((DOMAIN,a),(NETWORK,UDP)),Proxy"))
        assertEquals("Proxy", ClashPlan.target("AND,((DOMAIN,a),(NETWORK,UDP)),Proxy"))
        assertEquals("DIRECT", ClashPlan.target("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve"))
        assertEquals("Final", ClashPlan.target("MATCH,Final"))
        assertNull(ClashPlan.target("DOMAIN,only-a-payload"))
    }

    @Test
    fun `the main group is the MATCH target, and picks lead to a server through select groups`() {
        val withMatch = profile.copy(rules = profile.rules + "MATCH,📺 Stream")
        assertEquals("📺 Stream", withMatch.mainGroup)
        assertEquals("🚀 Proxy", profile.mainGroup)
        assertEquals(mapOf("🚀 Proxy" to "🇩🇪 Manual", "🇩🇪 Manual" to "NL 1"), profile.picksTo("NL 1"))
        assertEquals(mapOf("🚀 Proxy" to "♻️ Auto"), profile.picksTo("♻️ Auto"))
        assertNull("no chain of select groups from the main group reaches it", profile.picksTo("Gone"))
        assertEquals("♻️ Auto", profile.resolve(emptyMap()))
        assertEquals("NL 1", profile.resolve(mapOf("🚀 Proxy" to "🇩🇪 Manual", "🇩🇪 Manual" to "NL 1")))
        assertEquals("♻️ Auto", profile.resolve(mapOf("🚀 Proxy" to "not a member")))
    }

    @Test
    fun `a profile runs with its own groups and rules behind KankiBox's first rules, and gone parts left out`() {
        val settings = Settings(selectedNodeId = "nl", blockAds = true, customRules = listOf("DOMAIN-SUFFIX,example.org,PROXY"))
        val state = AppState(nodes = nodes, subscriptions = listOf(subscription), settings = settings)
        assertEquals("sub", state.activeProfile()?.id)
        val built = RuntimeProfile.build(settings, nodes, GeoFiles(geoip = false, geosite = true), state.activeProfile())
        assertEquals("🚀 Proxy", built.main)
        assertEquals("sub", built.profileId)

        // The profile's servers under their names as written (the chain names its server), then
        // every other server under a test-only name, so it can be tested while this profile runs.
        val proxies = built.json["proxies"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("DE 1", "NL 1", "kankibox-test · Home"), proxies.map { it["name"]!!.jsonPrimitive.content })
        assertEquals("DE 1", proxies[1]["dialer-proxy"]!!.jsonPrimitive.content)
        assertEquals(mapOf("de" to "DE 1", "nl" to "NL 1", "manual" to "kankibox-test · Home"), built.nameOf)

        val groups = built.json["proxy-groups"]!!.jsonArray.associate { it.jsonObject["name"]!!.jsonPrimitive.content to it.jsonObject }
        fun members(name: String) = groups.getValue(name)["proxies"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("DE 1", "NL 1"), members("♻️ Auto"))
        assertEquals(listOf("🇩🇪 Manual"), members("📺 Stream"))
        assertEquals("a group with nothing left rejects, never goes direct", listOf("REJECT"), members("🗑 Empty"))
        assertEquals("global mode goes through the main group, not the core's DIRECT-first GLOBAL", listOf("🚀 Proxy"), members("GLOBAL"))
        assertTrue("no group names a test-only server", groups.values.none { RuntimeProfile.TEST_PREFIX in it.toString() })
        assertTrue("no rule names a test-only server", rules(built).none { RuntimeProfile.TEST_PREFIX in it })

        val rules = rules(built)
        assertEquals("GEOSITE,category-ads-all,REJECT", rules[0])
        assertEquals("the user's PROXY is the profile's main group", "DOMAIN-SUFFIX,example.org,🚀 Proxy", rules[1])
        assertTrue(rules.indexOf("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve") < rules.indexOf("DOMAIN-SUFFIX,netflix.com,📺 Stream"))
        assertTrue("AND,((DOMAIN-KEYWORD,video),(NETWORK,UDP)),📺 Stream" in rules)
        assertTrue("RULE-SET,ads,REJECT" in rules)
        assertTrue(rules.none { "missing" in it || "Deleted Group" in it })
        assertEquals("MATCH,🚀 Proxy", rules.last())
        assertEquals(1, rules.count { it.startsWith("MATCH") })
        assertTrue(built.json["sub-rules"]!!.jsonObject.containsKey("web"))
        assertTrue(built.json["rule-providers"]!!.jsonObject.containsKey("ads"))
        assertTrue(built.dropped.isNotEmpty())
        write("clash-profile", built)
    }

    @Test
    fun `a group taking every server leaves the test-only ones out`() {
        // A group that only takes providers still lists a server: the core needs `use` or `proxies`.
        fun includes(key: String, vararg members: String, extra: JsonObject.() -> JsonObject = { this }) =
            group("♻️ All $key", "url-test", *members) {
                JsonObject((if (members.isEmpty()) this - "proxies" else this) + (key to JsonPrimitive(true))).extra()
            }
        val wide = profile.copy(
            groups = profile.groups + listOf(
                includes("include-all"),
                includes("include-all-proxies") { JsonObject(this + ("exclude-filter" to JsonPrimitive("(?i)expired"))) },
                includes("include-all-providers", "DE 1"),
            ),
        )
        val state = AppState(nodes = nodes, subscriptions = listOf(subscription.copy(profile = wide)), settings = Settings(selectedNodeId = "de"))
        val built = RuntimeProfile.build(state.settings, nodes, GeoFiles(false, false), state.activeProfile())
        val groups = built.json["proxy-groups"]!!.jsonArray.associate { it.jsonObject["name"]!!.jsonPrimitive.content to it.jsonObject }
        fun excluded(name: String) = groups.getValue(name)["exclude-filter"]?.jsonPrimitive?.content
        assertEquals("^kankibox-test · ", excluded("♻️ All include-all"))
        assertEquals("(?i)expired`^kankibox-test · ", excluded("♻️ All include-all-proxies"))
        assertNull("providers never hold test-only servers", excluded("♻️ All include-all-providers"))
        assertNull(excluded("♻️ Auto"))
        write("clash-profile-include-all", built)
    }

    @Test
    fun `picks reach the core only where they are valid, and the choice follows them`() {
        val picks = mapOf("🚀 Proxy" to "🇩🇪 Manual", "🇩🇪 Manual" to "DE 1", "♻️ Auto" to "DE 1", "📺 Stream" to "Gone", "Nope" to "DE 1")
        val state = AppState(nodes = nodes, subscriptions = listOf(subscription.copy(picks = picks)), settings = Settings(selectedNodeId = "de"))
        val built = RuntimeProfile.build(state.settings, nodes, GeoFiles(false, false), state.activeProfile())
        assertEquals(mapOf("🚀 Proxy" to "🇩🇪 Manual", "🇩🇪 Manual" to "DE 1"), built.selection(state))
        val choice = state.choice()
        assertEquals("de", choice.node?.id)
        assertEquals("sub", choice.profile?.id)

        val auto = state.copy(subscriptions = listOf(subscription.copy(picks = mapOf("🚀 Proxy" to "♻️ Auto"))))
        assertNull(auto.choice().node)
        assertEquals("♻️ Auto", auto.choice().target)
    }

    @Test
    fun `with the profile off, or another server selected, KankiBox's own shape runs every server`() {
        val off = AppState(nodes = nodes, subscriptions = listOf(subscription.copy(useProfile = false)), settings = Settings(selectedNodeId = "de"))
        assertNull(off.activeProfile())
        val manual = AppState(nodes = nodes, subscriptions = listOf(subscription), settings = Settings(selectedNodeId = "manual"))
        assertNull(manual.activeProfile())
        val built = RuntimeProfile.build(manual.settings, nodes, GeoFiles(false, false), manual.activeProfile())
        assertEquals(RuntimeProfile.PROXY, built.main)
        assertNull(built.profileId)
        assertEquals(3, built.nameOf.size)
        // A chain to a server of the same subscription still names it.
        val nl = built.json["proxies"]!!.jsonArray.map { it.jsonObject }.first { it["name"]!!.jsonPrimitive.content == "NL 1" }
        assertEquals("DE 1", nl["dialer-proxy"]!!.jsonPrimitive.content)
        assertEquals(mapOf(RuntimeProfile.PROXY to "Home"), built.selection(manual))
        write("clash-profile-off", built)
    }
}
