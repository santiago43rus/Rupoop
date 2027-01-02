package com.santiago43rus.rupoop

import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.santiago43rus.rupoop.data.GitHubUser
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.ChannelPlaylist
import com.santiago43rus.rupoop.data.Playlist
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.service.DownloadService
import com.santiago43rus.rupoop.player.playLocalFile
import com.santiago43rus.rupoop.player.*
import com.santiago43rus.rupoop.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ── Navigation Property Delegation ──
var AppViewModel.currentNav: NavItem
    get() = navigationController.currentNav
    set(value) { navigationController.currentNav = value }

var AppViewModel.currentLibSub: LibrarySubScreen
    get() = navigationController.currentLibSub
    set(value) { navigationController.currentLibSub = value }

var AppViewModel.selectedPlaylist: Playlist?
    get() = navigationController.selectedPlaylist
    set(value) { navigationController.selectedPlaylist = value }

var AppViewModel.selectedAuthor: Author?
    get() = navigationController.selectedAuthor
    set(value) { navigationController.selectedAuthor = value }

var AppViewModel.isAuthorVisible: Boolean
    get() = navigationController.isAuthorVisible
    set(value) { navigationController.isAuthorVisible = value }

var AppViewModel.isSettingsVisible: Boolean
    get() = navigationController.isSettingsVisible
    set(value) { navigationController.isSettingsVisible = value }

var AppViewModel.isHiddenVideosVisible: Boolean
    get() = navigationController.isHiddenVideosVisible
    set(value) { navigationController.isHiddenVideosVisible = value }


var AppViewModel.isSearchVisible: Boolean
    get() = navigationController.isSearchVisible
    set(value) { navigationController.isSearchVisible = value }

var AppViewModel.isPortraitLocked: Boolean
    get() = playbackController.isPortraitLocked
    set(value) { playbackController.isPortraitLocked = value }

var AppViewModel.overlayOrder: List<OverlayState>
    get() = navigationController.overlayOrder
    set(value) { navigationController.overlayOrder = value }

fun AppViewModel.restoreSearchStateForTab(tab: NavItem) = navigationController.restoreSearchStateForTab(tab)
fun AppViewModel.clearCurrentSearchStack() = navigationController.clearCurrentSearchStack()
fun AppViewModel.handleBack(): Boolean {
    if (isFullscreenVideo) {
        val config = context.resources.configuration
        if (config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && config.smallestScreenWidthDp < 600) {
            isPortraitLocked = true
        }
        toggleFullscreen(false, true)
        return true
    }
    if (isAuthorVisible && selectedChannelPlaylist != null) {
        closeChannelPlaylist()
        return true
    }
    return navigationController.handleBack()
}

// ── Playback Property Delegation ──
val AppViewModel.exoPlayer: ExoPlayer
    get() = playbackController.exoPlayer

@get:UnstableApi
@set:UnstableApi
var AppViewModel.currentVideoList: List<SearchResult>
    get() = playbackController.currentVideoList
    set(value) { playbackController.currentVideoList = value }

var AppViewModel.currentVideoIndex: Int
    get() = playbackController.currentVideoIndex
    set(value) { playbackController.currentVideoIndex = value }

var AppViewModel.isPlaylistMode: Boolean
    get() = playbackController.isPlaylistMode
    set(value) { playbackController.isPlaylistMode = value }

var AppViewModel.playerState: PlayerState
    get() = playbackController.playerState
    set(value) { playbackController.playerState = value }

