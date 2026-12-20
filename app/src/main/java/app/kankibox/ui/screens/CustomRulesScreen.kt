package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.profile.CustomRule
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.PageScaffold

/** One rule per line, `TYPE,VALUE,TARGET`; they run before the built-in rules. */
@Composable
fun CustomRulesScreen(model: MainViewModel, onBack: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(model.state.value.settings.customRules.joinToString("\n")) }
    val lines = text.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
    val bad = lines.filter { CustomRule.normalize(it) == null }
    PageScaffold(
        stringResource(R.string.custom_rules),
        onBack,
        actions = {
            TextButton({
                model.updateSettings { it.copy(customRules = lines.mapNotNull(CustomRule::normalize).take(MAX_RULES)) }
                onBack()
            }, enabled = bad.isEmpty() && lines.size <= MAX_RULES) { Text(stringResource(R.string.save)) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.custom_rules_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                text, { text = it },
                Modifier.fillMaxWidth().heightIn(min = 280.dp).padding(top = 12.dp),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace),
                placeholder = { Text("DOMAIN-SUFFIX,example.com,PROXY\nGEOIP,IR,DIRECT\nDOMAIN-KEYWORD,ads,REJECT") },
                isError = bad.isNotEmpty(),
                supportingText = { if (bad.isNotEmpty()) Text(stringResource(R.string.invalid_rule, bad.first())) },
            )
        }
    }
}

private const val MAX_RULES = 500
