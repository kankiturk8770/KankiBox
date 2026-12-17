package app.kankibox.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.ui.theme.Kanki

@Composable
fun SettingRow(title: String, summary: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!summary.isNullOrEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim)
        }
        trailing?.invoke()
    }
}

@Composable
fun SwitchRow(title: String, summary: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingRow(title, summary, onClick = if (enabled) ({ onChange(!checked) }) else null) {
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Kanki.Glass)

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
        containerColor = Kanki.Surface,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it },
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
        containerColor = Kanki.Surface,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { option ->
                    Row(Modifier.fillMaxWidth().clickable { onSelect(option); open = false }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(option == selected, { onSelect(option); open = false })
                        Text(label(option))
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.close)) } },
    )
}
