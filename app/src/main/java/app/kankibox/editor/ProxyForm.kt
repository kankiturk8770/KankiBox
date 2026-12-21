package app.kankibox.editor

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** How a field is typed and what it is written as in the proxy map. */
enum class FieldKind { TEXT, SECRET, MULTILINE, NUMBER, PORT, SWITCH, CHOICE, NUMBER_CHOICE, LIST, BYTES }

/** Where a field sits on the form. */
enum class FormSection { SERVER, TRANSPORT, SECURITY, OPTIONS }

/** Why a value cannot be saved. */
enum class FieldProblem { REQUIRED, NUMBER, PORT, BYTES, ONE_OF }

/**
 * One option of a proxy as the core reads it: [key] is its path in the proxy map, nested maps
 * joined by `.` (`reality-opts.public-key`). [shownWhen] hides it unless the form's values call for
 * it (the WebSocket path only on WebSocket); a hidden field is left out of the proxy.
 */
class FormField(
    val key: String,
    val kind: FieldKind,
    val section: FormSection,
    val required: Boolean = false,
    val choices: List<String> = emptyList(),
    /** An example value, shown while the field is empty; never a real server. */
    val hint: String = "",
    /** What an empty choice means, when it is not just the core's default (`tcp` for the network). */
    val blank: String? = null,
    /** The value a new server starts with. */
    val initial: String = "",
    /** Written as `false` when off, for a switch the import defaults turn on when it is missing. */
    val explicitFalse: Boolean = false,
    val shownWhen: ((Map<String, String>) -> Boolean)? = null,
)

/**
 * The form for one proxy type: every option KankiBox edits field by field. Anything else the proxy
 * holds is kept as it is when the form is saved, and is edited as JSON.
 */
