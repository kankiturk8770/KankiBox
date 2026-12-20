package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.editor.FieldKind
import app.kankibox.editor.FieldProblem
import app.kankibox.editor.Family
import app.kankibox.editor.FormField
import app.kankibox.editor.FormSection
import app.kankibox.editor.ProxyForm
import app.kankibox.editor.ProxyForms
import app.kankibox.model.Node
import app.kankibox.model.text
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.ChoiceRow
import app.kankibox.ui.components.PageScaffold
import app.kankibox.ui.components.SectionHeader
import app.kankibox.ui.components.SettingRow
import app.kankibox.ui.components.SwitchRow
import app.kankibox.util.asciiDigits
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the editor opens, kept as text across pages: a new server of a type, or a saved server. */
object EditorTarget {
    fun new(type: String) = "type:$type"
    fun of(node: Node) = "node:${node.id}"
}

/** Every protocol the core runs, grouped as people look for them; picking one opens its form. */
@Composable
fun AddServerScreen(onPick: (String) -> Unit, onBack: () -> Unit) {
    PageScaffold(stringResource(R.string.add_server_title), onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            for ((family, forms) in ProxyForms.families) {
                item(key = family.name) { SectionHeader(stringResource(familyLabel(family))) }
                items(forms, key = { it.type }) { form ->
                    SettingRow(form.title, onClick = { onPick(form.type) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) }
                }
            }
        }
    }
}

private fun familyLabel(family: Family): Int = when (family) {
    Family.POPULAR -> R.string.family_popular
    Family.TUNNEL -> R.string.family_tunnel
    Family.OTHER -> R.string.family_other
}

/**
 * A server's form, or every option of it as JSON. Nothing is stored until the core has checked
 * it; a server deleted meanwhile closes the page.
 */
@Composable
fun ServerEditorScreen(model: MainViewModel, target: String, onClose: () -> Unit) {
    val app by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val nodeId = target.removePrefix("node:").takeIf { target.startsWith("node:") }
    // The server as it was when the page opened: the draft starts from it and is not reset by a refresh.
    val node = remember(target) { nodeId?.let { id -> app.nodes.firstOrNull { it.id == id } } }
    if (nodeId != null && (node == null || app.nodes.none { it.id == nodeId })) {
        LaunchedEffect(target) { onClose() }
        return
    }
    // Held in memory only, never in saved state: a draft carries keys and passwords.
    val draft = remember(target) { EditorDraft(node?.type ?: target.removePrefix("type:"), node) }
    val saving = MainViewModel.SAVE_SERVER in busy
    val title = if (node != null) stringResource(R.string.editor_edit) else stringResource(R.string.editor_new, draft.form?.title ?: draft.type)
    PageScaffold(
        title,
        onClose,
        actions = {
            if (draft.form != null) {
                if (draft.json == null) {
                    IconButton({ draft.openJson() }) { Icon(Icons.Rounded.Code, stringResource(R.string.editor_json)) }
                } else {
                    IconButton({ draft.closeJson() }) { Icon(Icons.Rounded.Tune, stringResource(R.string.editor_form)) }
                }
            }
            if (saving) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton({ draft.proxyToSave()?.let { model.saveServer(nodeId, draft.name, it, onClose) } }) {
                    Icon(Icons.Rounded.Check, stringResource(R.string.save))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val json = draft.json
            if (json != null) {
                JsonEditor(json, draft.jsonInvalid) { draft.json = it; draft.jsonInvalid = false }
            } else {
                draft.form?.let { form -> FormFields(form, draft) }
            }
        }
    }
}

@Composable
private fun JsonEditor(text: String, invalid: Boolean, onChange: (String) -> Unit) {
    Text(
        stringResource(R.string.editor_json_note),
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        text,
        onChange,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 320.dp),
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
        isError = invalid,
        supportingText = { if (invalid) Text(stringResource(R.string.editor_json_invalid)) },
    )
}