var AppViewModel.playerTransitionProgress: Float
    get() = playbackController.playerTransitionProgress
    set(value) { playbackController.playerTransitionProgress = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.currentVideo: SearchResult?
    get() = playbackController.currentVideo
    set(value) { playbackController.currentVideo = value }

var AppViewModel.isFullscreenVideo: Boolean
    get() = playbackController.isFullscreenVideo
    set(value) { playbackController.isFullscreenVideo = value }

var AppViewModel.isFullscreenTriggeredManually: Boolean
    get() = playbackController.isFullscreenTriggeredManually
    set(value) { playbackController.isFullscreenTriggeredManually = value }

var AppViewModel.isPlaying: Boolean
    get() = playbackController.isPlaying
    set(value) { playbackController.isPlaying = value }

var AppViewModel.isZoomed: Boolean
    get() = playbackController.isZoomed
    set(value) { playbackController.isZoomed = value }

var AppViewModel.isBuffering: Boolean
    get() = playbackController.isBuffering
    set(value) { playbackController.isBuffering = value }

var AppViewModel.isBackgroundPlaybackEnabled: Boolean
    get() = playbackController.isBackgroundPlaybackEnabled
    set(value) { playbackController.isBackgroundPlaybackEnabled = value }

var AppViewModel.isAudioOnlyMode: Boolean
    get() = playbackController.isAudioOnlyMode
    set(value) { playbackController.isAudioOnlyMode = value }

var AppViewModel.isFastForwarding: Boolean
    get() = playbackController.isFastForwarding
    set(value) { playbackController.isFastForwarding = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.relatedVideos: List<SearchResult>
    get() = playbackController.relatedVideos
    set(value) { playbackController.relatedVideos = value }

@UnstableApi
fun AppViewModel.playVideo(video: SearchResult, list: List<SearchResult>? = null, isPlaylist: Boolean = false, audioOnly: Boolean = isAudioOnlyMode) {
    playbackController.playVideo(video, list, isPlaylist, audioOnly)
}
fun AppViewModel.playNext() = playbackController.playNext()
fun AppViewModel.playPrevious() = playbackController.playPrevious()
@UnstableApi
fun AppViewModel.playLocalFile(filePath: String, title: String, list: List<SearchResult>? = null, isPlaylist: Boolean = false) {
    playbackController.playLocalFile(filePath, title, list, isPlaylist)
}
fun AppViewModel.closePlayer() = playbackController.closePlayer()
fun AppViewModel.startProgressSaving(): Unit = playbackController.startProgressSaving()
fun AppViewModel.stopProgressSaving(): Unit = playbackController.stopProgressSaving()
fun AppViewModel.toggleBackgroundPlayback(): Unit = playbackController.toggleBackgroundPlayback()
fun AppViewModel.toggleAudioOnlyMode(): Unit = playbackController.toggleAudioOnlyMode()

// ── Auth Property Delegation ──
var AppViewModel.isAuthenticating: Boolean
    get() = authController.isAuthenticating
    set(value) { authController.isAuthenticating = value }

var AppViewModel.isAuthenticated: Boolean
    get() = authController.isAuthenticated
    set(value) { authController.isAuthenticated = value }

var AppViewModel.githubUser: GitHubUser?
    get() = authController.githubUser
    set(value) { authController.githubUser = value }

var AppViewModel.isAccountMenuExpanded: Boolean
    get() = authController.isAccountMenuExpanded
    set(value) { authController.isAccountMenuExpanded = value }

fun AppViewModel.initializeApp() = authController.initializeApp()
fun AppViewModel.processAuthResponse(response: net.openid.appauth.AuthorizationResponse) = authController.processAuthResponse(response)
fun AppViewModel.onAuthSuccess(token: String) = authController.onAuthSuccess(token)
fun AppViewModel.logout() = authController.logout()

// ── Search Property Delegation ──
var AppViewModel.searchQuery: String
    get() = searchController.searchQuery
    set(value) { searchController.searchQuery = value }

var AppViewModel.searchSuggestions: List<String>
    get() = searchController.searchSuggestions
    set(value) { searchController.searchSuggestions = value }

var AppViewModel.isSearchExpanded: Boolean
    get() = searchController.isSearchExpanded
    set(value) { searchController.isSearchExpanded = value }

var AppViewModel.searchSortOrder: String?
    get() = searchController.searchSortOrder
    set(value) { searchController.searchSortOrder = value }

var AppViewModel.selectedSearchSource: com.santiago43rus.rupoop.data.SearchSource
    get() = searchController.selectedSearchSource
    set(value) { searchController.selectedSearchSource = value }

var AppViewModel.selectedSearchSortOption: com.santiago43rus.rupoop.data.SearchSortOption
    get() = searchController.selectedSortOption
    set(value) { searchController.selectedSortOption = value }

var AppViewModel.selectedSearchDurationFilter: com.santiago43rus.rupoop.data.SearchDurationFilter
    get() = searchController.selectedDurationFilter
    set(value) { searchController.selectedDurationFilter = value }

var AppViewModel.selectedSearchStreamFilter: com.santiago43rus.rupoop.data.SearchStreamFilter
    get() = searchController.selectedStreamFilter
    set(value) { searchController.selectedStreamFilter = value }

val AppViewModel.searchChannels: List<Author>
    get() = searchController.searchChannels

fun AppViewModel.updateSearchQuery(query: String) = searchController.updateSearchQuery(query)
fun AppViewModel.selectSearchSource(source: com.santiago43rus.rupoop.data.SearchSource) = searchController.selectSearchSource(source)
fun AppViewModel.selectSearchSortOption(option: com.santiago43rus.rupoop.data.SearchSortOption) = searchController.selectSortOption(option)
fun AppViewModel.selectSearchDurationFilter(filter: com.santiago43rus.rupoop.data.SearchDurationFilter) = searchController.selectDurationFilter(filter)
fun AppViewModel.selectSearchStreamFilter(filter: com.santiago43rus.rupoop.data.SearchStreamFilter) = searchController.selectStreamFilter(filter)
@UnstableApi
fun AppViewModel.performSearch(query: String, ordering: String? = searchSortOrder) = searchController.performSearch(query, ordering)

// ── Feed Property Delegation ──
@get:UnstableApi
@set:UnstableApi
var AppViewModel.homeVideos: List<SearchResult>
    get() = contentFeedController.homeVideos
    set(value) { contentFeedController.homeVideos = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.shortsVideos: List<SearchResult>
    get() = contentFeedController.shortsVideos
    set(value) { contentFeedController.shortsVideos = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.liveVideos: List<SearchResult>
    get() = contentFeedController.liveVideos
    set(value) { contentFeedController.liveVideos = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.subscriptionVideos: List<SearchResult>
    get() = contentFeedController.subscriptionVideos
    set(value) { contentFeedController.subscriptionVideos = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.authorVideos: List<SearchResult>
    get() = contentFeedController.authorVideos
    set(value) { contentFeedController.authorVideos = value }

var AppViewModel.isHomeLoadingMore: Boolean
    get() = contentFeedController.isHomeLoadingMore
    set(value) { contentFeedController.isHomeLoadingMore = value }

var AppViewModel.isRefreshingHome: Boolean
    get() = contentFeedController.isRefreshingHome
    set(value) { contentFeedController.isRefreshingHome = value }

var AppViewModel.isShortsLoadingMore: Boolean
    get() = contentFeedController.isShortsLoadingMore
    set(value) { contentFeedController.isShortsLoadingMore = value }

var AppViewModel.isRefreshingShorts: Boolean
    get() = contentFeedController.isRefreshingShorts
    set(value) { contentFeedController.isRefreshingShorts = value }

var AppViewModel.hasMoreShortsVideos: Boolean
    get() = contentFeedController.hasMoreShortsVideos
    set(value) { contentFeedController.hasMoreShortsVideos = value }

var AppViewModel.isShortsPlayerOpen: Boolean
    get() = contentFeedController.isShortsPlayerOpen
    set(value) { contentFeedController.isShortsPlayerOpen = value }

@get:UnstableApi
@set:UnstableApi
var AppViewModel.shortsPlayerQueue: List<SearchResult>
    get() = contentFeedController.shortsPlayerQueue
    set(value) { contentFeedController.shortsPlayerQueue = value }

var AppViewModel.shortsPlayerInitialIndex: Int
    get() = contentFeedController.shortsPlayerInitialIndex
    set(value) { contentFeedController.shortsPlayerInitialIndex = value }

val AppViewModel.isShortsPlayerLoadingMore: Boolean
    get() = contentFeedController.isShortsPlayerLoadingMore

var AppViewModel.isLiveLoadingMore: Boolean
    get() = contentFeedController.isLiveLoadingMore
    set(value) { contentFeedController.isLiveLoadingMore = value }

var AppViewModel.isRefreshingLive: Boolean
    get() = contentFeedController.isRefreshingLive
    set(value) { contentFeedController.isRefreshingLive = value }

var AppViewModel.hasMoreLiveVideos: Boolean
    get() = contentFeedController.hasMoreLiveVideos
    set(value) { contentFeedController.hasMoreLiveVideos = value }

var AppViewModel.isAuthorLoadingMore: Boolean
    get() = contentFeedController.isAuthorLoadingMore
    set(value) { contentFeedController.isAuthorLoadingMore = value }

var AppViewModel.isRefreshingAuthor: Boolean
    get() = contentFeedController.isRefreshingAuthor
    set(value) { contentFeedController.isRefreshingAuthor = value }

var AppViewModel.authorPage: Int
    get() = contentFeedController.authorPage
    set(value) { contentFeedController.authorPage = value }

var AppViewModel.hasMoreAuthorVideos: Boolean
    get() = contentFeedController.hasMoreAuthorVideos
    set(value) { contentFeedController.hasMoreAuthorVideos = value }

var AppViewModel.isSubsLoadingMore: Boolean
    get() = contentFeedController.isSubsLoadingMore
    set(value) { contentFeedController.isSubsLoadingMore = value }

var AppViewModel.isRefreshingSubs: Boolean
    get() = contentFeedController.isRefreshingSubs
    set(value) { contentFeedController.isRefreshingSubs = value }

var AppViewModel.hasMoreSubsVideos: Boolean
    get() = contentFeedController.hasMoreSubsVideos
    set(value) { contentFeedController.hasMoreSubsVideos = value }

val AppViewModel.authorPlaylists: List<ChannelPlaylist>
    get() = contentFeedController.authorPlaylists

val AppViewModel.isLoadingAuthorPlaylists: Boolean
    get() = contentFeedController.isLoadingAuthorPlaylists

val AppViewModel.selectedChannelPlaylist: ChannelPlaylist?
    get() = contentFeedController.selectedChannelPlaylist

val AppViewModel.channelPlaylistVideos: List<SearchResult>
    get() = contentFeedController.channelPlaylistVideos

val AppViewModel.isLoadingChannelPlaylistVideos: Boolean
    get() = contentFeedController.isLoadingChannelPlaylistVideos

val AppViewModel.isLoadingMoreChannelPlaylistVideos: Boolean
    get() = contentFeedController.isLoadingMoreChannelPlaylistVideos

val AppViewModel.hasMoreChannelPlaylistVideos: Boolean
    get() = contentFeedController.hasMoreChannelPlaylistVideos

var AppViewModel.savingChannelPlaylistId: Long?
    get() = contentFeedController.savingChannelPlaylistId
    set(value) { contentFeedController.savingChannelPlaylistId = value }

fun AppViewModel.openChannelPlaylist(playlist: ChannelPlaylist) = contentFeedController.openChannelPlaylist(playlist)
fun AppViewModel.closeChannelPlaylist() = contentFeedController.closeChannelPlaylist()
fun AppViewModel.loadMoreChannelPlaylistVideos() = contentFeedController.loadChannelPlaylistVideos(isLoadMore = true)

@UnstableApi
fun AppViewModel.loadHome(isLoadMore: Boolean) = contentFeedController.loadHome(isLoadMore)
@UnstableApi
fun AppViewModel.loadShorts(isLoadMore: Boolean) = contentFeedController.loadShorts(isLoadMore)
@UnstableApi
fun AppViewModel.openShortsPlayer(video: SearchResult, sourceList: List<SearchResult>? = null) {
    // Останавливаем основной плеер, чтобы не было двойного звука
    exoPlayer.pause()
    isPlaying = false
    if (playerState != PlayerState.CLOSED) {
        playerState = PlayerState.CLOSED
    }
    contentFeedController.openShortsPlayer(video, sourceList)
}
@UnstableApi
fun AppViewModel.loadMoreShortsForPlayer(currentVideoId: String? = null) =
    contentFeedController.loadMoreShortsForPlayer(currentVideoId)
@UnstableApi
fun AppViewModel.removeShortFromPlayerQueue(videoUrl: String) =
    contentFeedController.removeShortFromPlayerQueue(videoUrl)
fun AppViewModel.closeShortsPlayer() = contentFeedController.closeShortsPlayer()
@UnstableApi
fun AppViewModel.loadLiveStreams(isLoadMore: Boolean) = contentFeedController.loadLiveStreams(isLoadMore)
@UnstableApi
fun AppViewModel.loadSubscriptions(isLoadMore: Boolean) = contentFeedController.loadSubscriptions(isLoadMore)
@UnstableApi
fun AppViewModel.loadAuthorVideos(author: Author, isLoadMore: Boolean) {
    if (!isLoadMore) {
        overlayOrder = overlayOrder.filter { it != OverlayState.AUTHOR } + OverlayState.AUTHOR
    }
    contentFeedController.loadAuthorVideos(author, isLoadMore) { selected ->
        selectedAuthor = selected
    }
}


