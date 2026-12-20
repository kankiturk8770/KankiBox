package app.kankibox.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * What a Clash profile adds to its servers: its proxy groups, rules, sub-rules and providers, as
 * the core read them. KankiBox runs them as written, under its own DNS, TUN and safety rules.
 */
@Serializable
data class ClashProfile(
    val groups: List<JsonObject> = emptyList(),
    val rules: List<String> = emptyList(),
    val subRules: Map<String, List<String>> = emptyMap(),
    val proxyProviders: Map<String, JsonObject> = emptyMap(),
    val ruleProviders: Map<String, JsonObject> = emptyMap(),
) {
    val groupNames: List<String> get() = groups.mapNotNull { it.text("name") }

    fun group(name: String): JsonObject? = groups.firstOrNull { it.text("name") == name }

    /**
     * The group everything else goes to: the `MATCH` rule's target when it is a group, else the
     * first select group, else the first group.
     */
    val mainGroup: String?
        get() {
            val names = groupNames
            val match = rules.lastOrNull { it.substringBefore(',').trim().equals("MATCH", ignoreCase = true) }
                ?.substringAfter(',')?.substringBefore(',')?.trim()
            return match?.takeIf(names::contains)
                ?: groups.firstOrNull { it.typeName == SELECT }?.text("name")
                ?: names.firstOrNull()
        }

    /**
     * The picks that send the main group to [member]: through select groups only, shortest first,
     * e.g. `Proxy → Manual → HK 01`. Null when no chain of select groups reaches it.
     */
    fun picksTo(member: String): Map<String, String>? {
        val start = mainGroup ?: return null
        val parentOf = mutableMapOf<String, String>()
        val queue = ArrayDeque(listOf(start))
        val seen = mutableSetOf(start)
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            val group = group(name)?.takeIf { it.typeName == SELECT } ?: continue
            for (next in membersOf(group)) {
                if (next == member) {
                    val picks = mutableMapOf(name to member)
                    var at = name
                    while (at != start) {
                        val parent = parentOf.getValue(at)
                        picks[parent] = at
                        at = parent
                    }
                    return picks
                }
                if (group(next) != null && seen.add(next)) {
                    parentOf[next] = name
                    queue.addLast(next)
                }
            }
        }
        return null
    }

    /**
     * Where the main group leads with [picks], following select groups: a server's name, an
     * automatic group (url-test, fallback, load balance), or a built-in such as DIRECT.
     */
    fun resolve(picks: Map<String, String>): String? {
        var at = mainGroup ?: return null
        val seen = mutableSetOf<String>()
        while (seen.add(at)) {
            val group = group(at)?.takeIf { it.typeName == SELECT } ?: return at
            val members = membersOf(group)
            val pick = picks[at]?.takeIf { it in members || takesProviders(group) }
            at = pick ?: members.firstOrNull() ?: return at
        }
        return at
    }

    companion object {
        const val SELECT = "select"

        /** Targets every profile has without naming them; no group of a profile may take these names. */
        val BUILTINS = setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL")
        private val INCLUDE_ALL = listOf("include-all", "include-all-proxies", "include-all-providers")

        /** Whether [group] also takes servers from providers (`use`, `include-all…`), known only once running. */
        fun takesProviders(group: JsonObject): Boolean =
            names(group["use"]).isNotEmpty() || includesAll(group)

        fun includesAll(group: JsonObject): Boolean = INCLUDE_ALL.any { (group[it] as? JsonPrimitive)?.booleanOrNull == true }

        /** `proxies` (or `use`) as written: a list, or one name. */
        fun names(value: JsonElement?): List<String> = when (value) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(value.contentOrNull?.takeIf(String::isNotEmpty))
            else -> emptyList()
        }

        fun membersOf(group: JsonObject): List<String> = names(group["proxies"])
    }
}

internal val JsonObject.typeName: String get() = text("type").orEmpty().lowercase()
