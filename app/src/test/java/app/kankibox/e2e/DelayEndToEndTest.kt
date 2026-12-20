package app.kankibox.e2e

import app.kankibox.core.CoreApi
import app.kankibox.core.RpcClient
import app.kankibox.importer.Importer
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.AppState
import app.kankibox.vpn.CoreController
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/**
 * Delay tests through the real core against far servers (`scripts/e2e-local.sh` puts a relay that
 * adds a round trip in front of them): the number is v2rayNG's real delay, one request on a warm
 * connection, so about one round trip, never the cold dial, handshakes and first request. The same
 * servers come in twice, pasted and as a panel's base64 subscription body with CRLF lines, and
 * must be read the same and answer the same, before connecting and while the engine runs.
 */
class DelayEndToEndTest {
    @get:Rule val temp = TemporaryFolder()

    private val binary = System.getenv("KB_E2E_CONCORD")?.let(::File)
    private val lag = System.getenv("KB_E2E_LAG")?.let(::File)
    private val rtt = System.getenv("KB_E2E_LAG_RTT")?.toIntOrNull()
    private val target = System.getenv("KB_E2E_URL")

    @Test
    fun `delays are one warm round trip, from a subscription as by hand`() = runBlocking {
        assumeTrue("set by scripts/e2e-local.sh", binary != null && lag != null && rtt != null && target != null)
        val home = temp.newFolder("home")
        IpcTransport(binary!!, home).use { transport ->
            val core = CoreApi(RpcClient(transport), home.path, 0)
            core.ensureReady()
            val importer = Importer(core, home)

            val links = File(lag, "links.txt").readText()
            val pasted = importer.import(links)
            val body = Base64.getEncoder().encodeToString(links.trim().lines().joinToString("\r\n").toByteArray())
            val subscribed = importer.import(body, "sub-1")
            assertEquals("a subscription is read as the same links pasted", pasted.proxies.map { it.proxy }, subscribed.proxies.map { it.proxy })

            val subscription = Subscription("s1", "sub-1", url = "https://sub.example.com/token")
            val nodes = pasted.proxies.mapIndexed { i, item -> Node("m$i", item.proxy["name"]!!.jsonPrimitive.content, item.proxy, link = item.link) } +
                subscribed.proxies.mapIndexed { i, item -> Node("s$i", item.proxy["name"]!!.jsonPrimitive.content, item.proxy, subscription.id, link = item.link) }
            val state = AppState(
                nodes = nodes,
                subscriptions = listOf(subscription),
                settings = Settings(selectedNodeId = nodes.first().id, testUrl = target!!, delayTimeoutMs = 8000),
            )
            val controller = CoreController(core, home)

            // Before connecting, as the server list's test runs then: every server applied, the engine stopped.
            val all = controller.applyAll(state)
            val general = core.general()
            println("e2e: lag core in force: $general")
            assertTrue("unified delay in force", general["unifiedDelay"]!!.jsonPrimitive.boolean)
            assertWarm("before connecting", core, all, nodes)

            val running = controller.apply(state)
            core.startEngine()
            try {
                assertWarm("while connected", core, running, nodes)
                val live = core.delayTest(RuntimeProfile.PROXY, target, 8000).value
                println("e2e: lag connection test $live ms (round trip $rtt ms)")
                assertTrue("connection test $live ms for a $rtt ms round trip", live in warm())
            } finally {
                core.stopEngine()
            }
        }
    }

    /** Each server's delay, tested as the app tests them (one `delay.run`, 16 at a time), is a warm round trip. */
    private suspend fun assertWarm(phase: String, core: CoreApi, profile: RuntimeProfile, nodes: List<Node>) {
        val delays = withTimeout(60_000) {
            core.delayRun(profile.nameOf.values.toList(), target!!, 8000, CONCURRENCY).toList()
        }.associate { it.proxy to it.value }
        nodes.forEach { node ->
            val delay = delays[profile.nameOf.getValue(node.id)]
            println("e2e: lag $phase ${node.group}/${node.name}: $delay ms (round trip $rtt ms)")
            assertTrue("$phase ${node.name}: $delay ms for a $rtt ms round trip", delay != null && delay in warm())
        }
    }

    /** One round trip, with room for the relay and the core; a cold dial with handshakes takes three or more. */
    private fun warm(): IntRange = rtt!! * 9 / 10..rtt * 8 / 5

    private companion object {
        const val CONCURRENCY = 16
    }
}
