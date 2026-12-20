package app.kankibox.importer

import app.kankibox.core.CoreJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * AmneziaVPN connection keys (`vpn://…`) as the AmneziaVPN app shares them: base64url of the
 * server's JSON description, Qt-compressed (a 4-byte big-endian length, then zlib) or plain. Each
 * container keeps its client config in `last_config`: AmneziaWG and WireGuard a `.conf` (read by
 * [WireGuardConf], with AmneziaVPN's `$PRIMARY_DNS` / `$SECONDARY_DNS` filled in), Xray an Xray
 * client config (read by [XrayJson]). Containers the core has no protocol for (OpenVPN, Cloak,
 * IKEv2, …) are left out; a key with none it can run is a readable error.
 */
object AmneziaKey {
    private const val SCHEME = "vpn://"
    private const val QT_LENGTH_BYTES = 4
    private const val BUFFER_BYTES = 16 * 1024
    private const val DEFAULT_DNS1 = "1.1.1.1"
    private const val DEFAULT_DNS2 = "1.0.0.1"

    /** The protocol object of each container AmneziaVPN names, and how its client config is shown. */
    private val PROTOCOLS = linkedMapOf("awg" to "AmneziaWG", "wireguard" to "WireGuard", "xray" to "Xray")

    fun isKey(line: String): Boolean = line.regionMatches(0, SCHEME, 0, SCHEME.length, ignoreCase = true)

    /** Returns the proxies of every container the core can run, and a note for each it cannot. */
    fun parse(line: String): Pair<List<JsonObject>, List<String>> {
        val bytes = ShareText.decodeBase64(line.trim().substring(SCHEME.length))
            ?: throw ImportException("Amnezia key is not base64")
        val text = (inflate(bytes) ?: bytes).decodeToString()
        val root = try {
            CoreJson.parseToJsonElement(text) as? JsonObject
        } catch (notJson: SerializationException) {
            throw ImportException("Amnezia key does not hold a server description")
        } ?: throw ImportException("Amnezia key does not hold a server description")
        val containers = (root["containers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (containers.isEmpty()) throw ImportException("Amnezia key has no server config (share a key with a protocol from AmneziaVPN)")
        val server = root.text("description")?.trim()?.ifEmpty { null } ?: root.text("hostName").orEmpty()
        val dns1 = root.text("dns1")?.ifBlank { null } ?: DEFAULT_DNS1
        val dns2 = root.text("dns2")?.ifBlank { null } ?: DEFAULT_DNS2
        val proxies = mutableListOf<JsonObject>()
        val skipped = mutableListOf<String>()
        containers.forEach { container ->
            val kind = container.text("container").orEmpty()
            val protocol = PROTOCOLS.keys.firstOrNull { container[it] is JsonObject }
            val config = protocol?.let { clientConfig(container[it] as JsonObject) }
            when {
                protocol == null -> skipped += "Amnezia container '$kind' is not supported by this core"
                config == null -> skipped += "Amnezia container '$kind' has no client config"
                else -> {
                    val filled = config.replace("\$PRIMARY_DNS", dns1).replace("\$SECONDARY_DNS", dns2)
                    val name = listOf(server, PROTOCOLS.getValue(protocol)).filter { it.isNotEmpty() }.joinToString(" ")
                    when {
                        WireGuardConf.isConf(filled) -> proxies += WireGuardConf.parse(filled, name)
                        XrayJson.isXray(filled) -> XrayJson.parse(filled).let { (read, notes) -> proxies += read; skipped += notes }
                        else -> skipped += "Amnezia container '$kind' has a client config this app cannot read"
                    }
                }
            }
        }
        if (proxies.isEmpty()) throw ImportException(skipped.firstOrNull() ?: "Amnezia key has no server config")
        return proxies to skipped
    }

    /** `last_config` is JSON text: a `config` field with the client config, or the Xray config itself. */
    private fun clientConfig(protocol: JsonObject): String? {
        val last = protocol.text("last_config")?.takeIf { it.isNotBlank() } ?: return null
        val parsed = try {
            CoreJson.parseToJsonElement(last) as? JsonObject
        } catch (notJson: SerializationException) {
            // Some versions store the client config itself, not JSON around it.
            return last
        }
        return parsed?.text("config")?.takeIf { it.isNotBlank() } ?: last
    }

    /** Qt's qUncompress, bounded by [ShareText.MAX_BYTES]; null when [data] is not Qt-compressed. */
    private fun inflate(data: ByteArray): ByteArray? {
        if (data.size <= QT_LENGTH_BYTES) return null
        val inflater = Inflater()
        try {
            inflater.setInput(data, QT_LENGTH_BYTES, data.size - QT_LENGTH_BYTES)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) return null
                if (out.size() + n > ShareText.MAX_BYTES) throw ImportException("Amnezia key is too large to import")
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } catch (notZlib: DataFormatException) {
            // Not compressed: AmneziaVPN also reads keys that are plain base64 JSON.
            return null
        } finally {
            inflater.end()
        }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
