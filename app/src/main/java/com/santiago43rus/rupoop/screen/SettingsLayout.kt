package com.santiago43rus.rupoop.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class SettingsGroup(val title: String, val icon: ImageVector) {
    APPEARANCE("Внешний вид", Icons.Default.Palette),
    PLAYER("Плеер", Icons.Default.PlayCircle),
    FEED("Уведомления и жанры", Icons.Default.Tune),
    DOWNLOADS("Загрузка", Icons.Default.Download),
    HISTORY("История и контент", Icons.Default.History),
    SYNC("Синхронизация", Icons.Default.Sync),
    TRANSFER("Перенос данных", Icons.Default.Devices),
    ABOUT("О приложении", Icons.Default.Info)
}

internal class SettingsSections(private val selected: SettingsGroup?) {
    @Composable
    fun section(group: SettingsGroup, content: @Composable () -> Unit) {
        if (selected == null || selected == group) {
            if (selected == null && group != SettingsGroup.APPEARANCE) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
            }
            content()
        }
    }
}

@Composable
internal fun SettingsLayout(bottom: Dp, content: @Composable SettingsSections.() -> Unit) {
    val tablet = LocalTabletLayout.current
    var selected by rememberSaveable { mutableStateOf(SettingsGroup.APPEARANCE) }
    val split = tablet?.splitSettings == true
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
        if (split) {
            Column(
                Modifier.width(224.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp).padding(top = 16.dp, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SettingsGroup.entries.forEach { group ->
                    NavigationDrawerItem(
                        selected = selected == group,
                        onClick = { selected = group },
                        icon = { Icon(group.icon, null) },
                        label = { Text(group.title, style = MaterialTheme.typography.labelLarge) }
                    )
                }
            }
            VerticalDivider()
        }
        Column((if (tablet != null) Modifier.widthIn(max = 780.dp) else Modifier).fillMaxSize()) {
            if (tablet != null && !split) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(SettingsGroup.entries.size) { index ->
                        val group = SettingsGroup.entries[index]
                        FilterChip(
                            selected = selected == group,
                            onClick = { selected = group },
                            label = { Text(group.title) },
                            leadingIcon = { Icon(group.icon, null, Modifier.size(18.dp)) }
                        )
                    }
                }
            }
            val visible = selected.takeIf { tablet != null }
            key(visible) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottom)
                ) {
                    item { SettingsSections(visible).content() }
                }
            }
        }
    }
}
