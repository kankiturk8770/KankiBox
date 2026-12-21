package app.kankibox.app

import android.app.Application
import android.app.Service
import android.content.Context
import android.os.Build
import app.kankibox.BuildConfig
import app.kankibox.core.CoreApi
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.core.NativeTransport
import app.kankibox.core.RpcClient
import app.kankibox.core.resubscribing
import app.kankibox.importer.Importer
import app.kankibox.importer.SubscriptionFetcher
import app.kankibox.store.KeystoreSealer
import app.kankibox.store.Library
import app.kankibox.store.StateStore
import app.kankibox.util.AppLog
import app.kankibox.vpn.CoreController
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import java.io.File

/** The app's single instances, made once per process. Nothing else creates them. */
class AppGraph(context: Context) {
    /** Lives as long as the process: for work that must finish even when a screen or the service goes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val home = File(context.filesDir, "core")
    val store = StateStore(File(context.filesDir, "state.bin"), KeystoreSealer(), Dispatchers.IO)
    val library = Library(store)
    val core = CoreApi(RpcClient(NativeTransport), home.path, Build.VERSION.SDK_INT)
    val controller = CoreController(core, home)
    val importer = Importer(core, home)
    val subscriptions = Subscriptions(library, importer, SubscriptionFetcher(USER_AGENT))
    val vpnState = MutableStateFlow<VpnState>(VpnState.Idle)
    val delays = Delays(core, controller, store, vpnState)

    /**
     * Keeps the core's log in [AppLog] for the whole process, at the level chosen in settings, so
     * what happened before a failure is there when the user opens the log. The core's stream ends
     * with its session, so it is followed again on every connect and disconnect.
     */
    fun followCoreLog() = scope.launch {
        store.ensureLoaded()
        combine(store.state.map { it.settings.logLevel }, vpnState.map { it::class }) { level, phase -> level to phase }
            .distinctUntilChanged()
            .collectLatest { (level, _) ->
                try {
                    core.ensureReady()
                    core.watchLogs(level).resubscribing("log").collect { AppLog.core(it.level, it.text) }
                } catch (error: CoreCallException) {
                    AppLog.e("log: the core's log cannot be followed", error)
                } catch (error: CoreUnavailableException) {
                    AppLog.e("log: the core's log cannot be followed", error)
                } catch (error: SerializationException) {
                    AppLog.e("log: the core sent a log line this app cannot read", error)
                }
            }
    }

    companion object {
        const val USER_AGENT = "KankiBox/${BuildConfig.VERSION_NAME}"
    }
}

/** App version, Android version, device and ABI: the first line of every shared log. */
fun describeDevice(): String =
    "KankiBox ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE}), Concord ${CoreApi.CORE_VERSION}, " +
        "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}"

class KankiApp : Application() {
    lateinit var graph: AppGraph
        private set

    private companion object {
        const val CRASH_FILE = "last-crash.txt"
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.captureCrashes(File(filesDir, CRASH_FILE))
        graph = AppGraph(this)
        check(graph.home.isDirectory || graph.home.mkdirs()) { "Cannot create ${graph.home}" }
        AppLog.i("app: ${describeDevice()}")
        graph.followCoreLog()
    }
}

val Context.graph: AppGraph get() = (applicationContext as KankiApp).graph

val Service.graph: AppGraph get() = (application as KankiApp).graph
