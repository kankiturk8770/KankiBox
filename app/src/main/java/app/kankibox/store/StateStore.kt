package app.kankibox.store

import android.util.Log
import app.kankibox.core.CoreJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * The app's saved state. Reads once at start; every change goes through [update], which writes the
 * sealed file atomically before publishing the new state, so what is shown is what is on disk.
 */
class StateStore(private val file: File, private val sealer: Sealer, private val io: CoroutineDispatcher) {
    private val lock = Mutex()
    private val current = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = current.asStateFlow()

    /** Why the saved state could not be read at start, if it could not; it was then set aside. */
    @Volatile var loadProblem: String? = null
        private set

    @Volatile private var loaded = false

    /** Reads the saved state once; every reader (UI, VPN service, tile) calls this before using [state]. */
    suspend fun ensureLoaded() {
        if (loaded) return
        lock.withLock {
            if (loaded) return
            current.value = withContext(io) { read() }
            loaded = true
        }
    }

    suspend fun update(transform: (AppState) -> AppState): AppState {
        ensureLoaded()
        return lock.withLock { commit(transform) }
    }

    private suspend fun commit(transform: (AppState) -> AppState): AppState {
        val next = transform(current.value)
        if (next != current.value) {
            withContext(io) { file.writeAtomically(sealer.seal(CoreJson.encodeToString(AppState.serializer(), next).toByteArray())) }
            current.value = next
        }
        return next
    }

    private fun read(): AppState {
        if (!file.exists()) return AppState()
        return try {
            CoreJson.decodeFromString(AppState.serializer(), sealer.open(file.readBytes()).decodeToString())
        } catch (error: GeneralSecurityException) {
            setAside("cannot be decrypted", error)
        } catch (error: SerializationException) {
            setAside("is damaged", error)
        } catch (error: IllegalArgumentException) {
            setAside("is damaged", error)
        }
    }

    /** Keeps the unreadable file for inspection and starts empty instead of failing every launch. */
    private fun setAside(reason: String, error: Exception): AppState {
        Log.e(TAG, "store: saved state $reason", error)
        val aside = File(file.parentFile, "${file.name}.unreadable")
        if (!file.renameTo(aside)) throw IOException("Saved state $reason and cannot be moved aside", error)
        loadProblem = "Saved servers and settings $reason; starting fresh."
        return AppState()
    }

    private companion object {
        const val TAG = "KankiBox"
    }
}
