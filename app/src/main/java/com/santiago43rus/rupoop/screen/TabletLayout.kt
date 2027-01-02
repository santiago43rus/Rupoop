package com.santiago43rus.rupoop.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.santiago43rus.rupoop.util.NavItem

// Only the handheld root supplies a tablet layout. Shared TV components keep their defaults.
internal val LocalTabletLayout = compositionLocalOf<TabletLayout?> { null }

@Composable
internal fun videoColumns(): Int = LocalTabletLayout.current?.columns
    ?: legacyColumns(LocalConfiguration.current.screenWidthDp)

@Composable
internal fun TabletRail(
    current: NavItem,
    settings: Boolean,
    onSelect: (NavItem) -> Unit,
    onSettings: () -> Unit
) {
    NavigationRail(
        modifier = Modifier.width(TabletLayout.RAIL.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)
    ) {
        Column(
            Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            for (item in listOf(NavItem.HOME, NavItem.LIVE, NavItem.SUBSCRIPTIONS, NavItem.LIBRARY)) {
                val (title, icon) = when (item) {
                    NavItem.SHORTS -> "Шортс" to Icons.Default.Whatshot
                    NavItem.HOME -> "Главная" to Icons.Default.Home
                    NavItem.LIVE -> "Стримы" to Icons.Default.Sensors
                    NavItem.SUBSCRIPTIONS -> "Подписки" to Icons.Default.Subscriptions
                    NavItem.LIBRARY -> "Библиотека" to Icons.Default.VideoLibrary
                }
                NavigationRailItem(
                    selected = !settings && current == item,
                    onClick = { onSelect(item) },
                    icon = { Icon(icon, null) },
                    label = { Text(title, style = MaterialTheme.typography.labelSmall) }
                )
            }
            NavigationRailItem(
                selected = settings,
                onClick = onSettings,
                icon = { Icon(Icons.Default.Settings, null) },
                label = { Text("Настройки", style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}
