package app.kankibox.e2e

import app.kankibox.app.Diagnostics
import app.kankibox.core.CoreApi
import app.kankibox.core.RpcClient
import app.kankibox.editor.ProxyForms
import app.kankibox.importer.ImportResult
import app.kankibox.importer.Importer
import app.kankibox.model.CoreOptions
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.AppState
import app.kankibox.ui.ExitInfo
import app.kankibox.ui.MainViewModel
import app.kankibox.util.Redact
import app.kankibox.vpn.CoreController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The whole pipe against the real core: share links → core decoding → hardening → runtime profile →
 * `config.apply` → `engine.start` → real delay tests and a real request through each server.
 * Runs when `scripts/e2e-local.sh` provides the core binary, live test servers and their links;
 * skipped otherwise (it needs servers, so it is not part of the unit-test gate).
 */
class CoreEndToEndTest {
    @get:Rule val temp = TemporaryFolder()

    private val binary = System.getenv("KB_E2E_CONCORD")?.let(::File)
    private val inputs = System.getenv("KB_E2E_INPUTS")?.let(::File)
    private val target = System.getenv("KB_E2E_URL")
    private val expected = System.getenv("KB_E2E_EXIT")?.let(::ExitInfo)

    @Test
    fun `imported links connect through the real core`() = runBlocking {
        assumeTrue("set by scripts/e2e-local.sh", binary != null && inputs != null && target != null && expected != null)
        // The script keeps the core's home (its log and applied profile) next to the server logs.
        val home = System.getenv("KB_E2E_HOME")?.let(::File) ?: temp.newFolder("home")
        IpcTransport(binary!!, home).use { transport ->
            val core = CoreApi(RpcClient(transport), home.path, 0)
            core.ensureReady()

            val importer = Importer(core, home)
            val results = inputs!!.listFiles()!!.sorted().map { file ->
                val result = importer.import(file.readText(), file.nameWithoutExtension)
                assertTrue("${file.name}: ${result.skipped}", result.skipped.isEmpty())
                file to result
            }
            val imported = results.filter { it.second.profile == null }.flatMap { it.second.proxies }
            val nodes = imported.mapIndexed { i, item -> Node("n$i", item.proxy["name"]!!.jsonPrimitive.content, item.proxy, link = item.link) }
            println("e2e: ${nodes.size} servers: " + nodes.joinToString { "${it.name}=${it.protocolSummary()}" })
            nodes.filter { it.security == "reality" }.forEach { node ->
                assertTrue(node.name, node.proxy["reality-opts"]!!.jsonObject["support-x25519mlkem768"]!!.jsonPrimitive.boolean)
            }

            // Every server typed again into its form from nothing, as by a user copying it by hand:
            // the form alone must reach it, and the editor's save path must let it through.
            val typed = nodes.mapNotNull { node ->
                val form = ProxyForms.of(node.type) ?: return@mapNotNull null
                val proxy = importer.prepare(form.build(form.valuesOf(node.proxy), buildJsonObject { put("name", "typed ${node.name}") }))
                Node("t-${node.id}", "typed ${node.name}", proxy)
            }
            assertEquals("every imported type has a form", nodes.size, typed.size)

            val settings = Settings(selectedNodeId = nodes.first().id, testUrl = target!!, delayTimeoutMs = 8000)
            val controller = CoreController(core, home)
            // Settings are read by the core before they are saved: a value it refuses is named, a good one passes.
            assertEquals(emptyList<String>(), controller.check(AppState(nodes = nodes, settings = settings)))
            val refused = controller.check(AppState(nodes = nodes, settings = settings.copy(core = CoreOptions(fakeIpRange = "198.18.0.1/40"))))
            println("e2e: refused settings: $refused")
            assertTrue("a fake-IP range the core cannot use is refused", refused.isNotEmpty())

            val profile = controller.apply(AppState(nodes = nodes, settings = settings))
            // What the core has in force is what the settings say, not its defaults: it reads them from the overlay.
            val general = core.general()
            assertEquals(settings.routing.name.lowercase(), general["mode"]!!.jsonPrimitive.content)
            assertEquals(settings.ipv6, general["ipv6"]!!.jsonPrimitive.boolean)
            assertEquals(settings.core.unifiedDelay, general["unifiedDelay"]!!.jsonPrimitive.boolean)
            assertEquals(settings.core.tcpConcurrent, general["tcpConcurrent"]!!.jsonPrimitive.boolean)
            assertEquals(settings.sniffing, general["sniffing"]!!.jsonPrimitive.boolean)
            // The diagnostics file: what this core build runs and has in force, and a log that echoes every link with none of it left.
            val capabilities = core.capabilities()
            val coreTypes = capabilities["proxyTypes"]!!.jsonArray.map { it.jsonPrimitive.content.lowercase() }.toSet()
            assertEquals("every type with a form runs in the core", emptySet<String>(), ProxyForms.types.toSet() - coreTypes)
            val links = inputs!!.listFiles()!!.sorted().joinToString("\n") { "import ${it.name}: ${it.readText()}" }
            val diagnostics = Diagnostics.render("e2e", Result.success(capabilities), Result.success(general), AppState(nodes = nodes, settings = settings), links)
            nodes.forEach { node ->
                val secrets = listOfNotNull(node.link) + Diagnostics.secretsOf(AppState(nodes = listOf(node))).filter { it.length >= Redact.MIN_KNOWN }
                secrets.forEach { secret -> assertTrue("${node.name}: ${secret.take(4)}… left in diagnostics", secret !in diagnostics) }
            }
            println("e2e: diagnostics ${diagnostics.length} chars, core runs ${coreTypes.size} proxy types")
            core.startEngine()
            val logs = launch(Dispatchers.IO) { core.watchLogs("debug").collect { println("e2e: core ${it.level} ${it.text}") } }
            try {
                println("e2e: applied, engine started")
                val delays = withTimeout(60_000) {
                    core.delayRun(profile.nameOf.values.toList(), target, 8000, 4).onEach { println("e2e: delay $it") }.toList()
                }.associate { it.proxy to it.value }
                nodes.forEach { node ->
                    val delay = delays[profile.nameOf.getValue(node.id)]
                    assertTrue("${node.name} (${node.protocolSummary()}): delay $delay", delay != null && delay > 0)
                }

                nodes.forEach { node ->
                    controller.select(AppState(nodes = nodes, settings = settings.copy(selectedNodeId = node.id)))
                    val body = core.probeOutboundIp(RuntimeProfile.PROXY, listOf(target), 8000).getOrThrow()
                    assertEquals("${node.name} exit", expected, MainViewModel.parseTrace(body))
                    // The home screen's connection test: a delay test of the main group reaches its pick.
                    val check = core.delayTest(RuntimeProfile.PROXY, target, 8000)
                    assertTrue("${node.name} connection test: ${check.value}", check.value > 0)
                }

                // Sharing a server imported without a link: the core writes one that decodes back to it.
                val links = core.encodeLinks(nodes.map { it.proxy })
                assertEquals(nodes.size, links.size)
                val decoded = core.decodeLinks(links.filter(String::isNotBlank))
                assertTrue("encoded links decode: $links", decoded.isNotEmpty() && decoded.all { it.size == 1 })

                val traffic = withTimeout(10_000) { core.watchTraffic().first { it.totalDown > 0 } }
                assertTrue(traffic.totalDown > 0)

                // The typed copies on their own: two tunnels with one WireGuard key take turns at the server.
                val typedProfile = controller.apply(AppState(nodes = typed, settings = settings.copy(selectedNodeId = typed.first().id)))
                val typedDelays = withTimeout(60_000) {
                    core.delayRun(typedProfile.nameOf.values.toList(), target, 8000, 4).onEach { println("e2e: typed $it") }.toList()
                }.associate { it.proxy to it.value }
                typed.forEach { node ->
                    val delay = typedDelays[typedProfile.nameOf.getValue(node.id)]
                    assertTrue("${node.name} (${node.protocolSummary()}): delay $delay", delay != null && delay > 0)
                }

                clashProfile(core, controller, results.map { it.second }, nodes, settings)
                core.stopEngine()
            } finally {
                // Stop watching before the transport closes, so a failure is reported as itself.
                logs.cancelAndJoin()
            }
        }
    }

