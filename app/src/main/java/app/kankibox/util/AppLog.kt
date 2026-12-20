package app.kankibox.util

import android.util.Log
import app.kankibox.store.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The log users read and send: the app's own events (each connect step, imports, subscription
 * updates, network changes, every failure with its cause) and the core's log, in arrival order,
 * kept in memory for the whole process, plus the crash of the previous run if it crashed.
 *
 * Every line also goes to logcat. Callers log names, counts and reasons, never share links, keys,
 * passwords or subscription URLs.
 */
object AppLog {
    enum class Level { DEBUG, INFO, WARN, ERROR }

    enum class Source { APP, CORE }

    data class Line(val time: Long, val level: Level, val source: Source, val text: String)

    const val MAX_LINES = 3000
    private const val TAG = "KankiBox"
    private const val MAX_CRASH_CHARS = 16_000
    private const val MAX_CAUSES = 4

    private val lines = MutableStateFlow<List<Line>>(emptyList())
    val all: StateFlow<List<Line>> = lines.asStateFlow()

    fun d(text: String) = add(Level.DEBUG, Source.APP, text, null)

    fun i(text: String) = add(Level.INFO, Source.APP, text, null)

    fun w(text: String, error: Throwable? = null) = add(Level.WARN, Source.APP, text, error)

    fun e(text: String, error: Throwable? = null) = add(Level.ERROR, Source.APP, text, error)

    /** A line of the core's own log; [level] is the core's name for it. */
    fun core(level: String, text: String) = add(coreLevel(level), Source.CORE, text, null)

    fun clear() {
        lines.value = emptyList()
    }

    /**
     * Records an uncaught exception in [file] before the process dies, and shows the one a previous
     * run left there, so a crash the user saw can be read and sent afterwards.
     */
    fun captureCrashes(file: File) {
        if (file.exists()) {
            try {
                e("The previous run crashed:\n${file.readText()}")
            } catch (error: IOException) {
                w("log: cannot read the previous crash report", error)
            }
            if (!file.delete()) w("log: cannot remove the previous crash report")
        }
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file.writeAtomically("thread ${thread.name}: ${error.stackTraceToString()}".take(MAX_CRASH_CHARS).toByteArray())
            } catch (io: IOException) {
                Log.e(TAG, "log: cannot save the crash report", io)
            }
            next?.uncaughtException(thread, error)
        }
    }

    /**
     * Everything kept, oldest first, after [header] (app, Android and device), as text to share;
     * with [maxChars], only the newest lines that fit (the clipboard cannot take the whole log).
     */
    fun export(header: String, maxChars: Int = Int.MAX_VALUE): String {
        val kept = ArrayDeque<String>()
        var size = header.length + 1
        for (line in lines.value.asReversed()) {
            val text = format(line)
            if (size + text.length + 1 > maxChars) break
            kept.addFirst(text)
            size += text.length + 1
        }
        return buildString {
            appendLine(header)
            kept.forEach(::appendLine)
        }
    }

    fun format(line: Line): String =
        "${TIME.format(Instant.ofEpochMilli(line.time))} ${line.level.name.first()} ${if (line.source == Source.CORE) "core" else "app "} ${line.text}"

    /** An error as its type and message, with its causes: enough to find the failing step. */
    fun describe(error: Throwable): String = buildString {
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth < MAX_CAUSES) {
            if (depth > 0) append(" <- ")
            append(cause.javaClass.simpleName)
            cause.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            cause = cause.cause?.takeIf { it !== cause }
            depth++
        }
    }

    private fun add(level: Level, source: Source, text: String, error: Throwable?) {
        val full = if (error == null) text else "$text (${describe(error)})"
        if (source == Source.APP) {
            when (level) {
                Level.DEBUG -> Log.d(TAG, text, error)
                Level.INFO -> Log.i(TAG, text, error)
                Level.WARN -> Log.w(TAG, text, error)
                Level.ERROR -> Log.e(TAG, text, error)
            }
        }
        val line = Line(System.currentTimeMillis(), level, source, full)
        lines.update { old -> if (old.size < MAX_LINES) old + line else old.subList(old.size - MAX_LINES + 1, old.size) + line }
    }

    private fun coreLevel(level: String): Level = when (level.lowercase()) {
        "error", "fatal" -> Level.ERROR
        "warning", "warn" -> Level.WARN
        "debug", "trace" -> Level.DEBUG
        else -> Level.INFO
    }

    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
}
