package app.kankibox.vpn

import android.util.Log
import app.kankibox.core.CoreApi
import app.kankibox.model.Subscription
import app.kankibox.profile.GeoFiles
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.AppState
import app.kankibox.store.activeProfile
import app.kankibox.store.writeAtomically
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The one owner of what the core runs. Every apply goes through [apply], under one lock, so the
 * profile on disk, the profile in the core and [current] always agree.
 */
class CoreController(private val core: CoreApi, private val home: File) {
    private val lock = Mutex()

    @Volatile var current: RuntimeProfile? = null
        private set

    /** Builds the profile from [state], writes it and hands it to the core, live: no reconnect. */
    suspend fun apply(state: AppState): RuntimeProfile = lock.withLock { install(state, state.activeProfile()) }

    /**
     * Every server in KankiBox's own shape, whatever is selected: what a delay test needs while
     * nothing runs, since a Clash profile carries only its own servers.
     */
    suspend fun applyAll(state: AppState): RuntimeProfile = lock.withLock { install(state, null) }

    /**
     * Brings the running core to the selection in [state] without touching other connections:
     * the picks change live, or the profile is applied again when another Clash profile (or none)
     * runs now.
     */
    suspend fun select(state: AppState) = lock.withLock {
        val running = current ?: return@withLock
        val active = state.activeProfile()
        if (running.profileId != active?.id) {
            install(state, active)
            return@withLock
        }
        running.selection(state).forEach { (group, member) -> core.select(group, member) }
    }

    private suspend fun install(state: AppState, active: Subscription?): RuntimeProfile {
        val profile = RuntimeProfile.build(state.settings, state.nodes, geoFiles(), active)
        if (profile.dropped.isNotEmpty()) {
            Log.i(TAG, "profile: ${profile.dropped.size} parts left out, e.g. ${profile.dropped.take(LOGGED_DROPS).joinToString("; ")}")
        }
        File(home, PROFILE).writeAtomically(profile.json.toString().toByteArray())
        val settings = state.settings
        core.applyConfig(PROFILE, profile.selection(state), settings.testUrl, settings.delayTimeoutMs.toLong())
        current = profile
        return profile
    }

    fun geoFiles(): GeoFiles {
        val names = home.list()?.map(String::lowercase)?.toSet().orEmpty()
        return GeoFiles(geoip = GEOIP_NAMES.any(names::contains), geosite = GEOSITE_NAMES.any(names::contains))
    }

    companion object {
        const val PROFILE = "config.yaml"
        private const val TAG = "KankiBox"
        private const val LOGGED_DROPS = 5

        /** The names the core looks for, as `crates/rules/src/geo/mod.rs` lists them. */
        private val GEOIP_NAMES = listOf("country.mmdb", "geoip.db", "geoip.metadb")
        private val GEOSITE_NAMES = listOf("geosite.dat")
    }
}
