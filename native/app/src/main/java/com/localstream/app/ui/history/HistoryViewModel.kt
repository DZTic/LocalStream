package com.localstream.app.ui.history

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.localstream.app.R
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.PlaybackResolver
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.VideoGrouper
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.VideoUiSelectors
import com.localstream.app.domain.model.EpisodeLabel
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.components.UndoableAction
import com.localstream.app.ui.uiText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class HistoryItemUiState(
    val videoName: String,
    val cleanTitle: String,
    val isAvailableOnDisk: Boolean,
    val isForceAvailable: Boolean,
    val watchedAt: Long,
    val progressPercent: Float,
    val positionMs: Long,
    val isWatched: Boolean,
    val metadata: TmdbMetadata? = null,
    val isSeriesGroup: Boolean = false,
    val isTvSeries: Boolean = false,
    val episodeLabel: EpisodeLabel? = null,
)

@Immutable
data class HistoryUiState(
    val items: List<HistoryItemUiState> = emptyList(),
    val isLoading: Boolean = false,
)

private data class HistoryContext(
    val watchedMap: Map<String, WatchedItemEntity>,
    val playbackMap: Map<String, PlaybackStateEntity>,
    val metadataMap: Map<String, TmdbMetadata>,
    val forceSet: Set<String>,
    val rawVideos: List<VideoItem> = emptyList(),
) {
    // Préparés une seule fois pour toutes les cartes.
    val progress: Map<String, Double> = playbackMap.mapValues { it.value.progressPct }
    val watched: Map<String, Boolean> = watchedMap.mapValues { it.value.watched }
    private val rawByPath: Map<String, VideoItem> = rawVideos.filter { it.path.isNotEmpty() }.associateBy { it.path }
    private val rawByName: Map<String, VideoItem> = rawVideos.associateBy { it.name }

    fun rawVideo(name: String): VideoItem? = rawByName[name] ?: rawByPath[name]
}

@Suppress("LongMethod", "CyclomaticComplexMethod")
class HistoryViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val undoChannel = Channel<UndoableAction>(Channel.CONFLATED)

    /** Retraits que l'utilisateur peut encore annuler. */
    val undoableActions: Flow<UndoableAction> = undoChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            container.tmdbRepository.prewarmCache()
        }
    }

    val uiState: StateFlow<HistoryUiState> = combine(
        container.watchStateRepository.observeWatchedEntities,
        container.watchStateRepository.observePlaybackStates,
        container.videoRepository.observeVideos,
        container.tmdbRepository.observeAllMetadata,
        container.settingsRepository.observeForceAvailable,
    ) { watchedMap: Map<String, WatchedItemEntity>,
        playbackMap: Map<String, PlaybackStateEntity>,
        diskVideos: List<VideoItem>,
        metadataMap: Map<String, TmdbMetadata>,
        forceSet: Set<String> ->

        val context = HistoryContext(
            watchedMap = watchedMap,
            playbackMap = playbackMap,
            metadataMap = metadataMap,
            forceSet = forceSet,
            rawVideos = container.videoRepository.getRawVideos(),
        )

        val historyItems = buildHistoryItems(diskVideos, context)
        HistoryUiState(items = historyItems)
    }.flowOn(container.computationDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HistoryUiState(),
    )

    private fun buildHistoryItems(
        diskVideos: List<VideoItem>,
        context: HistoryContext,
    ): List<HistoryItemUiState> {
        val handledNames = mutableSetOf<String>()
        val result = mutableListOf<HistoryItemUiState>()

        diskVideos.forEach { video ->
            if (video.isSeriesGroup) {
                val groupItem = processDiskGroup(video, context, handledNames)
                if (groupItem != null) {
                    result.add(groupItem)
                }
            } else {
                val standaloneItem = processDiskStandalone(video, context, handledNames)
                if (standaloneItem != null) {
                    result.add(standaloneItem)
                }
            }
        }

        val remainingNames = (context.watchedMap.keys + context.playbackMap.keys)
            .filter { it !in handledNames }
            .distinct()

        if (remainingNames.isNotEmpty()) {
            val orphanItems = processOrphanItems(remainingNames, context)
            result.addAll(orphanItems)
        }

        return mergeDuplicateNames(result).sortedByDescending { it.watchedAt }
    }

    /**
     * Un orphelin peut être regroupé sous le même nom qu'une série présente sur le disque
     * (ex. `Foo S01 E01.mp4` supprimé, `Foo - S01 E01.mp4` présent) : deux cartes « Foo »
     * feraient planter la grille (clé dupliquée). On garde la première (disque en tête)
     * avec la date de visionnage la plus récente.
     */
    private fun mergeDuplicateNames(items: List<HistoryItemUiState>): List<HistoryItemUiState> {
        val merged = LinkedHashMap<String, HistoryItemUiState>(items.size)
        for (item in items) {
            val existing = merged[item.videoName]
            merged[item.videoName] = if (existing == null) {
                item
            } else {
                existing.copy(watchedAt = maxOf(existing.watchedAt, item.watchedAt))
            }
        }
        return merged.values.toList()
    }

    private fun processDiskGroup(
        video: VideoItem,
        context: HistoryContext,
        handledNames: MutableSet<String>,
    ): HistoryItemUiState? {
        val episodes = video.episodes.orEmpty()
        val allGroupKeys = (listOfNotNull(video.name, video.seriesName) +
            episodes.map { it.name } +
            episodes.mapNotNull { it.cleanTitle }).distinct()
        handledNames.addAll(allGroupKeys)

        val groupWatchedEntities = allGroupKeys.mapNotNull { context.watchedMap[it] }
        val groupPlaybackStates = allGroupKeys.mapNotNull { context.playbackMap[it] }

        val hasWatched = groupWatchedEntities.any { it.watched }
        val hasPlayback = groupPlaybackStates.isNotEmpty()
        if (!hasWatched && !hasPlayback) return null

        val maxWatchedAt = maxOf(
            groupWatchedEntities.maxOfOrNull { it.watchedAt } ?: 0L,
            groupPlaybackStates.maxOfOrNull { it.lastPlayedAt } ?: 0L,
        )

        val isGroupWatched = context.watchedMap[video.name]?.watched == true ||
            (episodes.isNotEmpty() && episodes.all { ep -> context.watchedMap[ep.name]?.watched == true })

        val isForceAvailable = context.forceSet.contains(video.name) ||
            episodes.any { ep -> context.forceSet.contains(ep.name) }

        val latestPbEntry = allGroupKeys.mapNotNull { key ->
            context.playbackMap[key]?.let { key to it }
        }.maxByOrNull { it.second.lastPlayedAt }

        val (progressPct, posMs) = if (latestPbEntry != null) {
            val (key, pb) = latestPbEntry
            val ep = episodes.find { it.name == key || it.cleanTitle == key }
            val durMs = (ep?.duration ?: 0L) * 1000L
            val p = if (durMs > 0L) {
                (pb.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
            } else {
                ((pb.progressPct) / 100.0).toFloat().coerceIn(0f, 1f)
            }
            p to pb.positionMs
        } else {
            0f to 0L
        }

        val episodeLabel = if (video.isTvSeries) {
            VideoUiSelectors.activeEpisodeLabel(
                video = video,
                progress = context.progress,
                watched = context.watched,
            )
        } else {
            val watchedCount = episodes.count { context.watchedMap[it.name]?.watched == true }
            watchedCountLabel(watchedCount, episodes.size)
        }

        val cleanTitle = video.cleanTitle ?: video.seriesName ?: TitleCleaner.getCleanTitle(video.name)

        val metadata = context.metadataMap[video.name]
            ?: context.metadataMap[cleanTitle]
            ?: video.seriesName?.let { context.metadataMap[it] ?: context.metadataMap[TitleCleaner.getCleanTitle(it)] }
            ?: context.metadataMap[TitleCleaner.getCleanTitle(video.name)]
            ?: episodes.firstNotNullOfOrNull { ep -> context.metadataMap[ep.name] ?: context.metadataMap[ep.cleanTitle] }

        return HistoryItemUiState(
            videoName = video.name,
            cleanTitle = cleanTitle,
            isAvailableOnDisk = true,
            isForceAvailable = isForceAvailable,
            watchedAt = maxWatchedAt,
            progressPercent = progressPct,
            positionMs = posMs,
            isWatched = isGroupWatched,
            metadata = metadata,
            isSeriesGroup = true,
            isTvSeries = video.isTvSeries,
            episodeLabel = episodeLabel,
        )
    }

    private fun processDiskStandalone(
        video: VideoItem,
        context: HistoryContext,
        handledNames: MutableSet<String>,
    ): HistoryItemUiState? {
        val name = video.name
        val clean = video.cleanTitle ?: TitleCleaner.getCleanTitle(name)
        handledNames.add(name)
        handledNames.add(clean)

        val pb = context.playbackMap[name] ?: context.playbackMap[clean]
        val we = context.watchedMap[name] ?: context.watchedMap[clean]
        val isWatched = we?.watched ?: false
        if (!isWatched && pb == null) return null

        val isForceAvailable = context.forceSet.contains(name) || context.forceSet.contains(clean)
        val durMs = video.duration * 1000L
        val posMs = pb?.positionMs ?: 0L
        val progressPercent = if (durMs > 0L) {
            (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
        } else {
            ((pb?.progressPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        }
        val watchedAt = maxOf(pb?.lastPlayedAt ?: 0L, we?.watchedAt ?: 0L)
        val metadata = context.metadataMap[name] ?: context.metadataMap[clean] ?: context.metadataMap[TitleCleaner.getCleanTitle(name)]

        return HistoryItemUiState(
            videoName = name,
            cleanTitle = clean,
            isAvailableOnDisk = true,
            isForceAvailable = isForceAvailable,
            watchedAt = watchedAt,
            progressPercent = progressPercent,
            positionMs = posMs,
            isWatched = isWatched,
            metadata = metadata,
            isSeriesGroup = false,
            isTvSeries = false,
            episodeLabel = null,
        )
    }

    private fun processOrphanItems(
        remainingNames: List<String>,
        context: HistoryContext,
    ): List<HistoryItemUiState> {
        val shownNames = remainingNames.filterNot(container.videoRepository::isHiddenByUser)
        val orphanDummyVideos = shownNames.map { name ->
            val raw = context.rawVideo(name)
            raw ?: VideoNameParser.parseSeriesInfo(VideoNameParser.fileName(name), name).let { info ->
                VideoItem(name = name, seriesName = info.seriesName, season = info.season, episode = info.episode)
            }
        }
        val groupedOrphans = VideoGrouper.groupVideos(
            videos = orphanDummyVideos,
            movieCollections = emptyMap(),
            releaseDates = emptyMap(),
            whitelistedVideos = emptySet(),
        )

        return groupedOrphans.mapNotNull { item ->
            if (item.isSeriesGroup) {
                processOrphanGroup(item, context)
            } else {
                processOrphanStandalone(item, context)
            }
        }
    }

    private fun processOrphanGroup(
        item: VideoItem,
        context: HistoryContext,
    ): HistoryItemUiState? {
        val eps = item.episodes.orEmpty()
        val keys = (listOfNotNull(item.name, item.seriesName) + eps.map { it.name }).distinct()
        val wEntities = keys.mapNotNull { context.watchedMap[it] }
        val pbStates = keys.mapNotNull { context.playbackMap[it] }
        val isWatched = wEntities.any { it.watched }
        val hasPb = pbStates.isNotEmpty()
        if (!isWatched && !hasPb) return null

        val watchedAt = maxOf(
            wEntities.maxOfOrNull { it.watchedAt } ?: 0L,
            pbStates.maxOfOrNull { it.lastPlayedAt } ?: 0L,
        )
        val isGroupWatched = context.watchedMap[item.name]?.watched == true ||
            (eps.isNotEmpty() && eps.all { ep -> context.watchedMap[ep.name]?.watched == true })

        val isDiskAvail = eps.any { ep -> context.rawVideo(ep.name) != null }
        val isForceAvail = keys.any { context.forceSet.contains(it) }
        val cleanTitle = item.cleanTitle ?: item.seriesName ?: TitleCleaner.getCleanTitle(item.name)

        val latestPbEntry = keys.mapNotNull { key -> context.playbackMap[key]?.let { key to it } }
            .maxByOrNull { it.second.lastPlayedAt }

        val (progressPct, posMs) = if (latestPbEntry != null) {
            val (key, pb) = latestPbEntry
            val ep = eps.find { it.name == key }
            val durMs = (ep?.duration ?: 0L) * 1000L
            val p = if (durMs > 0L) {
                (pb.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
            } else {
                ((pb.progressPct) / 100.0).toFloat().coerceIn(0f, 1f)
            }
            p to pb.positionMs
        } else {
            0f to 0L
        }

        val metadata = context.metadataMap[item.name]
            ?: context.metadataMap[cleanTitle]
            ?: item.seriesName?.let { context.metadataMap[it] ?: context.metadataMap[TitleCleaner.getCleanTitle(it)] }
            ?: context.metadataMap[TitleCleaner.getCleanTitle(item.name)]

        val episodeLabel = if (item.isTvSeries) {
            VideoUiSelectors.activeEpisodeLabel(
                video = item,
                progress = context.progress,
                watched = context.watched,
            )
        } else {
            val watchedCount = eps.count { context.watchedMap[it.name]?.watched == true }
            watchedCountLabel(watchedCount, eps.size)
        }

        return HistoryItemUiState(
            videoName = item.name,
            cleanTitle = cleanTitle,
            isAvailableOnDisk = isDiskAvail || isForceAvail,
            isForceAvailable = isForceAvail,
            watchedAt = watchedAt,
            progressPercent = progressPct,
            positionMs = posMs,
            isWatched = isGroupWatched,
            metadata = metadata,
            isSeriesGroup = true,
            isTvSeries = item.isTvSeries,
            episodeLabel = episodeLabel,
        )
    }

    private fun processOrphanStandalone(
        item: VideoItem,
        context: HistoryContext,
    ): HistoryItemUiState? {
        val name = item.name
        val pb = context.playbackMap[name]
        val we = context.watchedMap[name]
        val isWatched = we?.watched ?: false
        if (!isWatched && pb == null) return null

        val isDiskAvail = context.rawVideo(name) != null
        val isForceAvail = context.forceSet.contains(name)
        val cleanTitle = item.cleanTitle ?: TitleCleaner.getCleanTitle(name)
        val watchedAt = maxOf(pb?.lastPlayedAt ?: 0L, we?.watchedAt ?: 0L)
        val posMs = pb?.positionMs ?: 0L
        val durMs = item.duration * 1000L
        val progressPercent = if (durMs > 0L) {
            (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
        } else {
            ((pb?.progressPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        }
        val metadata = context.metadataMap[name] ?: context.metadataMap[cleanTitle] ?: context.metadataMap[TitleCleaner.getCleanTitle(name)]

        return HistoryItemUiState(
            videoName = name,
            cleanTitle = cleanTitle,
            isAvailableOnDisk = isDiskAvail || isForceAvail,
            isForceAvailable = isForceAvail,
            watchedAt = watchedAt,
            progressPercent = progressPercent,
            positionMs = posMs,
            isWatched = isWatched,
            metadata = metadata,
            isSeriesGroup = false,
            isTvSeries = false,
            episodeLabel = null,
        )
    }

    fun removeFromHistory(videoName: String) {
        viewModelScope.launch {
            val clean = TitleCleaner.getCleanTitle(videoName)
            val group = container.videoRepository.getGroupedVideos().find {
                it.name == videoName || it.seriesName == videoName ||
                    it.name.equals(videoName, ignoreCase = true) ||
                    it.seriesName?.equals(videoName, ignoreCase = true) == true ||
                    it.cleanTitle?.equals(clean, ignoreCase = true) == true
            }
            val names = setOf(videoName, clean) +
                group?.episodes.orEmpty().flatMap { listOfNotNull(it.name, it.cleanTitle) }

            val snapshot = container.watchStateRepository.forget(names)
            undoChannel.send(
                UndoableAction(uiText(R.string.history_removed, clean)) {
                    viewModelScope.launch { container.watchStateRepository.restore(snapshot) }
                },
            )
        }
    }

    private fun watchedCountLabel(watchedCount: Int, total: Int): EpisodeLabel? =
        if (watchedCount > 0) EpisodeLabel(EpisodeLabel.State.WATCHED_COUNT, "$watchedCount/$total") else null

    fun clearHistory() {
        viewModelScope.launch {
            container.watchStateRepository.clearHistory()
        }
    }

    fun toggleForceAvailable(videoName: String) {
        viewModelScope.launch {
            val group = container.videoRepository.getGroupedVideos()
                .find { it.name == videoName || it.seriesName == videoName }
            val isAvailable = uiState.value.items.find { it.videoName == videoName }?.isForceAvailable == true
            container.settingsRepository.setForceAvailable(
                names = group?.episodes.orEmpty().mapTo(hashSetOf(videoName)) { it.name },
                isAvailable = !isAvailable,
            )
        }
    }

    fun addManualTitle(title: String) {
        if (title.isBlank()) return
        val trimmed = title.trim()
        // Une adresse est gardée telle quelle : nettoyée, elle partirait vers TMDB sans être reconnue.
        val name = if (PlaybackResolver.isStreamUrl(trimmed)) trimmed else TitleCleaner.getCleanTitle(trimmed)
        viewModelScope.launch {
            container.watchStateRepository.setWatched(name, true)
            container.tmdbRepository.fetchMetadataForVideo(VideoItem(name = name))
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return HistoryViewModel(container) as T
                }
            }
    }
}
