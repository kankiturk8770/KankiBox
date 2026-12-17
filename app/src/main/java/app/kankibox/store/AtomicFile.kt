package app.kankibox.store

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Writes [bytes] so that a crash or power loss leaves either the old file or the new one, never half. */
fun File.writeAtomically(bytes: ByteArray) {
    val dir = parentFile ?: throw IOException("No directory for $path")
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.path}")
    val temp = File(dir, ".$name.tmp")
    try {
        FileOutputStream(temp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!temp.renameTo(this)) throw IOException("Cannot replace $path")
    } catch (error: IOException) {
        if (temp.exists() && !temp.delete()) temp.deleteOnExit()
        throw error
    }
}
