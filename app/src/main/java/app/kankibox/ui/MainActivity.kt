package app.kankibox.ui

import android.Manifest
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.kankibox.model.Language
import app.kankibox.ui.theme.KankiTheme
import app.kankibox.ui.theme.ThemeMode

/** The single activity: hosts the Compose UI and owns the system prompts (VPN, notifications). */
class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) model.connect() else model.permissionDenied()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(UiPrefs.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        askNotifications()
        setContent {
            var theme by remember { mutableStateOf(UiPrefs.theme(this)) }
            val dark = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Status and navigation bar icons follow the app's theme, not the system's.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            KankiTheme(dark) {
                KankiApp(
                    model,
                    onConnect = ::connect,
                    ui = UiChoices(theme, { choice -> UiPrefs.saveTheme(this, choice); theme = choice }, UiPrefs.language(this), ::setLanguage),
                )
            }
        }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /**
     * Links, shared text and opened files wait for the user to confirm them: any app can send
     * them, and a server or subscription must never be added behind the user's back. The tile's
     * request connects.
     */
    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_CONNECT -> connect()
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { model.offerImport(PendingImport.Text(it)) }
            Intent.ACTION_VIEW -> intent.data?.let { data ->
                model.offerImport(if (data.scheme == "content" || data.scheme == "file") PendingImport.File(data) else PendingImport.Link(data))
            }
        }
        intent?.action = null
    }

    private fun connect() {
        val ask = VpnService.prepare(this)
        if (ask == null) model.connect() else vpnPermission.launch(ask)
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun setLanguage(language: Language) {
        UiPrefs.saveLanguage(this, language)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSystemService(LocaleManager::class.java).applicationLocales =
                language.tag?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
        } else {
            recreate()
        }
    }

    companion object {
        const val ACTION_CONNECT = "app.kankibox.CONNECT"
    }
}