class ProxyForm(
    val type: String,
    /** The protocol's own name, as its project writes it. */
    val title: String,
    val fields: List<FormField>,
    /** Pairs of keys of which at least one must be set (`port` or `ports`). */
    val oneOf: List<Pair<String, String>> = emptyList(),
) {
    fun shown(values: Map<String, String>): List<FormField> = fields.filter { it.shownWhen?.invoke(values) ?: true }

    /** The values a new server of this type starts with. */
    fun initialValues(): Map<String, String> = fields.filter { it.initial.isNotEmpty() }.associate { it.key to it.initial }

    /** The form's values read from [proxy]; options set in a shape the form does not edit are left to JSON. */
    fun valuesOf(proxy: JsonObject): Map<String, String> = buildMap {
        val proxy = httpUpgradeAsNetwork(proxy)
        for (field in fields) {
            val text = textOf(field, proxy.at(field.key) ?: continue) ?: continue
            put(field.key, text)
        }
    }

    /**
     * [base] with the form's [values] written over it: every shown field set (or removed when
     * empty), every hidden one removed, and maps left empty by that removed too. Keys the form does
     * not edit stay as they were.
     */
    fun build(values: Map<String, String>, base: JsonObject = JsonObject(emptyMap())): JsonObject {
        var out = httpUpgradeAsNetwork(JsonObject(base + ("type" to JsonPrimitive(type))))
        val shown = shown(values)
        val written = shown.mapTo(HashSet()) { it.key }
        for (field in fields) {
            // A value the form cannot show (a map where it edits text) is never overwritten blind.
            if (out.at(field.key)?.let { textOf(field, it) == null } == true) continue
            val element = if (field in shown) elementOf(field, values[field.key].orEmpty()) else null
            if (element == null && field.key in written && field !in shown) continue
            out = out.with(field.key.split('.'), element)
        }
        return out
    }

    /** Every shown field whose value cannot be saved, with why. */
    fun problems(values: Map<String, String>): Map<String, FieldProblem> = buildMap {
        val shown = shown(values)
        for (field in shown) {
            val value = values[field.key].orEmpty().trim()
            val problem = when {
                value.isEmpty() -> if (field.required) FieldProblem.REQUIRED else null
                field.kind == FieldKind.NUMBER -> if (value.toLongOrNull()?.takeIf { it >= 0 } == null) FieldProblem.NUMBER else null
                field.kind == FieldKind.PORT -> if (value.toIntOrNull() !in 1..MAX_PORT) FieldProblem.PORT else null
                field.kind == FieldKind.BYTES -> if (bytesOf(value) == null) FieldProblem.BYTES else null
                else -> null
            }
            if (problem != null) put(field.key, problem)
        }
        val keys = shown.mapTo(HashSet()) { it.key }
        for ((first, second) in oneOf) {
            if (first in keys && second in keys && values[first].isNullOrBlank() && values[second].isNullOrBlank()) {
                putIfAbsent(first, FieldProblem.ONE_OF)
                putIfAbsent(second, FieldProblem.ONE_OF)
            }
        }
    }

    companion object {
        const val MAX_PORT = 65535

        private fun textOf(field: FormField, element: JsonElement): String? = when (element) {
            is JsonNull -> null
            is JsonPrimitive -> when (field.kind) {
                FieldKind.SWITCH -> element.booleanOrNull?.toString() ?: element.contentOrNull
                FieldKind.LIST -> element.contentOrNull
                else -> element.contentOrNull
            }
            is JsonArray -> if (field.kind == FieldKind.LIST || field.kind == FieldKind.BYTES) {
                element.map { (it as? JsonPrimitive)?.contentOrNull ?: return null }.joinToString(", ")
            } else {
                null
            }
            is JsonObject -> null
        }

        private fun elementOf(field: FormField, raw: String): JsonElement? {
            val value = if (field.kind == FieldKind.MULTILINE) raw.trim('\n', '\r', ' ') else raw.trim()
            return when (field.kind) {
                FieldKind.SWITCH -> when {
                    value == "true" -> JsonPrimitive(true)
                    field.explicitFalse -> JsonPrimitive(false)
                    else -> null
                }
                else -> if (value.isEmpty()) {
                    null
                } else {
                    when (field.kind) {
                        FieldKind.NUMBER, FieldKind.PORT, FieldKind.NUMBER_CHOICE -> JsonPrimitive(value.toLongOrNull() ?: return JsonPrimitive(value))
                        FieldKind.LIST -> JsonArray(items(value).map(::JsonPrimitive))
                        FieldKind.BYTES -> bytesOf(value)?.let { bytes -> if (bytes.isEmpty()) JsonPrimitive(value) else JsonArray(bytes.map(::JsonPrimitive)) }
                            ?: JsonPrimitive(value)
                        else -> JsonPrimitive(value)
                    }
                }
            }
        }

        /** A list written one per line or comma separated. */
        fun items(value: String): List<String> = value.split(',', '\n').map(String::trim).filter(String::isNotEmpty)

        /**
         * Reserved bytes as WireGuard takes them: numbers 0 to 255 (`0, 0, 0`), or text such as
         * base64 kept as written (an empty list then). Null when numbers are out of range.
         */
        private fun bytesOf(value: String): List<Int>? {
            val parts = items(value)
            if (parts.isEmpty() || parts.any { part -> part.any { !it.isDigit() } }) return if (',' in value) null else emptyList()
            return parts.map { it.toIntOrNull()?.takeIf { byte -> byte in 0..BYTE_MAX } ?: return null }
        }

        private const val BYTE_MAX = 255

        /**
         * [proxy] with HTTPUpgrade spelled `network: httpupgrade`, as the form edits it. The core's
         * link reader writes it `network: ws` with `ws-opts.v2ray-http-upgrade`, which the core reads
         * the same; without this the form would show such a server as WebSocket, and choosing
         * WebSocket would keep it HTTPUpgrade.
         */
        private fun httpUpgradeAsNetwork(proxy: JsonObject): JsonObject {
            val opts = proxy["ws-opts"] as? JsonObject ?: return proxy
            if ((proxy["network"] as? JsonPrimitive)?.contentOrNull != "ws") return proxy
            if ((opts[HTTP_UPGRADE] as? JsonPrimitive)?.booleanOrNull != true) return proxy
            val rest = opts - HTTP_UPGRADE
            val respelled = proxy + ("network" to JsonPrimitive("httpupgrade"))
            return JsonObject(if (rest.isEmpty()) respelled - "ws-opts" else respelled + ("ws-opts" to JsonObject(rest)))
        }

        private const val HTTP_UPGRADE = "v2ray-http-upgrade"

        private fun JsonObject.at(path: String): JsonElement? {
            var current: JsonElement = this
            for (part in path.split('.')) current = (current as? JsonObject)?.get(part) ?: return null
            return current
        }

        /** This map with [path] set to [value], or removed when it is null, and maps it empties removed. */
        private fun JsonObject.with(path: List<String>, value: JsonElement?): JsonObject {
            val head = path.first()
            if (path.size == 1) return if (value == null) JsonObject(this - head) else JsonObject(this + (head to value))
            val inner = this[head] as? JsonObject
            if (inner == null && value == null) return this
            val changed = (inner ?: JsonObject(emptyMap())).with(path.drop(1), value)
            return if (changed.isEmpty()) JsonObject(this - head) else JsonObject(this + (head to changed))
        }
    }
}
