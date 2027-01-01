package com.santiago43rus.rupoop.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.santiago43rus.rupoop.network.RetrofitClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

@Serializable
enum class DownloadStatus {
    PENDING, DOWNLOADING, PAUSED, COMPLETED, ERROR, CANCELLED
}

@Serializable
data class DownloadItem(
    val videoId: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val filePath: String? = null,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val progress: Int = 0,
    val error: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val downloadedSegments: Int = 0,
    val totalSegments: Int = 0,
    val sourceUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val quality: String = "1080"
)

class DownloadTracker private constructor(private val context: Context) {
    private val json = RetrofitClient.json
    private val file = File(context.filesDir, "downloads.json")
    private val lock = Any()

    private val _downloads = MutableStateFlow<List<DownloadItem>>(loadLocal())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    companion object {
        @Volatile
        private var instance: DownloadTracker? = null

        fun getInstance(context: Context): DownloadTracker {
            return instance ?: synchronized(this) {
                instance ?: DownloadTracker(context.applicationContext).also { instance = it }
            }
        }
    }

    fun addDownload(item: DownloadItem) {
        synchronized(lock) {
            val list = _downloads.value.toMutableList()
            list.removeAll { it.videoId == item.videoId }
            list.add(0, item)
            updateLocked(list)
        }
    }

    fun updateProgress(videoId: String, progress: Int, downloaded: Int = 0, total: Int = 0) {
        synchronized(lock) {
            val list = _downloads.value.toMutableList()
            val index = list.indexOfFirst { it.videoId == videoId }
            if (index != -1) {
                val current = list[index]
                if (current.status == DownloadStatus.CANCELLED || current.status == DownloadStatus.COMPLETED) {
                    return
                }
                list[index] = current.copy(
                    progress = progress,
                    status = DownloadStatus.DOWNLOADING,
                    downloadedSegments = downloaded,
                    totalSegments = total
                )
                updateLocked(list)
            }
        }
    }

    fun updateStatus(videoId: String, status: DownloadStatus, error: String? = null, filePath: String? = null) {
        synchronized(lock) {
            val list = _downloads.value.toMutableList()
            val index = list.indexOfFirst { it.videoId == videoId }
            if (index != -1) {
                list[index] = list[index].copy(
                    status = status,
                    error = error,
                    filePath = filePath ?: list[index].filePath,
                    progress = if (status == DownloadStatus.COMPLETED) 100 else list[index].progress
                )
                updateLocked(list)
            }
        }
    }

    fun removeDownload(videoId: String) {
        synchronized(lock) {
            val list = _downloads.value.toMutableList()
            if (list.removeAll { it.videoId == videoId }) {
                updateLocked(list)
            }
        }
    }

    fun deleteFile(filePath: String): Boolean {
        val target = File(filePath)
        if (!target.exists()) return true

        // Try to delete via MediaStore first
        val uri = MediaStore.Files.getContentUri("external")
        val selection = MediaStore.MediaColumns.DATA + "=?"
        val selectionArgs = arrayOf(filePath)

        try {
            val rowsDeleted = context.contentResolver.delete(uri, selection, selectionArgs)
            if (rowsDeleted > 0) {
                Log.d("DownloadTracker", "Deleted file via MediaStore: $filePath")
                return true
            }
        } catch (e: Exception) {
            Log.e("DownloadTracker", "Error deleting via MediaStore", e)
        }

        // Fallback to direct File delete
        try {
            if (target.delete()) {
                Log.d("DownloadTracker", "Deleted file via File API: $filePath")
                return true
            }
        } catch (e: Exception) {
            Log.e("DownloadTracker", "Error deleting via File API", e)
        }
        return false
    }

    fun getUriFromFilePath(context: Context, filePath: String): Uri? {
        return DownloadIndexer.getUriFromFilePath(context, filePath)
    }

    fun indexSavedFiles() {
        val parsedItems = DownloadIndexer.indexSavedFiles(context)
        if (parsedItems.isEmpty()) return

        synchronized(lock) {
            val currentList = _downloads.value.toMutableList()
            var changed = false

            for (parsedItem in parsedItems) {
                val existing = currentList.find { it.videoId == parsedItem.videoId }
                if (existing == null) {
                    currentList.add(parsedItem)
                    changed = true
                } else if (existing.status != DownloadStatus.DOWNLOADING &&
                    existing.status != DownloadStatus.PAUSED &&
                    existing.status != DownloadStatus.PENDING &&
                    (existing.filePath != parsedItem.filePath || existing.status != DownloadStatus.COMPLETED)
                ) {
                    val idx = currentList.indexOf(existing)
                    currentList[idx] = existing.copy(
                        status = DownloadStatus.COMPLETED,
                        progress = 100,
                        filePath = parsedItem.filePath
                    )
                    changed = true
                }
            }

            if (changed) {
                currentList.sortByDescending { it.timestamp }
                updateLocked(currentList)
            }
        }
    }

    fun refresh() {
        synchronized(lock) {
            _downloads.value = loadLocal()
        }
    }

    private fun updateLocked(list: List<DownloadItem>) {
        _downloads.value = list
        saveLocal(list)
    }

    private fun loadLocal(): List<DownloadItem> {
        return if (file.exists()) {
            try {
                val text = file.readText().trim()
                if (text.isEmpty()) emptyList() else json.decodeFromString(text)
            } catch (e: Exception) {
                Log.e("DownloadTracker", "Load error", e)
                emptyList()
            }
        } else emptyList()
    }

    private fun saveLocal(data: List<DownloadItem>) {
        try {
            val tmpFile = File(file.parentFile, "${file.name}.tmp")
            tmpFile.writeText(json.encodeToString(data))
            if (!tmpFile.renameTo(file)) {
                file.writeText(json.encodeToString(data))
                tmpFile.delete()
            }
        } catch (e: Exception) {
            Log.e("DownloadTracker", "Save error", e)
        }
    }
}
