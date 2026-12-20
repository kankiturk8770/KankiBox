package app.kankibox.importer

import app.kankibox.core.CoreApi
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.model.ClashProfile
import app.kankibox.model.text
import app.kankibox.util.AppLog
import kotlinx.serialization.json.JsonObject
import java.io.File

/** One imported server: its proxy map and, when it came from one, the share link to give back. */
data class Imported(val proxy: JsonObject, val link: String? = null)

/**
 * What one import produced: the servers, a note for every part that was left out, and the Clash
 * profile's own groups and rules when it came with them.
 */
data class ImportResult(val proxies: List<Imported>, val skipped: List<String>, val profile: ClashProfile? = null)

/**
 * Turns anything a user pastes, scans, opens or subscribes to into proxies:
 * - WireGuard / AmneziaWG `.conf` files and Xray JSON configs are read here;
 * - `masque://` and `wireguard://` links and AmneziaVPN `vpn://` keys are read here (the core has
 *   no reader for them);
 * - every other share link and base64 subscription body goes to the core's link reader, and Clash
 *   YAML to its profile reader (`config.read`), so they are read exactly as they will run;
 *   [LinkGaps] adds back what its link readers drop.
 * Every proxy then gets [Hardening], and the ones the core cannot run are left out with why.
 */
/** [home] is the core's home directory: files the core reads must be inside it. */
class Importer(private val core: CoreApi, private val home: File) {
    suspend fun import(raw: String, fallbackName: String = ""): ImportResult {
        if (raw.length > ShareText.MAX_BYTES) throw ImportException("The text is too large to import")
        val text = ShareText.clean(raw)
        if (text.isEmpty()) throw ImportException("There is nothing to import")
        val kind: String
        val result = when {
            WireGuardConf.isConf(text) -> {
                kind = "WireGuard config"
                ImportResult(listOf(Imported(WireGuardConf.parse(text, fallbackName))), emptyList())
            }
            XrayJson.isXray(text) -> {
                kind = "Xray JSON"
                XrayJson.parse(text).let { (proxies, skipped) -> ImportResult(proxies.map(::Imported), skipped) }
            }
            else -> {
                val decoded = ShareText.decodeBase64Body(text)
                kind = if (decoded != null) "base64 list" else "links or profile"
                fromLinksOrProfile(decoded ?: text)
            }
        }
        // A Clash profile's rules and groups name its servers: their names stay as written.
        val keepNames = result.profile != null
        val runnable = runnable(result.proxies.map { it.copy(proxy = Hardening.apply(it.proxy, keepNames)) }, result.skipped)
            .copy(profile = result.profile)
        AppLog.i("import: ${text.length} chars read as $kind: ${runnable.proxies.size} servers, ${runnable.skipped.size} left out")
        runnable.skipped.forEach { AppLog.w("import: left out: $it") }
        if (runnable.proxies.isEmpty()) {
            val reason = runnable.skipped.firstOrNull() ?: "no server link, config file or subscription was found"
            throw ImportException("Nothing could be imported: $reason")
        }
        return runnable
    }

    /**
     * A server typed in or edited by hand, with the same defaults as an import, once the core says
     * it can run it; otherwise an [ImportException] with the core's reason. Its name stays as given.
     */
    suspend fun prepare(proxy: JsonObject): JsonObject {
        val hardened = Hardening.apply(proxy, keepName = true)
        val checked = runnable(listOf(Imported(hardened)), emptyList())
        if (checked.proxies.isEmpty()) throw ImportException(checked.skipped.firstOrNull() ?: "The core cannot run this server")
        return hardened
    }

    /** Leaves out every proxy the core cannot carry traffic for, with why, so no imported server is dead on arrival. */
    private suspend fun runnable(proxies: List<Imported>, skipped: List<String>): ImportResult {
        val issues = coreRead { core.validateProxies(proxies.map { it.proxy }) }
        val notes = skipped.toMutableList()
        val kept = proxies.filterIndexed { index, item ->
            val problem = Transports.problem(item.proxy) ?: issues[index] ?: return@filterIndexed true
            notes += "${item.proxy.text("name").orEmpty()}: $problem"
            false
        }
        return ImportResult(kept, notes)
    }

