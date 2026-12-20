package app.kankibox.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.util.asciiDigits

/** The header over a group of settings, in the accent color. */
@Composable
fun SectionHeader(title: String) {
    Text(
        title,
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.secondary,
    )
}

/**
 * A section that opens and closes from its header, as v2rayNG's settings do; it stays as the user
 * left it while the page is open.
 */
@Composable
fun ExpandableSection(title: String, expandedAtFirst: Boolean = true, content: @Composable () -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(expandedAtFirst) }
    Row(
        Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.secondary)
    }
    if (expanded) content()
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun SettingRow(
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val alpha = if (enabled) 1f else DISABLED_ALPHA
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            if (!summary.isNullOrEmpty()) {
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun SwitchRow(title: String, summary: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingRow(title, summary, enabled, onClick = { onChange(!checked) }) {
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
fun RowDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

/** A value edited in a dialog; [validate] returns an error message or null, and Save waits for null. */
@Composable
fun EditRow(
    title: String,
    value: String,
    summary: String = value,
    multiline: Boolean = false,
    number: Boolean = false,
    validate: (String) -> String?,
    onSave: (String) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    SettingRow(title, summary, onClick = { editing = true })
    if (!editing) return
    var text by remember { mutableStateOf(value) }
    val error = validate(text)
    AlertDialog(
        { editing = false },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it.asciiDigits() },
                Modifier.fillMaxWidth().then(if (multiline) Modifier.heightIn(min = 140.dp) else Modifier),
                singleLine = !multiline,
                isError = error != null,
                supportingText = { if (error != null) Text(error) },
                keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            )
        },
        confirmButton = { TextButton({ onSave(text.trim()); editing = false }, enabled = error == null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton({ editing = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun <T> ChoiceRow(title: String, options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, label(selected), onClick = { open = true })
    if (!open) return
    AlertDialog(
        { open = false },
        title = { Text(title) },
        text = {
            // Long lists (ciphers, fingerprints) scroll inside the dialog.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(option); open = false }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(option == selected, { onSelect(option); open = false })
                        Text(label(option))
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.close)) } },
    )
}

private const val DISABLED_ALPHA = 0.38f

/** Addresses and lists isolated left to right, so they keep their order in Persian. */
fun ltr(text: String): String = "\u2066$text\u2069"
