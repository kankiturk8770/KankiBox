package app.kankibox.ui

import android.Manifest
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.edit
import app.kankibox.R
import app.kankibox.model.Language
import app.kankibox.ui.theme.KankiTheme
import java.util.Locale

/** The single activity: hosts the Compose UI and owns the system prompts (VPN, notifications). */
class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) model.connect() else model.permissionDenied()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LanguagePrefs.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        askNotifications()
        setContent {
            KankiTheme {
                KankiApp(model, onConnect = ::connect, onLanguage = ::setLanguage)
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
        LanguagePrefs.save(this, language)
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

/** The UI language, kept in plain preferences because it is needed before anything else loads. */
object LanguagePrefs {
    private const val FILE = "ui"
    private const val KEY = "language"

    fun save(context: Context, language: Language) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(KEY, language.name) }
    }

    fun load(context: Context): Language {
        val name = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        return Language.entries.firstOrNull { it.name == name } ?: Language.SYSTEM
    }

    /** Below Android 13 the app applies its language itself. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = load(base).tag ?: return base
        val config = Configuration(base.resources.configuration)
        val locale = Locale.forLanguageTag(tag)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

val Language.tag: String?
    get() = when (this) {
        Language.SYSTEM -> null
        Language.FA -> "fa"
        Language.EN -> "en"
    }

/** The string the UI shows for a language, in that language. */
fun Language.label(context: Context): String = when (this) {
    Language.SYSTEM -> context.getString(R.string.language_system)
    Language.FA -> "فارسی"
    Language.EN -> "English"
}
