package app.kankibox.app

import android.app.Application
import android.app.Service
import android.content.Context
import android.os.Build
import app.kankibox.core.CoreApi
import app.kankibox.core.NativeTransport
import app.kankibox.core.RpcClient
import app.kankibox.importer.Importer
import app.kankibox.importer.SubscriptionFetcher
import app.kankibox.store.KeystoreSealer
import app.kankibox.store.Library
import app.kankibox.store.StateStore
import app.kankibox.vpn.CoreController
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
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

    companion object {
        const val USER_AGENT = "KankiBox/${CoreApi.CLIENT_VERSION}"
    }
}

class KankiApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        check(graph.home.isDirectory || graph.home.mkdirs()) { "Cannot create ${graph.home}" }
    }
}

val Context.graph: AppGraph get() = (applicationContext as KankiApp).graph

val Service.graph: AppGraph get() = (application as KankiApp).graph
