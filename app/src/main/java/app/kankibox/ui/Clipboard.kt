package app.kankibox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/** The app's one way to the clipboard. */
object Clipboard {
    fun read(context: Context): String? =
        context.getSystemService(ClipboardManager::class.java).primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()

    /** Copies [text], marked sensitive so Android 13+ does not preview server keys on screen. */
    fun copy(context: Context, text: String) {
        val clip = ClipData.newPlainText("KankiBox", text)
        clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
}
