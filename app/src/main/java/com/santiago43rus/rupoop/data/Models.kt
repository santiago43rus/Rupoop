package com.santiago43rus.rupoop.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RutubeResponse(
    @SerialName("video_balancer") val videoBalancer: VideoBalancer? = null,
    @SerialName("live_streams") val liveStreams: RutubeLiveStreams? = null,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    val tags: List<Tag>? = emptyList(),
    val duration: Int? = null
)

@Serializable
data class RutubeLiveStreams(
    val hls: List<RutubeLiveStreamItem>? = emptyList()
)

@Serializable
data class RutubeLiveStreamItem(
    val url: String? = null
)

@Serializable
data class Tag(val name: String)

@Serializable
data class VideoBalancer(val m3u8: String? = null)

@Serializable
data class SearchResponse(val results: List<SearchResult> = emptyList())

@Serializable
data class RutubeShortsResponse(
    @SerialName("batch_type") val batchType: Int? = null,
    val next: String? = null,
    val results: List<SearchResult> = emptyList()
)

@Serializable
data class SearchResult(
    @SerialName("video_url") val videoUrl: String,
    val title: String,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    val author: Author? = null,
    val duration: Int? = null,
    val tags: List<String>? = emptyList(),
    @SerialName("created_ts") val createdTs: String? = null,
    @SerialName("publication_ts") val publicationTs: String? = null,
    val hits: Int? = null,
    @SerialName("is_livestream") val isLivestream: Boolean? = null,
    @SerialName("is_on_air") val isOnAir: Boolean? = null,
    @SerialName("stream_type") val streamType: String? = null,
    val isLiveOverride: Boolean? = null,
    val isStreamRecordOverride: Boolean? = null
) {
    val isActiveLiveStream: Boolean
        get() {
            if (isLiveOverride != null) return isLiveOverride
            if (isStreamRecordOverride == true) return false
            if (isOnAir == true) return true
            if (isLivestream == true) {
                if (isOnAir == false) return false
                if (streamType.equals("broadcast", ignoreCase = true)) return true
                return (duration ?: 0) == 0
            }
            val lowerUrl = videoUrl.lowercase()
            if (lowerUrl.contains("live.vkvideo.ru/") || lowerUrl.contains("vkplay.live/")) {
                return (duration ?: 0) == 0
            }
            return false
        }

    val isStreamRecord: Boolean
        get() {
            if (isActiveLiveStream) return false
            if (isStreamRecordOverride != null) return isStreamRecordOverride
            if (isLivestream == true && isOnAir == false) return true
            val st = streamType?.lowercase()
            if (st == "record" || st == "archive" || st == "vod") return true
            val lowerUrl = videoUrl.lowercase()
            if (lowerUrl.contains("vkvideo.ru/live-") || lowerUrl.contains("vk.com/live-")) {
                return (duration ?: 0) > 0
            }
            return false
        }
}

@Serializable
data class AuthorSearchResponse(
    val count: Int = 0,
    @SerialName("has_next") val hasNext: Boolean = false,
    val results: List<AuthorSearchItem> = emptyList()
)

@Serializable
data class AuthorSearchItem(
    val id: Long,
    val name: String,
    val description: String? = null,
    val picture: String? = null,
    val icon: String? = null,
    @SerialName("absolute_url") val absoluteUrl: String? = null,
    @SerialName("video_count") val videoCount: Int? = null,
    @SerialName("subscribers_count") val subscribersCount: Int? = null,
    @SerialName("is_official") val isOfficial: Boolean = false
)

@Serializable
data class Author(
    val id: Long? = null,
    val name: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val platform: String? = null,
    val url: String? = null,
    val subscribersCount: Int? = null,
    val videoCount: Int? = null
)

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val videos: List<SearchResult> = emptyList(),
    val sourceUrl: String? = null,
    val orderUpdatedAt: Long = 0L
)

@Serializable
data class ChannelPlaylist(
    val id: Long,
    val title: String,
    @SerialName("videos_count") val videosCount: Int = 0,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("created_ts") val createdTs: String? = null,
    @SerialName("last_modified_ts") val lastModifiedTs: String? = null,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    val author: Author? = null
)

@Serializable
data class ChannelPlaylistsResponse(
    @SerialName("has_next") val hasNext: Boolean = false,
    val results: List<ChannelPlaylist> = emptyList()
)

@Serializable
data class PlaylistVideosResponse(
    @SerialName("has_next") val hasNext: Boolean = false,
    val results: List<SearchResult> = emptyList()
)

@Serializable
data class UserRegistry(
    val watchHistory: List<WatchHistoryItem> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val tagWeights: Map<String, Float> = emptyMap(),
    val subscriptions: List<Author> = emptyList(),
    val likedVideos: List<SearchResult> = emptyList(),
    val watchLater: List<SearchResult> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val hiddenVideos: List<String> = emptyList(),
    val hiddenTitles: List<String> = emptyList(),
    val dislikedVideos: List<String> = emptyList(),
    val hiddenVideosList: List<SearchResult> = emptyList(),
    val dislikedVideosList: List<SearchResult> = emptyList(),
    val appSettings: AppSettings = AppSettings(),
    val lastSynced: Long = System.currentTimeMillis(),
    val watchHistoryClearedAt: Long = 0,
    val searchHistoryClearedAt: Long = 0,
    val addedAt: Map<String, Long> = emptyMap(),
    val tombstones: Map<String, Long> = emptyMap()
)

@Serializable
data class WatchHistoryItem(
    val videoId: String,
    val timestamp: Long,
    val progress: Long,
    val totalDuration: Long,
    val title: String? = null,
    val thumbnailUrl: String? = null,
    val authorName: String? = null,
    @SerialName("author_avatar_url") val authorAvatarUrl: String? = null,
    @SerialName("author_id") val authorId: Long? = null,
    val videoUrl: String = ""
)

@Serializable
data class AppSettings(
    val theme: String = "dark",
    val language: String = "ru",
    val videoQuality: String = "auto",
    val adultContentEnabled: Boolean = true,
    val kidsContentEnabled: Boolean = true,
    val downloadQuality: String = "1080",
    val askDownloadQuality: Boolean = false,
    val syncFrequencyHours: Int = 24,
    val maxConcurrentDownloads: Int = 1,
    val enabledGenres: List<String> = listOf(
        "аниме", "боевики", "комедии", "фантастика", "ужасы",
        "драма", "документальные", "мультфильмы", "мультсериалы", "сериалы"
    ),
    val autoPlayNext: Boolean = true,
    val autoPlayDelaySeconds: Int = 5,
    val doubleTapSeekDuration: Int = 10,
    val appIcon: String = "system",
    val showDownloadNotifications: Boolean = true,
    val isEasterEggUnlocked: Boolean = false,
    val pipEnabled: Boolean = true,
    val preferredAudioLanguage: String = "ru",
    val updatedAt: Long = 0L
)

@Serializable
data class Gist(val id: String, val files: Map<String, GistFile>)

@Serializable
data class GistFile(val content: String? = null, val filename: String? = null)

@Serializable
data class GistRequest(val description: String, val public: Boolean, val files: Map<String, GistFile>)

@Serializable
data class GitHubUser(
    val login: String,
    @SerialName("avatar_url") val avatarUrl: String? = null
)

@Serializable
data class DeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("expires_in") val expiresIn: Int = 900,
    val interval: Int = 5
)

@Serializable
data class DeviceCodeRequest(
    @SerialName("device_code") val deviceCode: String
)

@Serializable
data class DeviceTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("token_type") val tokenType: String? = null,
    val scope: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null
)