    /**
     * A Clash profile runs whole: its own groups and rules (with KankiBox's first), the user's picks
     * reach the core live, and a pick of a server that is gone is left out instead of failing.
     */
    private suspend fun clashProfile(core: CoreApi, controller: CoreController, results: List<ImportResult>, others: List<Node>, settings: Settings) {
        val clash = results.single { it.profile != null }
        val profile = clash.profile!!
        assertEquals(listOf("🚀 Proxy", "♻️ Auto", "🎯 Manual"), profile.groupNames)
        val subscription = Subscription("clash", "Clash", url = "", profile = profile, picks = mapOf("🎯 Manual" to "Gone"))
        val own = clash.proxies.mapIndexed { i, item -> Node("c$i", item.proxy["name"]!!.jsonPrimitive.content, item.proxy, "clash") }
        assertEquals(listOf("Trojan YAML", "SS YAML"), own.map(Node::profileName))
        val state = AppState(nodes = others + own, subscriptions = listOf(subscription), settings = settings.copy(selectedNodeId = own.first().id))

        val running = controller.apply(state)
        println("e2e: clash profile applied, main ${running.main}, left out ${running.dropped}")
        assertEquals("clash", running.profileId)
        assertEquals("🚀 Proxy", running.main)
        assertEquals(setOf("c0", "c1") + others.map(Node::id), running.nameOf.keys)
        val viaProfile = core.delayTest(running.main, target!!, 8000)
        assertTrue("profile main group: ${viaProfile.value}", viaProfile.value > 0)
        assertEquals(expected, MainViewModel.parseTrace(core.probeOutboundIp(running.main, listOf(target), 8000).getOrThrow()))

        own.forEach { node ->
            val picked = state.copy(subscriptions = listOf(subscription.copy(picks = profile.picksTo(node.profileName)!!)))
            controller.select(picked)
            val groups = withTimeout(10_000) { core.watchGroups().first { it["🎯 Manual"]?.now == node.profileName } }
            assertEquals("🎯 Manual", groups.getValue("🚀 Proxy").now)
            assertEquals(listOf("Trojan YAML", "SS YAML"), groups.getValue("♻️ Auto").members)
            val check = core.delayTest(running.main, target, 8000)
            assertTrue("${node.name} through the profile: ${check.value}", check.value > 0)
        }

        // Every server outside the profile is tested on its own while the profile runs: the test
        // provider carries them, and no group of the profile reaches them.
        val outside = others.associateBy { running.nameOf.getValue(it.id) }
        val tested = withTimeout(60_000) { core.delayRun(outside.keys.toList(), target, 8000, 4).toList() }.associate { it.proxy to it.value }
        outside.forEach { (name, node) ->
            val delay = tested[name]
            assertTrue("${node.name} tested beside the profile: $delay (all: $tested)", delay != null && delay > 0)
        }
        val groups = withTimeout(10_000) { core.watchGroups().first() }
        assertTrue(groups.values.none { group -> group.members.any(outside::containsKey) })

        // Selecting a server outside the profile goes back to KankiBox's own shape.
        controller.select(state.copy(settings = settings.copy(selectedNodeId = others.first().id)))
        assertEquals(RuntimeProfile.PROXY, controller.current?.main)
    }

    private fun Node.protocolSummary() = "$type/$transport/$security"
}
