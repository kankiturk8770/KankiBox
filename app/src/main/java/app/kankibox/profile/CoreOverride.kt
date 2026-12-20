package app.kankibox.profile

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Why an override cannot be used; the message is short English, shown as the core's are. */
class OverrideException(message: String) : Exception(message)

/**
 * Core options written as JSON, for every key the settings do not list. They are merged over the
 * profile KankiBox builds, maps key by key and anything else replaced. Keys KankiBox must own are
 * refused: the servers, groups and rules it builds, the TUN and DNS it hijacks (a change there
 * could leak traffic past the tunnel), the local proxy's ports and who may reach them, and the
 * controller and interface bindings an app on Android cannot use.
 */
object CoreOverride {
    val PROTECTED = setOf(
        "proxies", "proxy-groups", "proxy-providers", "rules", "rule-providers", "sub-rules", "tun",
        "mixed-port", "port", "socks-port", "redir-port", "tproxy-port", "bind-address", "allow-lan",
        "authentication", "skip-auth-prefixes", "lan-allowed-ips", "lan-disallowed-ips", "listeners", "tunnels",
        "external-controller", "external-controller-cors", "secret", "interface-name", "routing-mark", "iptables", "mesh",
    )

    /** Keys of `dns` KankiBox owns: the resolver the hijacked DNS reaches must stay on and unbound. */
    val PROTECTED_DNS = setOf("enable", "listen", "listen-routing-mark")

    const val MAX_LENGTH = 64 * 1024

    private val json = Json { prettyPrint = true }

    /** [text] read as an override; empty text is none. */
    fun parse(text: String): JsonObject {
        if (text.isBlank()) return JsonObject(emptyMap())
        if (text.length > MAX_LENGTH) throw OverrideException("The override is too large")
        val parsed = try {
            json.parseToJsonElement(text)
        } catch (error: SerializationException) {
            throw OverrideException("Not valid JSON: ${error.message?.lineSequence()?.firstOrNull().orEmpty()}")
        }
        val obj = parsed as? JsonObject ?: throw OverrideException("The override must be a JSON object")
        val refused = obj.keys.filter { it in PROTECTED } +
            ((obj["dns"] as? JsonObject)?.keys.orEmpty().filter { it in PROTECTED_DNS }.map { "dns.$it" })
        if (refused.isNotEmpty()) throw OverrideException("Set by KankiBox, not here: ${refused.joinToString()}")
        return obj
    }

    fun text(override: JsonObject): String = if (override.isEmpty()) "" else json.encodeToString(JsonObject.serializer(), override)

    /** [profile] with [override] merged over it. */
    fun merge(profile: JsonObject, override: JsonObject): JsonObject {
        if (override.isEmpty()) return profile
        val out = profile.toMutableMap()
        for ((key, value) in override) {
            if (key in PROTECTED) continue
            val current = out[key]
            out[key] = if (current is JsonObject && value is JsonObject) {
                merge(current, if (key == "dns") JsonObject(value - PROTECTED_DNS) else value)
            } else {
                value
            }
        }
        return JsonObject(out)
    }
}