    private suspend fun fromLinksOrProfile(text: String): ImportResult {
        val lines = ShareText.lines(text)
        val skipped = mutableListOf<String>()
        val proxies = lines.flatMap { line ->
            val reader = APP_READERS.firstOrNull { it.accepts(line) } ?: return@flatMap emptyList()
            try {
                val (read, notes) = reader.parse(line)
                skipped += notes
                read.map { Imported(it, line) }
            } catch (error: ImportException) {
                skipped += error.message.orEmpty()
                emptyList()
            }
        }.toMutableList()
        val rest = lines.filterNot { line -> APP_READERS.any { it.accepts(line) } }
        if (rest.isEmpty()) return ImportResult(proxies, skipped)
        if (!looksLikeProfile(text)) return ImportResult(proxies + fromLinks(rest, skipped), skipped)
        val parts = ClashProfileReader.read(fromProfile(text))
        if (parts.proxies.isEmpty() && parts.profile?.proxyProviders?.isNotEmpty() == true) {
            throw ImportException("Nothing could be imported: this profile has no servers of its own, only providers")
        }
        return ImportResult(proxies + parts.proxies.map(::Imported), skipped + parts.skipped, parts.profile)
    }

    private suspend fun fromLinks(lines: List<String>, skipped: MutableList<String>): List<Imported> {
        val prepared = lines.map(LinkGaps::prepare)
        val decoded = coreRead { core.decodeLinks(prepared) }
        return lines.indices.flatMap { index ->
            val read = decoded.getOrNull(index).orEmpty()
            if (read.isEmpty() && "://" in lines[index]) skipped += "Unsupported link: ${lines[index].substringBefore("://")}://…"
            // A line is one server's link; one that holds several (a nested list) has no single link to give back.
            read.singleOrNull()?.let { listOf(Imported(LinkGaps.complete(prepared[index], it), lines[index])) }
                ?: read.map(::Imported)
        }
    }

    private suspend fun fromProfile(text: String): JsonObject {
        val dir = File(home, SCRATCH)
        if (!dir.isDirectory && !dir.mkdirs()) throw ImportException("Cannot prepare a place to read the profile")
        val file = File.createTempFile("import", ".yaml", dir)
        try {
            file.writeText(text)
            // The core opens the path as given, from the app process's working directory (`/`): absolute only.
            return coreRead { core.readConfig(file.absolutePath) }
        } finally {
            if (!file.delete()) file.deleteOnExit()
        }
    }

    /** The core's own reading errors, as messages the user can act on. */
    private suspend fun <T> coreRead(block: suspend () -> T): T = try {
        block()
    } catch (error: CoreCallException) {
        throw ImportException("This could not be read: ${error.message}")
    } catch (error: CoreUnavailableException) {
        throw ImportException("The core is not running; restart the app")
    }

    private fun looksLikeProfile(text: String): Boolean =
        text.lineSequence().any { line -> line.trimStart().startsWith("proxies:") || line.trimStart().startsWith("proxy-providers:") }

    /** A link format the core has no reader for, read here instead: its proxies, and a note for each part left out. */
    private class AppReader(val accepts: (String) -> Boolean, val parse: (String) -> Pair<List<JsonObject>, List<String>>)

    private companion object {
        const val SCRATCH = "import"
        val APP_READERS = listOf(
            AppReader(MasqueLink::isLink) { listOf(MasqueLink.parse(it)) to emptyList() },
            AppReader(WireGuardLink::isLink) { listOf(WireGuardLink.parse(it)) to emptyList() },
            AppReader(AmneziaKey::isKey, AmneziaKey::parse),
        )
    }
}
