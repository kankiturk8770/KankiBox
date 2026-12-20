package app.kankibox.app

import app.kankibox.core.CoreApi
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.DelayResult
import app.kankibox.core.resubscribing
import app.kankibox.model.Settings
import app.kankibox.store.StateStore
import app.kankibox.util.AppLog
import app.kankibox.vpn.CoreController
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A server's last test: milliseconds, or why it did not answer. */
sealed interface Delay {
    data object Testing : Delay

    data class Ms(val value: Int) : Delay

    data object Timeout : Delay

    data object Failed : Delay
}

/** A core answer as a shown delay: milliseconds, a timeout, or a failure. */
fun DelayResult.toDelay(): Delay = when {
    value > 0 -> Delay.Ms(value)
    value == DelayResult.TIMEOUT -> Delay.Timeout
    else -> Delay.Failed
}

/**
 * Real delay tests through each server, the way v2rayNG measures them: a full HTTPS request to the
 * test URL through the server, timed on the second request of a kept-alive connection, so the
 * number is the server's round trip and not its handshake. A server that does not answer is tried
 * once more on a fresh connection before it counts as failed: one lost handshake on a filtered
 * network must not mark a working server dead.
 *
 * While disconnected the core gets every server first. While connected the running profile is
 * tested, and it holds every server (a Clash profile's others under test-only names no group
 * reaches). Each test dials its server straight from the core on a protected socket, never
 * through the running tunnel.
 */
class Delays(
    private val core: CoreApi,
    private val controller: CoreController,
    private val store: StateStore,
    private val vpnState: StateFlow<VpnState>,
) {
    private val lock = Mutex()
    private val results = MutableStateFlow<Map<String, Delay>>(emptyMap())
    val all: StateFlow<Map<String, Delay>> = results.asStateFlow()

    private val times = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** When each server's shown result came in (wall clock, epoch millis), for "last tested". */
    val testedAt: StateFlow<Map<String, Long>> = times.asStateFlow()

    /** Tests [ids] (all servers when null). A second tap while a test runs waits for it, never doubles it. */
    suspend fun test(ids: Set<String>? = null): String? = lock.withLock {
        val state = store.state.value
        val asked = state.nodes.filter { ids == null || it.id in ids }
        if (asked.isEmpty()) return null
        // While connected the running profile is tested: it names every server, a Clash profile included.
        val running = controller.current?.takeIf { vpnState.value is VpnState.Connected }
        val wanted = running?.let { profile -> asked.filter { it.id in profile.nameOf } } ?: asked
        if (wanted.isEmpty()) return null
        results.update { old -> old + wanted.associate { it.id to Delay.Testing } }
        try {
            val profile = running ?: controller.applyAll(state)
            val idOf = profile.nameOf.entries.associate { (id, name) -> name to id }
            val names = wanted.mapNotNull { profile.nameOf[it.id] }
            val missed = run(names, idOf, state.settings, last = false)
            if (missed.isNotEmpty()) run(missed, idOf, state.settings, last = true)
            val got = results.value.filterKeys { id -> wanted.any { it.id == id } }.values
            AppLog.i(
                "delay: tested ${wanted.size} servers: ${got.count { it is Delay.Ms }} answered, " +
                    "${got.count { it == Delay.Timeout }} timed out, ${got.count { it == Delay.Failed }} failed",
            )
            null
        } catch (error: CoreCallException) {
            AppLog.w("delay: test failed", error)
            error.message
        } catch (error: CoreUnavailableException) {
            AppLog.w("delay: test failed", error)
            error.message
        } finally {
            // Anything the core never answered for is a failure, not an endless spinner.
            val unanswered = results.value.filterValues { it == Delay.Testing }.keys
            results.update { old -> old.mapValues { (_, delay) -> if (delay == Delay.Testing) Delay.Failed else delay } }
            stamp(unanswered)
        }
    }

    /**
     * One `delay.run` over [names]. Answers are shown as they arrive; on the first attempt a server
     * that did not answer stays [Delay.Testing] and is returned for the retry.
     */
    private suspend fun run(names: List<String>, idOf: Map<String, String>, settings: Settings, last: Boolean): List<String> {
        core.delayRun(names, settings.testUrl, settings.delayTimeoutMs.toLong(), CONCURRENCY)
            .resubscribing("delay")
            .collect { result ->
                val id = idOf[result.proxy] ?: return@collect
                val delay = result.toDelay()
                if (delay is Delay.Ms || last) {
                    results.update { it + (id to delay) }
                    stamp(setOf(id))
                }
            }
        // Also a server the stream never reported, when it ended early.
        val now = results.value
        return names.filter { name -> idOf[name]?.let(now::get) == Delay.Testing }
    }

    /** Drops what is known of [ids], for servers whose definition changed: an old result would be about another server. */
    fun forget(ids: Set<String>) {
        results.update { it - ids }
        times.update { it - ids }
    }

    private fun stamp(ids: Set<String>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        times.update { old -> old + ids.associateWith { now } }
    }

    private companion object {
        const val CONCURRENCY = 16
    }
}
