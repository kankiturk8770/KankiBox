package app.kankibox.profile

import app.kankibox.model.ClashProfile
import app.kankibox.model.text
import app.kankibox.model.typeName
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A Clash profile made to fit the servers that are really there. A server the user deleted, a
 * provider that was left out at import, or a renamed group must not stop the whole profile from
 * loading, so every reference is checked:
 * - group members and `use` providers that no longer exist are dropped; a group left with nothing
 *   rejects its traffic (fail closed: it never falls back to going direct);
 * - a rule whose target, rule set or sub-rule no longer exists is dropped;
 * - a `dialer-proxy` (or provider `proxy`) that no longer exists is dropped;
 * - there is always a final `MATCH`, to the main group.
 * [dropped] says what was left out, for the log.
 */
class ClashPlan private constructor(
    val groups: List<JsonObject>,
    val rules: List<String>,
    val subRules: Map<String, List<String>>,
    val proxyProviders: Map<String, JsonObject>,
    val ruleProviders: Map<String, JsonObject>,
    val main: String,
    val dropped: List<String>,
) {
    private val byName = groups.associateBy { it.text("name").orEmpty() }

    /** Whether [member] can be picked in [group]: a select group that lists it, or that takes provider servers. */
    fun canPick(group: String, member: String): Boolean {
        val found = byName[group]?.takeIf { it.typeName == ClashProfile.SELECT } ?: return false
        return member in ClashProfile.membersOf(found) || ClashProfile.takesProviders(found)
    }

    companion object {
        /** Targets every profile has without naming them. */
        val BUILTINS = setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL")

        /** [proxies] are the servers' names as the runtime profile has them. */
        fun of(profile: ClashProfile, proxies: Set<String>): ClashPlan {
            val dropped = mutableListOf<String>()
            val groupNames = profile.groupNames.toSet()
            val outbounds = proxies + groupNames + BUILTINS
            val proxyProviders = profile.proxyProviders.mapValues { (name, provider) -> withKnownProxy(provider, outbounds, "provider $name", dropped) }
            val ruleProviders = profile.ruleProviders.mapValues { (name, provider) -> withKnownProxy(provider, outbounds, "rule set $name", dropped) }
            val groups = profile.groups.map { group -> fitGroup(group, outbounds, proxyProviders.keys, dropped) }
            val main = requireNotNull(profile.mainGroup) { "a profile without groups has no main group" }
            val subRules = profile.subRules.mapValues { (_, rules) ->
                rules.filter { rule -> usable(rule, outbounds, ruleProviders.keys, profile.subRules.keys, dropped) }
            }
            val rules = profile.rules.filter { rule -> usable(rule, outbounds, ruleProviders.keys, subRules.keys, dropped) }
                .let { kept -> if (kept.any(::isMatch)) kept else kept + "MATCH,$main" }
            return ClashPlan(groups, rules, subRules, proxyProviders, ruleProviders, main, dropped)
        }

        /**
         * The fields of a rule, split at commas outside parentheses:
         * `AND,((DOMAIN,a),(NETWORK,UDP)),Proxy` → `AND`, `((DOMAIN,a),(NETWORK,UDP))`, `Proxy`.
         */
        fun fields(rule: String): List<String> {
            val out = mutableListOf<String>()
            var depth = 0
            val field = StringBuilder()
            for (char in rule) {
                when {
                    char == '(' -> depth++
                    char == ')' -> depth = (depth - 1).coerceAtLeast(0)
                }
                if (char == ',' && depth == 0) {
                    out += field.toString().trim()
                    field.clear()
                } else {
                    field.append(char)
                }
            }
            out += field.toString().trim()
            return out
        }

        /** Where a rule sends what it matches: `MATCH,target`, or `TYPE,payload,target[,options]`. */
        fun target(rule: String): String? {
            val fields = fields(rule)
            return if (isMatch(rule)) fields.getOrNull(1) else fields.getOrNull(2)
        }

        private fun isMatch(rule: String) = rule.substringBefore(',').trim().equals("MATCH", ignoreCase = true)

        private fun usable(rule: String, outbounds: Set<String>, ruleSets: Set<String>, subRules: Set<String>, dropped: MutableList<String>): Boolean {
            val type = rule.substringBefore(',').trim().uppercase()
            val target = target(rule)
            val known = when {
                target.isNullOrEmpty() -> false
                type == "SUB-RULE" -> target in subRules
                else -> target in outbounds
            }
            val sets = RULE_SET.findAll(rule).map { it.groupValues[1].trim() }.toList()
            val ok = known && sets.all(ruleSets::contains)
            if (!ok) dropped += "rule $rule"
            return ok
        }

        private fun fitGroup(group: JsonObject, outbounds: Set<String>, providers: Set<String>, dropped: MutableList<String>): JsonObject {
            val name = group.text("name").orEmpty()
            val out = group.toMutableMap()
            val members = ClashProfile.membersOf(group)
            val kept = members.filter { it in outbounds && it != name }
            (members - kept.toSet()).forEach { dropped += "member $it of $name" }
            val used = ClashProfile.names(group["use"])
            val keptUse = used.filter(providers::contains)
            (used - keptUse.toSet()).forEach { dropped += "provider $it of $name" }
            if (keptUse.isEmpty()) out.remove("use") else out["use"] = JsonArray(keptUse.map(::JsonPrimitive))
            val includesAll = ClashProfile.includesAll(group)
            when {
                kept.isNotEmpty() -> out["proxies"] = JsonArray(kept.map(::JsonPrimitive))
                keptUse.isNotEmpty() || includesAll -> out.remove("proxies")
                else -> {
                    out["proxies"] = JsonArray(listOf(JsonPrimitive("REJECT")))
                    dropped += "group $name has no servers left; it rejects"
                }
            }
            group.text("dialer-proxy")?.let { via ->
                if (via !in outbounds) {
                    out.remove("dialer-proxy")
                    dropped += "dialer-proxy $via of $name"
                }
            }
            return JsonObject(out)
        }

        private fun withKnownProxy(provider: JsonObject, outbounds: Set<String>, what: String, dropped: MutableList<String>): JsonObject {
            val via = provider.text("proxy") ?: return provider
            if (via in outbounds) return provider
            dropped += "proxy $via of $what"
            return JsonObject(provider - "proxy")
        }

        private val RULE_SET = Regex("""RULE-SET\s*,\s*([^,()]+)""", RegexOption.IGNORE_CASE)
    }
}
