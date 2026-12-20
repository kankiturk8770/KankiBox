package app.kankibox.importer

import app.kankibox.model.ClashProfile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A Clash profile as the core's `config.read` gave it: its servers, and its groups and rules when it has them. */
data class ProfileParts(val proxies: List<JsonObject>, val profile: ClashProfile?, val skipped: List<String>)

/**
 * Takes from a profile only what KankiBox runs: `proxies`, `proxy-groups`, `rules`, `sub-rules`
 * and the providers. DNS, TUN, listeners and the rest are KankiBox's own, so they are left out.
 *
 * Groups of a type the core does not run are left out, with a note; whatever named them is
 * dropped when the profile is built ([app.kankibox.profile.ClashPlan]).
 *
 * Providers are an allow-list: `inline`, and `http` over https. Their `path` is dropped so the core
 * keeps the download in its own place; a provider that reads a local file has nothing to read on
 * the phone, so it is skipped with a note.
 */
object ClashProfileReader {
    private val PROVIDER_TYPES = setOf("http", "inline")

    /** The group types the core runs; `relay` is gone from mihomo too (`dialer-proxy` replaces it). */
    private val GROUP_TYPES = setOf("select", "url-test", "fallback", "load-balance", "smart")

    fun read(config: JsonObject): ProfileParts {
        val skipped = mutableListOf<String>()
        val proxies = (config["proxies"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val groups = (config["proxy-groups"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { group -> !group.text("name").isNullOrEmpty() }
            .filter { group ->
                val name = group.text("name")
                val known = group.text("type")?.lowercase() in GROUP_TYPES
                when {
                    // GLOBAL and the rest are the core's own; the app builds GLOBAL over the main group.
                    name in ClashProfile.BUILTINS -> skipped += "Group $name: the name is the core's own"
                    !known -> skipped += "Group $name: ${group.text("type")} groups are not supported"
                }
                known && name !in ClashProfile.BUILTINS
            }
        val rules = strings(config["rules"])
        val subRules = (config["sub-rules"] as? JsonObject).orEmpty().mapValues { (_, value) -> strings(value) }
        val proxyProviders = providers(config["proxy-providers"], skipped)
        val ruleProviders = providers(config["rule-providers"], skipped)
        // Without groups the rules have nowhere of their own to send traffic: the servers alone are kept.
        val profile = if (groups.isEmpty()) null else ClashProfile(groups, rules, subRules, proxyProviders, ruleProviders)
        return ProfileParts(proxies, profile, skipped)
    }

    private fun providers(value: JsonElement?, skipped: MutableList<String>): Map<String, JsonObject> =
        (value as? JsonObject).orEmpty().entries.mapNotNull { (name, entry) ->
            val provider = entry as? JsonObject ?: return@mapNotNull null
            val type = provider.text("type")?.lowercase()
            val url = provider.text("url").orEmpty()
            val usable = type in PROVIDER_TYPES && (type != "http" || url.startsWith("https://", ignoreCase = true))
            if (!usable) {
                skipped += "Provider $name: only inline and https providers are used"
                return@mapNotNull null
            }
            name to JsonObject(provider - "path")
        }.toMap()

    private fun strings(value: JsonElement?): List<String> =
        (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
