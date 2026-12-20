package app.kankibox.util

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import app.kankibox.store.writeAtomically
import java.io.File
import java.io.IOException

/** The diagnostics as a file to send: one file in the cache, replaced each time, shared through a content URI. */
object LogFile {
    private const val DIR = "logs"
    private const val NAME = "kankibox-diagnostics.txt"
    private const val AUTHORITY_SUFFIX = ".logs"

    /** @throws IOException when the cache cannot be written. */
    fun write(context: Context, text: String): Uri {
        val dir = File(context.cacheDir, DIR)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create the log folder")
        val file = File(dir, NAME)
        file.writeAtomically(text.toByteArray())
        return FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
    }
}
