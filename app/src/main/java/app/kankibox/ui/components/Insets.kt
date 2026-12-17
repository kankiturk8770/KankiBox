package app.kankibox.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The floating tab bar's height above the system navigation bar: 12 + 6 + 8 + icon + label + 8 + 6 + 12. */
private val TAB_BAR_HEIGHT = 96.dp

/** Space under a tab's last item so the floating tab bar and the system bar never cover it. */
@Composable
fun tabBarClearance(extra: Dp = 16.dp): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + TAB_BAR_HEIGHT + extra
