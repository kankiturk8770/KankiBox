package app.kankibox.importer

import app.kankibox.core.CoreApi
import app.kankibox.core.CoreCallException
import app.kankibox.core.CoreUnavailableException
import app.kankibox.model.ClashProfile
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
 * - `masque://` links are read here (the core has no reader for them);
 * - every other share link and base64 subscription body goes to the core's link reader, and Clash
 *   YAML to its profile reader (`config.read`), so they are read exactly as they will run.
 * Every proxy then gets [Hardening].
 */
/** [home] is the core's home directory: files the core reads must be inside it. */
class Importer(private val core: CoreApi, private val home: File) {
    suspend fun import(raw: String, fallbackName: String = ""): ImportResult {
        if (raw.length > ShareText.MAX_BYTES) throw ImportException("The text is too large to import")
        val text = ShareText.clean(raw)
        if (text.isEmpty()) throw ImportException("There is nothing to import")
        val result = when {
            WireGuardConf.isConf(text) -> ImportResult(listOf(Imported(WireGuardConf.parse(text, fallbackName))), emptyList())
            XrayJson.isXray(text) -> XrayJson.parse(text).let { (proxies, skipped) -> ImportResult(proxies.map(::Imported), skipped) }
            else -> fromLinksOrProfile(ShareText.decodeBase64Body(text) ?: text)
        }
        if (result.proxies.isEmpty()) {
            val reason = result.skipped.firstOrNull() ?: "no server link, config file or subscription was found"
            throw ImportException("Nothing could be imported: $reason")
        }
        val keepNames = result.profile != null
        return result.copy(proxies = result.proxies.map { it.copy(proxy = Hardening.apply(it.proxy, keepNames)) })
    }

    private suspend fun fromLinksOrProfile(text: String): ImportResult {
        val lines = ShareText.lines(text)
        val masque = lines.filter(MasqueLink::isLink)
        val skipped = mutableListOf<String>()
        val proxies = masque.mapNotNull { line ->
            try {
                Imported(MasqueLink.parse(line), line)
            } catch (error: ImportException) {
                skipped += error.message.orEmpty()
                null
            }
        }.toMutableList()
        val rest = lines.filterNot(MasqueLink::isLink)
        if (rest.isEmpty()) return ImportResult(proxies, skipped)
        if (!looksLikeProfile(text)) return ImportResult(proxies + fromLinks(rest, skipped), skipped)
        val parts = ClashProfileReader.read(fromProfile(text))
        if (parts.proxies.isEmpty() && parts.profile?.proxyProviders?.isNotEmpty() == true) {
            throw ImportException("Nothing could be imported: this profile has no servers of its own, only providers")
        }
        return ImportResult(proxies + parts.proxies.map(::Imported), skipped + parts.skipped, parts.profile)
    }

    private suspend fun fromLinks(lines: List<String>, skipped: MutableList<String>): List<Imported> {
        val decoded = coreRead { core.decodeLinks(lines) }
        return lines.zip(decoded).mapNotNull { (line, proxy) ->
            if (proxy == null && "://" in line) skipped += "Unsupported link: ${line.substringBefore("://")}://…"
            proxy?.let { Imported(it, line) }
        }
    }

    private suspend fun fromProfile(text: String): JsonObject {
        val dir = File(home, SCRATCH)
        if (!dir.isDirectory && !dir.mkdirs()) throw ImportException("Cannot prepare a place to read the profile")
        val file = File.createTempFile("import", ".yaml", dir)
        try {
            file.writeText(text)
            return coreRead { core.readConfig("$SCRATCH/${file.name}") }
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

    private companion object {
        const val SCRATCH = "import"
    }
}
