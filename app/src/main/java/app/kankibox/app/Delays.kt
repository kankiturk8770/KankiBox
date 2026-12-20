package app.kankibox.app

import app.kankibox.core.CoreApi
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.resubscribing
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

/**
 * Real delay tests through each server (a full request to the test URL, not an ICMP ping). While
 * disconnected the core gets the current servers first; while connected it already has them.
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

    /** Tests [ids] (all servers when null). A second tap while a test runs waits for it, never doubles it. */
    suspend fun test(ids: Set<String>? = null): String? = lock.withLock {
        val state = store.state.value
        val wanted = state.nodes.filter { ids == null || it.id in ids }
        if (wanted.isEmpty()) return null
        results.update { old -> old + wanted.associate { it.id to Delay.Testing } }
        try {
            val profile = if (vpnState.value is VpnState.Connected) controller.current ?: controller.apply(state) else controller.apply(state)
            val idOf = profile.nameOf.entries.associate { (id, name) -> name to id }
            val names = wanted.mapNotNull { profile.nameOf[it.id] }
            val settings = state.settings
            core.delayRun(names, settings.testUrl, settings.delayTimeoutMs.toLong(), CONCURRENCY)
                .resubscribing("delay")
                .collect { result ->
                    val id = idOf[result.proxy] ?: return@collect
                    val delay = when {
                        result.value > 0 -> Delay.Ms(result.value)
                        result.value == TIMEOUT -> Delay.Timeout
                        else -> Delay.Failed
                    }
                    results.update { it + (id to delay) }
                }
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
            results.update { old -> old.mapValues { (_, delay) -> if (delay == Delay.Testing) Delay.Failed else delay } }
        }
    }

    private companion object {
        const val CONCURRENCY = 16
        const val TIMEOUT = -1
    }
}
