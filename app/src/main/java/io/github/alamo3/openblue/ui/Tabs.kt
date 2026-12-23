package io.github.alamo3.openblue.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Date

/** True while a screen is showing as one of the bottom tabs, which have nothing to go back to. */
val LocalIsTab = compositionLocalOf { false }

enum class Tab(val route: Route, val label: String, val icon: ImageVector) {
    HOME(Route.Home, "Home", Icons.Rounded.Home),
    CHARGE(Route.Charging, "Charge", Icons.Rounded.BatteryChargingFull),
    CLIMATE(Route.Climate, "Climate", Icons.Rounded.Air),
    DATA(Route.Data, "Data", Icons.Rounded.BarChart),
    SERVICE(Route.Service, "Service", Icons.Rounded.Build),
}

@Composable
fun BottomTabs(current: Route, onPick: (Tab) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Tab.entries.forEach { t ->
            NavigationBarItem(
                selected = current == t.route, onClick = { onPick(t) },
                icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label) },
            )
        }
    }
}

/** Checks run every three hours, so a report older than two of them is worth pointing out. */
private const val OLD_MS = 6 * 3600_000L

/** "Updated 2 h ago", highlighted when the car's report is old. */
@Composable
fun Freshness(updatedAt: Date?, modifier: Modifier = Modifier) {
    val old = updatedAt == null || System.currentTimeMillis() - updatedAt.time > OLD_MS
    Text(
        "Updated ${relativeTime(updatedAt)}",
        style = MaterialTheme.typography.bodyMedium,
        color = if (old) AppTheme.colors.heat else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
