package app.kankibox.vpn

import app.kankibox.core.CoreApi
import app.kankibox.model.Subscription
import app.kankibox.profile.GeoFiles
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.AppState
import app.kankibox.store.activeProfile
import app.kankibox.store.writeAtomically
import app.kankibox.util.AppLog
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
     * Every server in KankiBox's own shape, whatever is selected: what a delay test applies while
     * nothing runs, so no Clash profile's rules or groups are loaded just to time servers.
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

    /**
     * What the core finds wrong with the profile [state] would run, without running it: settings
     * are checked with this before they are saved, so a change the core refuses never lands.
     */
    suspend fun check(state: AppState): List<String> {
        val profile = RuntimeProfile.build(state.settings, state.nodes, geoFiles(), state.activeProfile())
        // Beside the real profile, so geo databases and providers resolve the same way.
        val file = File.createTempFile("check-", ".yaml", home)
        try {
            file.writeText(profile.json.toString())
            return core.validate(file.absolutePath)
        } finally {
            if (!file.delete()) AppLog.w("core: could not delete ${file.name}")
        }
    }

    private suspend fun install(state: AppState, active: Subscription?): RuntimeProfile {
        val geo = geoFiles()
        val profile = RuntimeProfile.build(state.settings, state.nodes, geo, active)
        val file = File(home, PROFILE)
        file.writeAtomically(profile.sections.toString().toByteArray())
        val settings = state.settings
        val selection = profile.selection(state)
        // The core opens the path as given, from the app process's working directory (`/`): absolute only.
        val warnings = core.applyConfig(file.absolutePath, profile.overlay, selection, settings.testUrl, settings.delayTimeoutMs.toLong())
        val shape = if (active != null) "clash profile '${active.name}'" else "${state.nodes.size} servers"
        AppLog.i(
            "core: profile applied: $shape, mode ${settings.routing}, selected ${selection[profile.main] ?: "none"}, " +
                "geoip ${geo.geoip}, geosite ${geo.geosite}, ${warnings.size} warnings",
        )
        if (profile.dropped.isNotEmpty()) {
            AppLog.i("core: ${profile.dropped.size} profile parts left out, e.g. ${profile.dropped.take(LOGGED_DROPS).joinToString("; ")}")
        }
        // A quarantined server is one the core refused to run: the user must see why.
        warnings.forEach { AppLog.w("core: profile ${it.level} ${it.code.orEmpty()} ${it.path}: ${it.message}") }
        current = profile
        return profile
    }

    fun geoFiles(): GeoFiles {
        val names = home.list()?.map(String::lowercase)?.toSet().orEmpty()
        return GeoFiles(geoip = GEOIP_NAMES.any(names::contains), geosite = GEOSITE_NAMES.any(names::contains))
    }

    companion object {
        /** The servers, groups and rules the app hands the core; `config.yaml` is the core's own working profile. */
        const val PROFILE = "profile.yaml"
        private const val LOGGED_DROPS = 5

        /** The names the core looks for, as `crates/rules/src/geo/mod.rs` lists them. */
        private val GEOIP_NAMES = listOf("country.mmdb", "geoip.db", "geoip.metadb")
        private val GEOSITE_NAMES = listOf("geosite.dat")
    }
}
