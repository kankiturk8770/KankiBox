package app.kankibox.vpn

import app.kankibox.core.CoreApi
import app.kankibox.profile.GeoFiles
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.AppState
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
    suspend fun apply(state: AppState): RuntimeProfile = lock.withLock {
        val geo = geoFiles()
        val profile = RuntimeProfile.build(state.settings, state.nodes, geo)
        val file = File(home, PROFILE)
        file.writeAtomically(profile.json.toString().toByteArray())
        val settings = state.settings
        // The core opens the path as given, from the app process's working directory (`/`): absolute only.
        val warnings = core.applyConfig(file.absolutePath, profile.selection(settings), settings.testUrl, settings.delayTimeoutMs.toLong())
        AppLog.i(
            "core: profile applied: ${state.nodes.size} servers, mode ${settings.routing}, selected ${profile.selection(settings)[RuntimeProfile.PROXY] ?: "none"}, " +
                "geoip ${geo.geoip}, geosite ${geo.geosite}, ${warnings.size} warnings",
        )
        // A quarantined server is one the core refused to run: the user must see why.
        warnings.forEach { AppLog.w("core: profile ${it.level} ${it.code.orEmpty()} ${it.path}: ${it.message}") }
        current = profile
        profile
    }

    /** Switches the main group to [nodeId] in the running core, without touching connections to others. */
    suspend fun select(nodeId: String?, auto: Boolean) {
        val profile = current ?: return
        val target = profile.target(nodeId, auto) ?: return
        core.select(RuntimeProfile.PROXY, target)
    }

    fun geoFiles(): GeoFiles {
        val names = home.list()?.map(String::lowercase)?.toSet().orEmpty()
        return GeoFiles(geoip = GEOIP_NAMES.any(names::contains), geosite = GEOSITE_NAMES.any(names::contains))
    }

    companion object {
        const val PROFILE = "config.yaml"

        /** The names the core looks for, as `crates/rules/src/geo/mod.rs` lists them. */
        private val GEOIP_NAMES = listOf("country.mmdb", "geoip.db", "geoip.metadb")
        private val GEOSITE_NAMES = listOf("geosite.dat")
    }
}
