package app.kankibox.app

import app.kankibox.importer.ImportException
import app.kankibox.importer.Importer
import app.kankibox.importer.SubscriptionFetcher
import app.kankibox.model.Subscription
import app.kankibox.store.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Downloads and refreshes subscriptions; one refresh at a time, so two taps never double the servers. */
class Subscriptions(private val library: Library, private val importer: Importer, private val fetcher: SubscriptionFetcher) {
    private val lock = Mutex()

    /** Adds the subscription at [url] and loads its servers; returns how many were added. */
    suspend fun add(name: String, url: String): Int {
        SubscriptionFetcher.validate(url)
        val subscription = library.addSubscription(name, url)
        return refresh(subscription.id)
    }

    /** @throws ImportException with a readable message; the error is also kept on the subscription. */
    suspend fun refresh(id: String): Int = lock.withLock {
        val subscription = library.state.value.subscriptions.firstOrNull { it.id == id } ?: throw ImportException("This subscription was removed")
        if (subscription.isLocal) throw ImportException("This profile came from a file; import the file again to update it")
        try {
            val fetched = withContext(Dispatchers.IO) { fetcher.fetch(subscription.url) }
            val result = importer.import(fetched.body, subscription.name)
            library.refreshed(id, fetched, result.proxies, result.profile)
            result.proxies.size
        } catch (error: ImportException) {
            library.refreshFailed(id, error.message.orEmpty())
            throw error
        }
    }

    /** Refreshes every subscription that is due; returns the ones that failed with why. */
    suspend fun refreshDue(now: Long = System.currentTimeMillis()): Map<Subscription, String> {
        val failed = mutableMapOf<Subscription, String>()
        library.state.value.subscriptions
            .filter { !it.isLocal && it.autoUpdateHours > 0 && now - it.updatedAt >= it.autoUpdateHours * HOUR_MS }
            .forEach { subscription ->
                try {
                    refresh(subscription.id)
                } catch (error: ImportException) {
                    failed[subscription] = error.message.orEmpty()
                }
            }
        return failed
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
