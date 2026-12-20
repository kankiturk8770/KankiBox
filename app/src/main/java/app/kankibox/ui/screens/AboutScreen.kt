package app.kankibox.ui.screens

import android.content.ActivityNotFoundException
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import app.kankibox.BuildConfig
import app.kankibox.R
import app.kankibox.core.CoreApi
import app.kankibox.ui.components.PageScaffold
import app.kankibox.ui.components.SettingRow
import app.kankibox.util.AppLog

const val SOURCE_URL = "https://github.com/kankiturk8770/kankibox"

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val links = LocalUriHandler.current
    PageScaffold(stringResource(R.string.about), onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SettingRow(stringResource(R.string.app_name), stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
            SettingRow(stringResource(R.string.about_core_title), stringResource(R.string.about_core, CoreApi.CORE_VERSION))
            SettingRow(stringResource(R.string.about_device), "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
            SettingRow(stringResource(R.string.source_code), SOURCE_URL, onClick = {
                try {
                    links.openUri(SOURCE_URL)
                } catch (error: ActivityNotFoundException) {
                    AppLog.w("ui: no app opens web links", error)
                }
            })
            SettingRow(stringResource(R.string.license), stringResource(R.string.license_body))
        }
    }
}
