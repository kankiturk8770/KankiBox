package app.kankibox.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.edit
import app.kankibox.R
import app.kankibox.model.Language
import app.kankibox.ui.theme.ThemeMode
import java.util.Locale

/**
 * The UI language and theme, kept in plain preferences: they are needed before the sealed state
 * loads, to draw the first frame in the right language and colors. Neither is a secret.
 */
object UiPrefs {
    private const val FILE = "ui"
    private const val LANGUAGE = "language"
    private const val THEME = "theme"

    fun saveLanguage(context: Context, language: Language) {
        prefs(context).edit { putString(LANGUAGE, language.name) }
    }

    fun language(context: Context): Language {
        val name = prefs(context).getString(LANGUAGE, null)
        return Language.entries.firstOrNull { it.name == name } ?: Language.SYSTEM
    }

    fun saveTheme(context: Context, theme: ThemeMode) {
        prefs(context).edit { putString(THEME, theme.name) }
    }

    fun theme(context: Context): ThemeMode {
        val name = prefs(context).getString(THEME, null)
        return ThemeMode.entries.firstOrNull { it.name == name } ?: ThemeMode.SYSTEM
    }

    /** Below Android 13 the app applies its language itself. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = language(base).tag ?: return base
        val config = Configuration(base.resources.configuration)
        val locale = Locale.forLanguageTag(tag)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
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

val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }
