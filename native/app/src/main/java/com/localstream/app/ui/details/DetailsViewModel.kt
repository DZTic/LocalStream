package com.localstream.app.ui.details

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.PlaybackResolver
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.VideoUiSelectors
import com.localstream.app.domain.model.AttachedSubtitle
import com.localstream.app.domain.model.PlaylistInfo
import com.localstream.app.domain.model.TmdbEpisode
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class EpisodeUiState(
    val video: VideoItem,
    val tmdbEpisode: TmdbEpisode? = null,
    val isWatched: Boolean = false,
    val progressPercent: Float = 0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isExpanded: Boolean = false,
    val fallbackImageUrl: String? = null,
)

@Immutable
data class DetailsUiState(
    val videoGroup: VideoItem? = null,
    val metadata: TmdbMetadata? = null,
    val isWatched: Boolean = false,
    val watchPositionMs: Long = 0L,
    val watchDurationMs: Long = 0L,
    val activeEpisodeName: String? = null,
    val activeEpisodeNumber: Int? = null,
    val activeEpisodeLabel: String? = null,
    val userPlaylists: List<PlaylistInfo> = emptyList(),
    val selectedSeason: Int = 1,
    val availableSeasons: List<Int> = listOf(1),
    val episodes: List<EpisodeUiState> = emptyList(),
    val isLoadingTmdb: Boolean = false,
    val tmdbError: String? = null,
    val refreshSuccess: Boolean = false,
) {
    /** Titre dont l'affiche peut être corrigée : la série, ou le film en cours d'une saga. */
    val correctableVideo: VideoItem?
        get() = if (videoGroup?.isSeriesGroup == true && !videoGroup.isTvSeries) {
            videoGroup.episodes?.let { films -> films.find { it.name == activeEpisodeName } ?: films.firstOrNull() }
        } else {
            videoGroup?.takeUnless { PlaybackResolver.isStreamUrl(it.name) }
        }

    /** False pour un titre de l'historique dont le fichier n'est plus sur l'appareil. */
    val isPlayable: Boolean
        get() = videoGroup == null || !videoGroup.episodes.isNullOrEmpty() || PlaybackResolver.sourceOf(videoGroup) != null
}

private data class TmdbRefreshFeedback(
    val isLoading: Boolean,
    val error: String?,
    val success: Boolean,
)

