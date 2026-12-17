package app.kankibox.core

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen

/**
 * A watch that outlives the core's protocol events: a resync asks the client to subscribe again
 * (bounded), and a watch that still fails ends with a log line instead of taking down its owner.
 */
fun <T> Flow<T>.resubscribing(name: String): Flow<T> =
    retryWhen { cause, attempt -> cause is StreamResyncException && attempt < MAX_RESUBSCRIBE }
        .catch { error ->
            if (error !is CoreCallException && error !is CoreUnavailableException && error !is StreamResyncException) throw error
            Log.w("KankiBox", "core: $name watch ended: ${error.message}")
        }

private const val MAX_RESUBSCRIBE = 5L