@Composable
private fun FormFields(form: ProxyForm, draft: EditorDraft) {
    val problems = if (draft.checked) form.problems(draft.values) else emptyMap()
    if (draft.checked && problems.isNotEmpty()) {
        Text(
            stringResource(R.string.editor_fix),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    val shown = form.shown(draft.values)
    for (section in FormSection.entries) {
        val fields = shown.filter { it.section == section }
        if (fields.isEmpty() && section != FormSection.SERVER) continue
        SectionHeader(stringResource(sectionLabel(section)))
        if (section == FormSection.SERVER) {
            TextInput(stringResource(R.string.name), draft.name, hint = "", kind = FieldKind.TEXT, error = null) { draft.name = it.take(MainViewModel.MAX_NAME) }
        }
        for (field in fields) {
            FieldInput(field, draft.values[field.key].orEmpty(), problems[field.key]?.let { problemText(it, field, form) }) { value ->
                draft.values = draft.values + (field.key to value)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun problemText(problem: FieldProblem, field: FormField, form: ProxyForm): String = when (problem) {
    FieldProblem.REQUIRED -> stringResource(R.string.error_required)
    FieldProblem.NUMBER -> stringResource(R.string.error_number)
    FieldProblem.PORT -> stringResource(R.string.error_port)
    FieldProblem.BYTES -> stringResource(R.string.error_bytes)
    FieldProblem.ONE_OF -> {
        val other = form.oneOf.firstNotNullOfOrNull { (a, b) -> if (a == field.key) b else if (b == field.key) a else null }.orEmpty()
        stringResource(R.string.error_one_of, labelOf(other))
    }
}

@Composable
private fun labelOf(key: String): String = fieldLabel(key)?.let { stringResource(it) } ?: key

@Composable
private fun FieldInput(field: FormField, value: String, error: String?, onChange: (String) -> Unit) {
    val label = labelOf(field.key)
    when (field.kind) {
        FieldKind.SWITCH -> SwitchRow(label, checked = value == "true") { onChange(it.toString()) }
        FieldKind.CHOICE, FieldKind.NUMBER_CHOICE -> {
            val default = stringResource(R.string.choice_default)
            val options = if (value.isNotEmpty() && value !in field.choices) field.choices + value else field.choices
            ChoiceRow(label, options, value, { option -> if (option.isEmpty()) field.blank ?: default else option }, onChange)
            if (error != null) {
                Text(error, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        else -> TextInput(label, value, field.hint, field.kind, error, onChange)
    }
}

/** A text option, typed left to right whatever the language: addresses, keys and paths read that way. */
@Composable
private fun TextInput(label: String, value: String, hint: String, kind: FieldKind, error: String?, onChange: (String) -> Unit) {
    var revealed by remember { mutableStateOf(false) }
    val secret = kind == FieldKind.SECRET
    val numeric = kind == FieldKind.NUMBER || kind == FieldKind.PORT
    OutlinedTextField(
        value,
        { text -> onChange(if (secret || kind == FieldKind.MULTILINE) text else text.asciiDigits()) },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        label = { Text(label) },
        placeholder = if (hint.isEmpty()) null else { { Text(hint, style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)) } },
        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
        singleLine = kind != FieldKind.MULTILINE && kind != FieldKind.LIST,
        minLines = if (kind == FieldKind.MULTILINE) MULTILINE_ROWS else 1,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = when {
            numeric -> KeyboardOptions(keyboardType = KeyboardType.Number)
            secret -> KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
            else -> KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
        },
        trailingIcon = if (!secret) null else {
            {
                IconButton({ revealed = !revealed }) {
                    Icon(
                        if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        stringResource(if (revealed) R.string.hide_secret else R.string.show_secret),
                    )
                }
            }
        },
    )
}

private const val MULTILINE_ROWS = 4

private val PrettyJson = Json { prettyPrint = true }

/**
 * The editor's draft: the form's values over [base], the proxy as it was. [json] is the JSON text
 * while that view is open; switching back reads the form from it.
 */
@Stable
private class EditorDraft(val type: String, node: Node?) {
    var base by mutableStateOf(node?.proxy ?: JsonObject(mapOf("type" to JsonPrimitive(type))))
    var form by mutableStateOf(ProxyForms.of(type))
    var values by mutableStateOf(form?.let { form -> node?.let { form.valuesOf(it.proxy) } ?: form.initialValues() }.orEmpty())
    var name by mutableStateOf(node?.name.orEmpty())

    /** A type with no form is edited as JSON only. */
    var json by mutableStateOf(if (form == null) PrettyJson.encodeToString(JsonObject.serializer(), base) else null)
    var jsonInvalid by mutableStateOf(false)

    /** Problems are shown once Save was tapped, not while the form is still being filled. */
    var checked by mutableStateOf(false)

    private fun built(): JsonObject {
        val proxy = form?.build(values, base) ?: base
        return if (name.isBlank()) proxy else JsonObject(proxy + ("name" to JsonPrimitive(name.trim())))
    }

    fun openJson() {
        json = PrettyJson.encodeToString(JsonObject.serializer(), built())
    }

    fun closeJson() {
        val parsed = parse() ?: return
        base = parsed
        form = ProxyForms.of(parsed.text("type").orEmpty())
        values = form?.valuesOf(parsed).orEmpty()
        parsed.text("name")?.let { name = it.take(MainViewModel.MAX_NAME) }
        json = if (form == null) PrettyJson.encodeToString(JsonObject.serializer(), parsed) else null
    }

    /** The proxy to hand the core, or null while something marked on the page is wrong. */
    fun proxyToSave(): JsonObject? {
        if (json != null) {
            val parsed = parse() ?: return null
            parsed.text("name")?.let { name = it.take(MainViewModel.MAX_NAME) }
            return parsed
        }
        val current = form ?: return null
        checked = true
        return if (current.problems(values).isEmpty()) built() else null
    }

    private fun parse(): JsonObject? {
        val parsed = try {
            PrettyJson.parseToJsonElement(json.orEmpty()) as? JsonObject
        } catch (error: SerializationException) {
            null
        }
        val valid = parsed?.takeIf { !it.text("type").isNullOrBlank() }
        jsonInvalid = valid == null
        return valid
    }
}
