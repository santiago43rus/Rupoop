package com.santiago43rus.rupoop.player

import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.santiago43rus.rupoop.util.PlayerState
import com.santiago43rus.rupoop.util.extractId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun PlaybackController.toggleBackgroundPlayback() {
    isBackgroundPlaybackEnabled = !isBackgroundPlaybackEnabled
    settingsManager.backgroundPlaybackEnabled = isBackgroundPlaybackEnabled
    syncPlaybackService()
}

@OptIn(UnstableApi::class)
fun PlaybackController.setAudioOnlyMode(enabled: Boolean) {
    isAudioOnlyMode = enabled
    settingsManager.audioOnlyMode = enabled
    val params = exoPlayer.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, enabled)
        .build()
    exoPlayer.trackSelectionParameters = params
}

@OptIn(UnstableApi::class)
fun PlaybackController.toggleAudioOnlyMode() {
    val enable = !isAudioOnlyMode
    val v = currentVideo
    if (v != null && v.videoUrl.startsWith("http")) playVideo(v, currentVideoList, isPlaylistMode, audioOnly = enable)
    else setAudioOnlyMode(enable)
}

@OptIn(UnstableApi::class)
internal fun PlaybackController.syncPlaybackService() {
    val shouldRun = playerState != PlayerState.CLOSED && isBackgroundPlaybackEnabled
    if (shouldRun) {
        try {
            val intent = Intent(context, com.santiago43rus.rupoop.service.PlaybackService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            Log.e("Rupoop", "Failed to start PlaybackService", e)
        }
    } else {
        try {
            val intent = Intent(context, com.santiago43rus.rupoop.service.PlaybackService::class.java)
            context.stopService(intent)
        } catch (e: Exception) {
            Log.e("Rupoop", "Failed to stop PlaybackService", e)
        }
    }
}

// ── Periodic progress saving ──
fun PlaybackController.startProgressSaving() {
    progressSavingJob?.cancel()
    progressSavingJob = scope.launch {
        while (true) {
            delay(15000)
            if (isPlaying && currentVideo != null) {
                extractId(currentVideo!!.videoUrl)?.let { id ->
                    registryManager.updateWatchProgress(id, exoPlayer.currentPosition, exoPlayer.duration)
                    onRegistryUpdate(registryManager.registry)
                    pushToGitHub()
                }
            }
        }
    }
}

fun PlaybackController.stopProgressSaving() {
    progressSavingJob?.cancel()
}
