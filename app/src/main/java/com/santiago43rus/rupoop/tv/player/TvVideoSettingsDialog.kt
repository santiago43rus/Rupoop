package com.santiago43rus.rupoop.tv.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.tv.material3.*
import com.santiago43rus.rupoop.parser.AudioTrackSource
import com.santiago43rus.rupoop.player.extractExoAudioTracks

data class VideoQualityOption(
    val label: String,
    val width: Int,
    val height: Int
)

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvVideoSettingsDialog(
    exoPlayer: ExoPlayer,
    currentQuality: String,
    onQualitySelected: (String) -> Unit,
    onDismiss: () -> Unit,
    externalAudioTracks: List<AudioTrackSource> = emptyList(),
    selectedExternalAudioTrackId: String? = null,
    onExternalAudioTrackSelected: ((AudioTrackSource) -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    var selectedTab by remember { mutableIntStateOf(0) } // 0: Качество, 1: Озвучка, 2: Скорость
    val speedList = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val tabQualityFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        tabQualityFocusRequester.requestFocus()
    }

    val exoAudioTracks = remember(exoPlayer, exoPlayer.currentTracks) {
        extractExoAudioTracks(exoPlayer)
    }

    val availableQualities = remember(exoPlayer) {
        val tracks = exoPlayer.currentTracks
        val qualityList = mutableListOf<VideoQualityOption>()
        qualityList.add(VideoQualityOption("Авто", 0, 0))

        val heights = mutableSetOf<Int>()
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    if (format.height > 0) {
                        heights.add(format.height)
                    }
                }
            }
        }

        val sortedHeights = heights.sortedDescending()
        for (h in sortedHeights) {
            val (label, width, targetH) = when {
                h >= 1800 -> Triple("2160p (4K)", 3840, 2160)
                h >= 1200 -> Triple("1440p (2K)", 2560, 1440)
                h >= 900 -> Triple("1080p (FHD)", 1920, 1080)
                h >= 576 -> Triple("720p (HD)", 1280, 720)
                h >= 400 -> Triple("480p (SD)", 854, 480)
                h >= 288 -> Triple("360p", 640, 360)
                h >= 180 -> Triple("240p", 426, 240)
                else -> Triple("144p", 256, 144)
            }
            if (qualityList.none { it.label == label }) {
                qualityList.add(VideoQualityOption(label, width, targetH))
            }
        }

        if (qualityList.size == 1) {
            listOf(
                VideoQualityOption("Авто", 0, 0),
                VideoQualityOption("1080p (FHD)", 1920, 1080),
                VideoQualityOption("720p (HD)", 1280, 720),
                VideoQualityOption("480p (SD)", 854, 480),
                VideoQualityOption("360p", 640, 360),
                VideoQualityOption("240p", 426, 240),
                VideoQualityOption("144p", 256, 144)
            )
        } else {
            qualityList
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            onClick = {},
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(16.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = colorScheme.surface,
                focusedContainerColor = colorScheme.surface
            ),
            modifier = Modifier.widthIn(max = 560.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .focusRestorer(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Настройки видео",
                    color = colorScheme.onSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRestorer(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { selectedTab = 0 },
                        colors = ButtonDefaults.colors(
                            containerColor = if (selectedTab == 0) colorScheme.surfaceVariant else colorScheme.surface,
                            contentColor = colorScheme.onSurface,
                            focusedContainerColor = colorScheme.primary,
                            focusedContentColor = colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(tabQualityFocusRequester)
                    ) {
                        Text("Качество", maxLines = 1)
                    }

                    Button(
                        onClick = { selectedTab = 1 },
                        colors = ButtonDefaults.colors(
                            containerColor = if (selectedTab == 1) colorScheme.surfaceVariant else colorScheme.surface,
                            contentColor = colorScheme.onSurface,
                            focusedContainerColor = colorScheme.primary,
                            focusedContentColor = colorScheme.onPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Озвучка", maxLines = 1)
                    }

                    Button(
                        onClick = { selectedTab = 2 },
                        colors = ButtonDefaults.colors(
                            containerColor = if (selectedTab == 2) colorScheme.surfaceVariant else colorScheme.surface,
                            contentColor = colorScheme.onSurface,
                            focusedContainerColor = colorScheme.primary,
                            focusedContentColor = colorScheme.onPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Скорость", maxLines = 1)
                    }
                }

                when (selectedTab) {
                    0 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRestorer(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            availableQualities.forEach { qOption ->
                                val isSelected = currentQuality == qOption.label
                                Surface(
                                    onClick = {
                                        onQualitySelected(qOption.label)
                                        val params = exoPlayer.trackSelectionParameters.buildUpon()
                                        if (qOption.label == "Авто" || qOption.height == 0) {
                                            params.clearVideoSizeConstraints()
                                                .setForceHighestSupportedBitrate(false)
                                        } else {
                                            params.setMaxVideoSize(qOption.width, qOption.height)
                                                .setForceHighestSupportedBitrate(true)
                                                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                                        }
                                        exoPlayer.trackSelectionParameters = params.build()
                                        onDismiss()
                                    },
                                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (isSelected) colorScheme.surfaceVariant else colorScheme.surface,
                                        contentColor = colorScheme.onSurface,
                                        focusedContainerColor = colorScheme.primary,
                                        focusedContentColor = colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = qOption.label,
                                        fontSize = 15.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                    1 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRestorer(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (exoAudioTracks.isNotEmpty()) {
                                exoAudioTracks.forEach { track ->
                                    Surface(
                                        onClick = {
                                            val override = TrackSelectionOverride(track.group.mediaTrackGroup, listOf(track.trackIndex))
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                                                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                                                .addOverride(override)
                                                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                                .build()
                                            onDismiss()
                                        },
                                        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                        colors = ClickableSurfaceDefaults.colors(
                                            containerColor = if (track.isSelected) colorScheme.surfaceVariant else colorScheme.surface,
                                            contentColor = colorScheme.onSurface,
                                            focusedContainerColor = colorScheme.primary,
                                            focusedContentColor = colorScheme.onPrimary
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = track.label,
                                            fontSize = 15.sp,
                                            fontWeight = if (track.isSelected) FontWeight.Bold else FontWeight.Normal,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                            } else if (externalAudioTracks.isNotEmpty()) {
                                externalAudioTracks.forEach { track ->
                                    val isSelected = track.id == selectedExternalAudioTrackId
                                    Surface(
                                        onClick = {
                                            onExternalAudioTrackSelected?.invoke(track)
                                            onDismiss()
                                        },
                                        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                        colors = ClickableSurfaceDefaults.colors(
                                            containerColor = if (isSelected) colorScheme.surfaceVariant else colorScheme.surface,
                                            contentColor = colorScheme.onSurface,
                                            focusedContainerColor = colorScheme.primary,
                                            focusedContentColor = colorScheme.onPrimary
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = track.name,
                                            fontSize = 15.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "Доступна только одна аудиодорожка",
                                    color = colorScheme.onSurfaceVariant,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRestorer(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val currentSpeed = exoPlayer.playbackParameters.speed
                            speedList.forEach { speed ->
                                val isSelected = currentSpeed == speed
                                Surface(
                                    onClick = {
                                        exoPlayer.playbackParameters = PlaybackParameters(speed)
                                        onDismiss()
                                    },
                                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (isSelected) colorScheme.surfaceVariant else colorScheme.surface,
                                        contentColor = colorScheme.onSurface,
                                        focusedContainerColor = colorScheme.primary,
                                        focusedContentColor = colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "${speed}x",
                                        fontSize = 15.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
