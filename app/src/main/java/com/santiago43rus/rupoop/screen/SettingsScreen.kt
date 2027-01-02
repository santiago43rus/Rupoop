package com.santiago43rus.rupoop.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.santiago43rus.rupoop.BuildConfig
import com.santiago43rus.rupoop.util.*
import com.santiago43rus.rupoop.AppViewModel
import com.santiago43rus.rupoop.clearWatchHistory
import com.santiago43rus.rupoop.clearSearchHistory
import com.santiago43rus.rupoop.components.DeleteConfirmationDialog
import com.santiago43rus.rupoop.isAuthenticated
import com.santiago43rus.rupoop.playerState
import androidx.compose.ui.Alignment

@androidx.media3.common.util.UnstableApi
@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onThemeToggle: (String) -> Unit,
    onShowHiddenVideos: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val settingsManager = vm.settingsManager
    val registryManager = vm.registryManager

    var downloadQuality by remember { mutableStateOf(settingsManager.downloadQuality) }
    var askDownloadQuality by remember { mutableStateOf(settingsManager.askDownloadQuality) }
    var concurrentDownloads by remember { mutableIntStateOf(settingsManager.maxConcurrentDownloads.coerceIn(1, 4)) }
    var syncFreq by remember { mutableStateOf(settingsManager.syncFrequencyHours.toString()) }
    var cacheSize by remember { mutableStateOf(getCacheSize(context)) }
    var themeMode by remember { mutableStateOf(settingsManager.themeMode) }
    var selectedIcon by remember { mutableStateOf(settingsManager.appIcon) }
    var isEasterUnlocked by remember { mutableStateOf(settingsManager.isEasterEggUnlocked) }

    val allGenres = listOf(
        "аниме", "боевики", "комедии", "фантастика", "ужасы",
        "драма", "документальные", "мультфильмы", "мультсериалы", "сериалы"
    )
    var enabledGenres by remember { mutableStateOf(settingsManager.enabledGenres) }

    LaunchedEffect(vm.userRegistry.appSettings) {
        downloadQuality = settingsManager.downloadQuality
        askDownloadQuality = settingsManager.askDownloadQuality
        concurrentDownloads = settingsManager.maxConcurrentDownloads.coerceIn(1, 4)
        syncFreq = settingsManager.syncFrequencyHours.toString()
        selectedIcon = settingsManager.appIcon
        isEasterUnlocked = settingsManager.isEasterEggUnlocked
        enabledGenres = settingsManager.enabledGenres
    }

    val createFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let { vm.exportBackupToUri(it) }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            vm.importBackupFromUri(it) {
                themeMode = settingsManager.themeMode
                selectedIcon = settingsManager.appIcon
                downloadQuality = settingsManager.downloadQuality
                askDownloadQuality = settingsManager.askDownloadQuality
                concurrentDownloads = settingsManager.maxConcurrentDownloads.coerceIn(1, 4)
                syncFreq = settingsManager.syncFrequencyHours.toString()
                enabledGenres = settingsManager.enabledGenres
                onThemeToggle(settingsManager.themeMode)
            }
        }
    }

    var versionClicks by remember { mutableIntStateOf(0) }
    var lastVersionClickTime by remember { mutableLongStateOf(0L) }
    var toastRef by remember { mutableStateOf<android.widget.Toast?>(null) }

    var pendingClearAction by remember { mutableStateOf<((deleteFromGist: Boolean) -> Unit)?>(null) }
    var clearDialogTitle by remember { mutableStateOf("") }
    var clearDialogMessage by remember { mutableStateOf("") }
    var clearDialogShowGist by remember { mutableStateOf(false) }

    val bottomContentPadding = if (vm.playerState == PlayerState.MINI) 136.dp else 16.dp
    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomContentPadding)
    ) {
        item {
            // ── Внешний вид ──
            Text("Внешний вид", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            
            Text("Тема приложения", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val themes = remember(isEasterUnlocked) {
                    val list = mutableListOf("system" to "Системная", "light" to "Светлая", "dark" to "Тёмная")
                    if (isEasterUnlocked) {
                        list.add("easter" to "Секретная ✨")
                    }
                    list
                }
                themes.forEach { (mode, label) ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = {
                            themeMode = mode
                            onThemeToggle(mode)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                            selectedLabelColor = MaterialTheme.colorScheme.background,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.background
                        ),
                        label = { Text(label) },
                        leadingIcon = {
                            if (themeMode == mode) Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize))
                        }
                    )
                }
            }
            
            // Icon selection
            Text("Иконка приложения", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val icons = remember(isEasterUnlocked) {
                    val list = mutableListOf("system" to "Системная", "default" to "Светлая", "dark" to "Тёмная")
                    if (isEasterUnlocked) {
                        list.add("easter" to "Секретная ✨")
                    }
                    list
                }
                icons.forEach { (iconId, label) ->
                    FilterChip(
                        selected = selectedIcon == iconId,
                        onClick = {
                            selectedIcon = iconId
                            settingsManager.appIcon = iconId
                            switchAppIcon(context, iconId)
                            val updatedRegistry = registryManager.registry.copy(
                                appSettings = registryManager.registry.appSettings.copy(appIcon = iconId)
                            )
                            registryManager.updateRegistry(updatedRegistry)
                            vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                            selectedLabelColor = MaterialTheme.colorScheme.background,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.background
                        ),
                        label = { Text(label) },
                        leadingIcon = {
                            if (selectedIcon == iconId) Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize))
                        }
                    )
                }
            }
            
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Плеер ──
            Text("Плеер", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            var autoPlayNext by remember { mutableStateOf(settingsManager.autoPlayNext) }
            var autoPlayDelay by remember { mutableIntStateOf(settingsManager.autoPlayDelaySeconds) }
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text("Автовоспроизведение") },
                        supportingContent = { Text("Автоматически включать следующее видео или серию по завершении") },
                        leadingContent = { Icon(Icons.Default.PlayCircleOutline, null, tint = Color.Gray) },
                        trailingContent = {
                            Switch(
                                checked = autoPlayNext,
                                onCheckedChange = { checked ->
                                    autoPlayNext = checked
                                    settingsManager.autoPlayNext = checked
                                    val updatedRegistry = registryManager.registry.copy(
                                        appSettings = registryManager.registry.appSettings.copy(autoPlayNext = checked)
                                    )
                                    registryManager.updateRegistry(updatedRegistry)
                                    vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )

                    if (autoPlayNext) {
                        Text(
                            "Задержка автовоспроизведения",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 4.dp)
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(0 to "Сразу", 3 to "3с", 5 to "5с", 10 to "10с").forEach { (sec, label) ->
                                FilterChip(
                                    selected = autoPlayDelay == sec,
                                    onClick = {
                                        autoPlayDelay = sec
                                        settingsManager.autoPlayDelaySeconds = sec
                                        val updatedRegistry = registryManager.registry.copy(
                                            appSettings = registryManager.registry.appSettings.copy(autoPlayDelaySeconds = sec)
                                        )
                                        registryManager.updateRegistry(updatedRegistry)
                                        vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                                        selectedLabelColor = MaterialTheme.colorScheme.background
                                    ),
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }

            var pipEnabled by remember { mutableStateOf(settingsManager.pipEnabled) }
            val pipSupported = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = { Text("Картинка в картинке (PiP)") },
                    supportingContent = {
                        Text(
                            if (pipSupported) "Воспроизведение в плавающем окне при выходе из приложения и кнопка в плеере"
                            else "Недоступно на Android ниже 8.0"
                        )
                    },
                    leadingContent = { Icon(Icons.Default.PictureInPictureAlt, null, tint = Color.Gray) },
                    trailingContent = {
                        Switch(
                            checked = pipSupported && pipEnabled,
                            enabled = pipSupported,
                            onCheckedChange = { checked ->
                                pipEnabled = checked
                                settingsManager.pipEnabled = checked
                                val updatedRegistry = registryManager.registry.copy(
                                    appSettings = registryManager.registry.appSettings.copy(pipEnabled = checked)
                                )
                                registryManager.updateRegistry(updatedRegistry)
                                vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                            }
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }

            var preferredAudioLang by remember { mutableStateOf(settingsManager.preferredAudioLanguage) }
            Text("Предпочитаемый язык аудио", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("ru" to "Русский", "system" to "Системный", "en" to "Английский", "" to "Оригинал").forEach { (code, label) ->
                    FilterChip(
                        selected = preferredAudioLang == code,
                        onClick = {
                            preferredAudioLang = code
                            settingsManager.preferredAudioLanguage = code
                            vm.applyPreferredAudioLanguage(code)
                            val updatedRegistry = registryManager.registry.copy(
                                appSettings = registryManager.registry.appSettings.copy(preferredAudioLanguage = code)
                            )
                            registryManager.updateRegistry(updatedRegistry)
                            vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                            selectedLabelColor = MaterialTheme.colorScheme.background
                        ),
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }

            var doubleTapSeek by remember { mutableIntStateOf(settingsManager.doubleTapSeekDuration) }
            Text("Время перемотки (двойное касание)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 20, 30).forEach { seconds ->
                    FilterChip(
                        selected = doubleTapSeek == seconds,
                        onClick = {
                            doubleTapSeek = seconds
                            settingsManager.doubleTapSeekDuration = seconds
                            val updatedRegistry = registryManager.registry.copy(
                                appSettings = registryManager.registry.appSettings.copy(doubleTapSeekDuration = seconds)
                            )
                            registryManager.updateRegistry(updatedRegistry)
                            vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                            selectedLabelColor = MaterialTheme.colorScheme.background
                        ),
                        label = { Text("${seconds}с") }
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Уведомления ──
            Text("Уведомления", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = { Text("Уведомления о загрузке") },
                    supportingContent = { Text("Показывать уведомления о процессе и завершении скачивания видео") },
                    leadingContent = { Icon(Icons.Default.Notifications, null, tint = Color.Gray) },
                    trailingContent = {
                        Switch(
                            checked = vm.showDownloadNotifications,
                            onCheckedChange = { checked ->
                                vm.updateDownloadNotifications(checked)
                            }
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Жанры ──
            Text("Жанры", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Text("Выберите жанры для ленты рекомендаций", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            Spacer(Modifier.height(8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                allGenres.forEach { genre ->
                    val selected = genre in enabledGenres
                    FilterChip(
                        selected = selected,
                        onClick = {
                            enabledGenres = if (selected) enabledGenres - genre else enabledGenres + genre
                            settingsManager.enabledGenres = enabledGenres
                            val updatedRegistry = registryManager.registry.copy(
                                appSettings = registryManager.registry.appSettings.copy(enabledGenres = enabledGenres.toList())
                            )
                            registryManager.updateRegistry(updatedRegistry)
                            vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                            selectedLabelColor = MaterialTheme.colorScheme.background,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.background
                        ),
                        label = { Text(genre.replaceFirstChar { it.uppercase() }) },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Done,
                                    contentDescription = "Selected",
                                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                                )
                            }
                        } else {
                            null
                        }
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Загрузка ──
            Text("Загрузка", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Спрашивать качество каждый раз", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (askDownloadQuality) {
                                    "При нажатии «Скачать» откроется выбор качества"
                                } else {
                                    "Скачивать сразу в выбранном качестве (или лучшем доступном ниже)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = askDownloadQuality,
                            onCheckedChange = { checked ->
                                askDownloadQuality = checked
                                settingsManager.askDownloadQuality = checked
                                val updatedRegistry = registryManager.registry.copy(
                                    appSettings = registryManager.registry.appSettings.copy(askDownloadQuality = checked)
                                )
                                registryManager.updateRegistry(updatedRegistry)
                                vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                            }
                        )
                    }
                    if (!askDownloadQuality) {
                        Spacer(Modifier.height(12.dp))
                        Text("Качество видео для скачивания", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.foundation.lazy.LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(listOf("144", "240", "360", "480", "720", "1080", "1440", "2160")) { q ->
                                FilterChip(
                                    selected = downloadQuality == q,
                                    onClick = {
                                        downloadQuality = q
                                        settingsManager.downloadQuality = q
                                        val updatedRegistry = registryManager.registry.copy(
                                            appSettings = registryManager.registry.appSettings.copy(downloadQuality = q)
                                        )
                                        registryManager.updateRegistry(updatedRegistry)
                                        vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                                        selectedLabelColor = MaterialTheme.colorScheme.background
                                    ),
                                    label = { Text(q + "p") }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("Количество одновременных загрузок", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (concurrentDownloads > 1) {
                                    val next = concurrentDownloads - 1
                                    concurrentDownloads = next
                                    settingsManager.maxConcurrentDownloads = next
                                    val updatedRegistry = registryManager.registry.copy(
                                        appSettings = registryManager.registry.appSettings.copy(maxConcurrentDownloads = next)
                                    )
                                    registryManager.updateRegistry(updatedRegistry)
                                    vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                    com.santiago43rus.rupoop.service.DownloadService.updateConcurrency(context)
                                }
                            },
                            enabled = concurrentDownloads > 1
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, "Меньше")
                        }

                        Text(
                            text = "$concurrentDownloads",
                            modifier = Modifier.padding(horizontal = 4.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )

                        IconButton(
                            onClick = {
                                if (concurrentDownloads < 4) {
                                    val next = concurrentDownloads + 1
                                    concurrentDownloads = next
                                    settingsManager.maxConcurrentDownloads = next
                                    val updatedRegistry = registryManager.registry.copy(
                                        appSettings = registryManager.registry.appSettings.copy(maxConcurrentDownloads = next)
                                    )
                                    registryManager.updateRegistry(updatedRegistry)
                                    vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                    com.santiago43rus.rupoop.service.DownloadService.updateConcurrency(context)
                                }
                            },
                            enabled = concurrentDownloads < 4
                        ) {
                            Icon(Icons.Default.KeyboardArrowUp, "Больше")
                        }

                        Spacer(Modifier.width(8.dp))

                        Button(
                            onClick = {
                                val next = 1
                                concurrentDownloads = next
                                settingsManager.maxConcurrentDownloads = next
                                val updatedRegistry = registryManager.registry.copy(
                                    appSettings = registryManager.registry.appSettings.copy(maxConcurrentDownloads = next)
                                )
                                registryManager.updateRegistry(updatedRegistry)
                                vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                com.santiago43rus.rupoop.service.DownloadService.updateConcurrency(context)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text("Сбросить", color = Color.Black, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Кэш и история ──
            CacheAndHistorySection(
                context = context,
                cacheSize = cacheSize,
                onClearCache = {
                    clearAppCache(context)
                    cacheSize = getCacheSize(context)
                },
                onClearWatchHistory = {
                    clearDialogTitle = "Очистить историю просмотров"
                    clearDialogMessage = "Вы уверены, что хотите полностью очистить историю просмотров?"
                    clearDialogShowGist = vm.isAuthenticated
                    pendingClearAction = { fromGist ->
                        vm.clearWatchHistory(fromGist)
                    }
                },
                onClearSearchHistory = {
                    clearDialogTitle = "Очистить историю поиска"
                    clearDialogMessage = "Вы уверены, что хотите полностью очистить историю поиска?"
                    clearDialogShowGist = vm.isAuthenticated
                    pendingClearAction = { fromGist ->
                        vm.clearSearchHistory(fromGist)
                    }
                }
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Контент и рекомендации ──
            Text("Контент и рекомендации", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = { Text("Скрытые и неинтересные видео") },
                    supportingContent = { Text("Управление дизлайками и скрытыми видео") },
                    leadingContent = { Icon(Icons.Default.VisibilityOff, null, tint = Color.Gray) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { onShowHiddenVideos() }
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── GitHub Синхронизация ──
            Text("GitHub Синхронизация", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            if (vm.isAuthenticated) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { vm.pullFromGist() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.onBackground,
                            contentColor = MaterialTheme.colorScheme.background
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.background)
                        Spacer(Modifier.width(4.dp))
                        Text("Загрузить", color = MaterialTheme.colorScheme.background, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                    }
                    Button(
                        onClick = { vm.pushToGist() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.onBackground,
                            contentColor = MaterialTheme.colorScheme.background
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Upload, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.background)
                        Spacer(Modifier.width(4.dp))
                        Text("Выгрузить", color = MaterialTheme.colorScheme.background, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("Периодичность (в часах)", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val hoursInt = syncFreq.toIntOrNull() ?: 24

                                IconButton(
                                    onClick = {
                                        if (hoursInt > 1) {
                                            val nextHours = hoursInt - 1
                                            settingsManager.syncFrequencyHours = nextHours
                                            syncFreq = nextHours.toString()
                                            val updatedRegistry = registryManager.registry.copy(
                                                appSettings = registryManager.registry.appSettings.copy(syncFrequencyHours = nextHours)
                                            )
                                            registryManager.updateRegistry(updatedRegistry)
                                            vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                        }
                                    },
                                    enabled = hoursInt > 1
                                ) {
                                    Icon(Icons.Default.KeyboardArrowDown, "Меньше")
                                }

                                Text(
                                    text = "$hoursInt ч",
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                )

                                IconButton(
                                    onClick = {
                                        if (hoursInt < 48) {
                                            val nextHours = hoursInt + 1
                                            settingsManager.syncFrequencyHours = nextHours
                                            syncFreq = nextHours.toString()
                                            val updatedRegistry = registryManager.registry.copy(
                                                appSettings = registryManager.registry.appSettings.copy(syncFrequencyHours = nextHours)
                                            )
                                            registryManager.updateRegistry(updatedRegistry)
                                            vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                        }
                                    },
                                    enabled = hoursInt < 48
                                ) {
                                    Icon(Icons.Default.KeyboardArrowUp, "Больше")
                                }

                                Spacer(Modifier.width(8.dp))

                                Button(
                                    onClick = {
                                        val nextHours = 24
                                        settingsManager.syncFrequencyHours = nextHours
                                        syncFreq = "24"
                                        val updatedRegistry = registryManager.registry.copy(
                                            appSettings = registryManager.registry.appSettings.copy(syncFrequencyHours = nextHours)
                                        )
                                        registryManager.updateRegistry(updatedRegistry)
                                        vm.onRegistryUpdate(updatedRegistry, forceDirect = true)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.onBackground,
                                        contentColor = MaterialTheme.colorScheme.background
                                    ),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("Сбросить", color = MaterialTheme.colorScheme.background, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                }
                            }
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Перенос данных (без аккаунта) ──
            Text("Перенос данных (без аккаунта)", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Text("Экспорт и импорт всех настроек, истории, подписок и плейлистов на другой телефон без входа в GitHub", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        vm.exportBackupShare(context)
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.background)
                    Spacer(Modifier.width(6.dp))
                    Text("Поделиться", color = MaterialTheme.colorScheme.background, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                }
                Button(
                    onClick = {
                        createFileLauncher.launch("rupoop_backup.json")
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Save, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.background)
                    Spacer(Modifier.width(6.dp))
                    Text("В файл", color = MaterialTheme.colorScheme.background, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                }
            }
            Button(
                onClick = {
                    importFileLauncher.launch(arrayOf("application/json", "*/*"))
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.FileOpen, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.background)
                Spacer(Modifier.width(6.dp))
                Text("Импортировать из файла", color = MaterialTheme.colorScheme.background, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Синхронизация по Wi‑Fi ──
            LanSyncSection(vm)
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── Поддержать автора и О приложении ──
            SupportAndAboutSection(
                uriHandler = uriHandler,
                donateUrl = BuildConfig.DONATE_URL,
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
                onVersionClick = {
                    if (isEasterUnlocked || settingsManager.isEasterEggUnlocked) {
                        return@SupportAndAboutSection
                    }

                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastVersionClickTime < 600) {
                        versionClicks++
                    } else {
                        versionClicks = 1
                    }
                    lastVersionClickTime = currentTime

                    if (versionClicks >= 10) {
                        settingsManager.isEasterEggUnlocked = true
                        isEasterUnlocked = true
                        val updatedRegistry = registryManager.registry.copy(
                            appSettings = registryManager.registry.appSettings.copy(isEasterEggUnlocked = true)
                        )
                        registryManager.updateRegistry(updatedRegistry)
                        vm.onRegistryUpdate(updatedRegistry, forceDirect = true)

                        toastRef?.cancel()
                        toastRef = android.widget.Toast.makeText(context, "Пасхалка найдена! Секретная тема и иконка открыты! 🎉", android.widget.Toast.LENGTH_SHORT).apply { show() }
                        versionClicks = 0
                    } else if (versionClicks in 6..9) {
                        toastRef?.cancel()
                        toastRef = android.widget.Toast.makeText(context, "Осталось нажать: ${10 - versionClicks}", android.widget.Toast.LENGTH_SHORT).apply { show() }
                    }
                }
            )

            Spacer(Modifier.height(32.dp))
        }
    }

    if (pendingClearAction != null) {
        DeleteConfirmationDialog(
            title = clearDialogTitle,
            message = clearDialogMessage,
            showGistCheckbox = clearDialogShowGist,
            confirmButtonText = "Очистить",
            onConfirm = { deleteFromGist ->
                pendingClearAction?.invoke(deleteFromGist)
                pendingClearAction = null
            },
            onDismiss = {
                pendingClearAction = null
            }
        )
    }
}