@Suppress("TooManyFunctions", "LongMethod", "UNCHECKED_CAST", "CyclomaticComplexMethod")
class DetailsViewModel(
    val id: String,
    private val container: AppContainer,
) : ViewModel() {

    private val selectedSeasonFlow = MutableStateFlow(1)
    private val expandedEpisodesFlow = MutableStateFlow<Set<String>>(emptySet())
    private val isLoadingTmdbFlow = MutableStateFlow(false)
    private val tmdbErrorFlow = MutableStateFlow<String?>(null)
    private val refreshSuccessFlow = MutableStateFlow(false)
    private val cachedMetadataFlow = MutableStateFlow<TmdbMetadata?>(null)
    private val cachedEpisodesFlow = MutableStateFlow<Map<String, TmdbEpisode>>(emptyMap())

    private val refreshFeedbackFlow: StateFlow<TmdbRefreshFeedback> = combine(
        isLoadingTmdbFlow,
        tmdbErrorFlow,
        refreshSuccessFlow,
    ) { isLoading, error, success ->
        TmdbRefreshFeedback(isLoading = isLoading, error = error, success = success)
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, TmdbRefreshFeedback(isLoading = false, error = null, success = false))

    init {
        loadMetadata()
        viewModelScope.launch {
            container.tmdbRepository.matchCorrections.collect { corrected ->
                val group = findVideoGroup(id, container.videoRepository.getGroupedVideos())
                if (corrected.queryKey == VideoUiSelectors.metadataKey(group)) cachedMetadataFlow.value = corrected
            }
        }
    }

    private fun findVideoGroup(id: String, videos: List<VideoItem>): VideoItem {
        // Une adresse ne doit pas être rapprochée d'un film local au nom proche.
        if (PlaybackResolver.isStreamUrl(id)) return VideoItem(name = id, url = id)
        val clean = TitleCleaner.getCleanTitle(id)
        val rawVideos = container.videoRepository.getRawVideos()
        val isUrl = id.startsWith("http://") || id.startsWith("https://") ||
            id.startsWith("content://") || id.startsWith("file://")

        return videos.find { it.name == id || it.seriesName == id }
            ?: videos.find { it.name.equals(id, ignoreCase = true) || it.seriesName?.equals(id, ignoreCase = true) == true }
            ?: videos.find { it.name.equals(clean, ignoreCase = true) || it.seriesName?.equals(clean, ignoreCase = true) == true }
            ?: videos.find { group ->
                group.episodes?.any { ep ->
                    ep.name == id || ep.name.equals(id, ignoreCase = true) ||
                        ep.name.equals(clean, ignoreCase = true) ||
                        TitleCleaner.getCleanTitle(ep.name).equals(clean, ignoreCase = true)
                } == true
            }
            ?: rawVideos.find { it.name == id || it.name.equals(id, ignoreCase = true) || it.path == id }
            ?: VideoItem(name = id, url = if (isUrl) id else "", path = "", size = 0, duration = 0)
    }

    private fun loadMetadata() {
        viewModelScope.launch {
            val clean = TitleCleaner.getCleanTitle(id)
            val meta = container.tmdbRepository.getCachedMetadata(id)
                ?: container.tmdbRepository.getCachedMetadata(clean)
            if (meta != null) {
                cachedMetadataFlow.value = meta
            }

            combine(
                container.videoRepository.observeVideos,
                container.tmdbRepository.episodeCacheVersion,
            ) { videos, _ -> videos }.collect { videos ->
                val group = findVideoGroup(id, videos)

                val lookupName = if (group.isSeriesGroup && !group.seriesName.isNullOrEmpty()) {
                    group.seriesName
                } else {
                    group.name
                }

                group.episodes?.let { eps ->
                    loadEpisodesFromCache(lookupName, eps)
                }

                if (cachedMetadataFlow.value == null && !isLoadingTmdbFlow.value) {
                    isLoadingTmdbFlow.value = true
                    val result = container.tmdbRepository.fetchMetadataForVideo(group)
                    if (result.isSuccess) {
                        cachedMetadataFlow.value = result.getOrNull()
                        group.episodes?.let { eps ->
                            loadEpisodesFromCache(lookupName, eps)
                        }
                    }
                    isLoadingTmdbFlow.value = false
                }
            }
        }
    }

    private suspend fun loadEpisodesFromCache(lookupName: String, episodes: List<VideoItem>) {
        cachedEpisodesFlow.value = container.tmdbRepository.getCachedEpisodes(lookupName, episodes)
    }

    val uiState: StateFlow<DetailsUiState> = combine(
        listOf<Flow<*>>(
            container.videoRepository.observeVideos,
            container.watchStateRepository.observeWatched,
            container.watchStateRepository.observeUnwatchedPlaybackStates,
            container.playlistRepository.observePlaylists,
            selectedSeasonFlow,
            expandedEpisodesFlow,
            refreshFeedbackFlow,
            cachedMetadataFlow,
            cachedEpisodesFlow,
        )
    ) { args: Array<Any?> ->
        val videos = args[0] as List<VideoItem>
        val watchedSet = args[1] as Set<String>
        val playbackMap = args[2] as Map<String, PlaybackStateEntity>
        val playlists = args[3] as List<PlaylistInfo>
        val season = args[4] as Int
        val expandedSet = args[5] as Set<String>
        val refreshFeedback = args[6] as TmdbRefreshFeedback
        val meta = args[7] as TmdbMetadata?
        val cachedEpisodes = args[8] as Map<String, TmdbEpisode>

        val group = findVideoGroup(id, videos)

        val isGroupWatched = watchedSet.contains(group.name) ||
            (group.episodes?.isNotEmpty() == true && group.episodes.all { watchedSet.contains(it.name) })

        val matchedEp = group.episodes?.find { it.name == id || it.name.equals(id, ignoreCase = true) }

        val watchedMap = watchedSet.associateWith { true }
        val progressMap = playbackMap.mapValues { it.value.progressPct }
        val activeEp = matchedEp ?: VideoUiSelectors.getActiveEpisode(group, progressMap, watchedMap)
        val activeEpPb = activeEp?.let { playbackMap[it.name] }
        val posMs = activeEpPb?.positionMs ?: playbackMap[group.name]?.positionMs ?: 0L
        val durMs = if (activeEp != null && activeEp.duration > 0) {
            activeEp.duration * 1000L
        } else if (group.duration > 0) {
            group.duration * 1000L
        } else {
            val pct = activeEpPb?.progressPct ?: playbackMap[group.name]?.progressPct ?: 0.0
            if (pct > 0.0) (posMs / (pct / 100.0)).toLong() else 0L
        }
        val activeName = activeEp?.name ?: group.name
        val activeLabel = activeEp?.let { VideoUiSelectors.formatEpisodeLabel(group, it) }
        val activeNum = activeEp?.episode ?: group.episodes?.indexOfFirst { it.name == activeEp?.name }?.takeIf { it >= 0 }?.plus(1)

        val seasons = group.episodes?.mapNotNull { it.season }?.distinct()?.sorted()?.ifEmpty { listOf(1) } ?: listOf(1)
        val currentSeason = if (seasons.contains(season)) season else matchedEp?.season ?: seasons.firstOrNull() ?: 1

        val currentSeasonEpisodes = group.episodes?.filter { (it.season ?: 1) == currentSeason } ?: emptyList()

        val episodeUiStates = currentSeasonEpisodes.map { ep ->
            val epWatched = watchedSet.contains(ep.name)
            val epPb = playbackMap[ep.name]
            val epPos = epPb?.positionMs ?: 0L
            val epDur = if (ep.duration > 0) {
                ep.duration * 1000L
            } else {
                val pct = epPb?.progressPct ?: 0.0
                if (pct > 0.0) (epPos / (pct / 100.0)).toLong() else 0L
            }
            val epProgress = if (epDur > 0L) (epPos.toFloat() / epDur.toFloat()).coerceIn(0f, 1f) else 0f

            val tmdbEp = cachedEpisodes[ep.name]

            EpisodeUiState(
                video = ep,
                tmdbEpisode = tmdbEp,
                isWatched = epWatched,
                progressPercent = epProgress,
                positionMs = epPos,
                durationMs = epDur,
                isExpanded = expandedSet.contains(ep.name),
                fallbackImageUrl = meta?.backdropUrl() ?: meta?.posterUrl(),
            )
        }

        DetailsUiState(
            videoGroup = group,
            metadata = meta,
            isWatched = isGroupWatched,
            watchPositionMs = posMs,
            watchDurationMs = durMs,
            activeEpisodeName = activeName,
            activeEpisodeNumber = activeNum,
            activeEpisodeLabel = activeLabel,
            userPlaylists = playlists,
            selectedSeason = currentSeason,
            availableSeasons = seasons,
            episodes = episodeUiStates,
            isLoadingTmdb = refreshFeedback.isLoading,
            tmdbError = refreshFeedback.error,
            refreshSuccess = refreshFeedback.success,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DetailsUiState(),
    )

    fun selectSeason(season: Int) {
        selectedSeasonFlow.value = season
    }

    fun toggleEpisodeExpanded(episodeName: String) {
        val current = expandedEpisodesFlow.value
        expandedEpisodesFlow.value = if (current.contains(episodeName)) {
            current - episodeName
        } else {
            current + episodeName
        }
    }

    fun toggleGroupWatched() {
        val currentGroup = uiState.value.videoGroup ?: return
        val targetWatched = !uiState.value.isWatched
        viewModelScope.launch {
            container.watchStateRepository.setWatched(currentGroup.name, targetWatched)
            currentGroup.episodes?.forEach { ep ->
                container.watchStateRepository.setWatched(ep.name, targetWatched)
            }
        }
    }

    fun toggleEpisodeWatched(episodeName: String) {
        val currentGroup = uiState.value.videoGroup ?: return
        viewModelScope.launch {
            val episodes = currentGroup.episodes ?: emptyList()
            val ep = episodes.find { it.name == episodeName } ?: return@launch
            val isEpWatched = container.watchStateRepository.getWatched(ep.name)
            val newEpWatched = !isEpWatched
            container.watchStateRepository.setWatched(ep.name, newEpWatched)

            val updatedEpisodes = episodes.map { item ->
                if (item.name == ep.name) newEpWatched else container.watchStateRepository.getWatched(item.name)
            }
            if (updatedEpisodes.all { it }) {
                container.watchStateRepository.setWatched(currentGroup.name, true)
            } else {
                container.watchStateRepository.setWatched(currentGroup.name, false)
            }
        }
    }

    fun resetProgress(videoName: String) {
        viewModelScope.launch {
            container.watchStateRepository.savePlaybackState(
                videoName = videoName,
                positionMs = 0L,
                durationMs = 0L,
                progressPercent = 0,
            )
        }
    }

    /** Sous-titre choisi sur l'appareil pour [videoName]. [onResult] reçoit false si le fichier est inutilisable. */
    fun importSubtitle(videoName: String, uri: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val subtitle = withContext(container.ioDispatcher) { container.subtitleImporter.importPicked(uri) }
            if (subtitle != null) container.playbackPreferences.attachSubtitle(videoName, subtitle)
            onResult(subtitle != null)
        }
    }

    fun attachSubtitle(videoName: String, subtitle: AttachedSubtitle) {
        viewModelScope.launch { container.playbackPreferences.attachSubtitle(videoName, subtitle) }
    }

    fun refreshTmdbMetadata() {
        val group = uiState.value.videoGroup ?: return
        viewModelScope.launch {
            isLoadingTmdbFlow.value = true
            tmdbErrorFlow.value = null
            refreshSuccessFlow.value = false
            val result = container.tmdbRepository.fetchMetadataForVideo(group, forceRefresh = true)
            if (result.isSuccess) {
                cachedMetadataFlow.value = result.getOrNull()
                group.episodes?.let { eps ->
                    val lookupName = if (group.isSeriesGroup && !group.seriesName.isNullOrEmpty()) {
                        group.seriesName
                    } else {
                        group.name
                    }
                    loadEpisodesFromCache(lookupName, eps)
                }
                isLoadingTmdbFlow.value = false
                refreshSuccessFlow.value = true
                kotlinx.coroutines.delay(REFRESH_FEEDBACK_DURATION_MS)
                refreshSuccessFlow.value = false
            } else {
                tmdbErrorFlow.value = result.exceptionOrNull()?.message ?: "Erreur de récupération TMDB"
                isLoadingTmdbFlow.value = false
            }
        }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            container.playlistRepository.createPlaylist(name.trim())
        }
    }

    fun togglePlaylistMembership(playlistId: String) {
        val groupName = uiState.value.videoGroup?.name ?: return
        val playlist = uiState.value.userPlaylists.find { it.id == playlistId } ?: return
        viewModelScope.launch {
            if (playlist.videoNames.contains(groupName)) {
                container.playlistRepository.removeFromPlaylist(playlistId, groupName)
            } else {
                container.playlistRepository.addToPlaylist(playlistId, groupName)
            }
        }
    }

    companion object {
        private const val REFRESH_FEEDBACK_DURATION_MS = 3000L

        fun factory(id: String, container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return DetailsViewModel(id, container) as T
                }
            }
    }
}
