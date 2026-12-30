package com.localstream.app.ui.player

import java.net.URLDecoder
import java.util.Locale
import kotlin.math.roundToInt
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AspectRatioMode(val label: String) {
    FIT("Fit"),
    FILL("Remplir"),
    ZOOM("Zoom"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
}

enum class FeedbackType {
    VOLUME,
    BRIGHTNESS,
    SEEK_FORWARD,
    SEEK_REWIND,
}

data class GestureFeedback(
    val type: FeedbackType,
    val valuePercent: Int = 0,
    val text: String = "",
    val timestamp: Long = System.currentTimeMillis(),
)

data class AudioTrackUiState(
    val id: String,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
)

data class SubtitleTrackUiState(
    val id: String,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    val isExternal: Boolean = false,
    val uriString: String? = null,
)

enum class RippleSide {
    LEFT,
    RIGHT,
}

data class DoubleTapRippleState(
    val side: RippleSide,
    val secondsAccumulated: Int,
    val timestamp: Long = System.currentTimeMillis(),
)

data class PlayerUiState(
    val currentVideo: VideoItem? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isControlsVisible: Boolean = true,
    val isLocked: Boolean = false,
    val volumePercent: Float = 100f,
    val brightnessPercent: Float = -1f,
    val aspectRatioMode: AspectRatioMode = AspectRatioMode.FIT,
    val playbackSpeed: Float = 1.0f,
    val audioTracks: List<AudioTrackUiState> = emptyList(),
    val subtitleTracks: List<SubtitleTrackUiState> = emptyList(),
    val selectedAudioTrackId: String? = null,
    val selectedSubtitleTrackId: String? = null,
    val gestureFeedback: GestureFeedback? = null,
    val nextVideo: VideoItem? = null,
    val isEnded: Boolean = false,
    val isNextVideoPromptDismissed: Boolean = false,
    val isAutoPlayNextEnabled: Boolean = true,
    val playerMode: String = "internal",
    val selectedExternalPlayer: String = "",
    val initialPositionMs: Long = 0L,
    val isBuffering: Boolean = false,
    val errorMessage: String? = null,
    val subtitleOffsetMs: Long = 0L,
    val isAudioBoostEnabled: Boolean = false,
    val audioBoostLevel: Int = 50,
    val isQuickSpeedActive: Boolean = false,
    val sleepTimerRemainingSeconds: Int? = null,
    val availableEpisodes: List<VideoItem> = emptyList(),
    val isEpisodesSheetVisible: Boolean = false,
    val isSleepTimerDialogVisible: Boolean = false,
    val doubleTapRipple: DoubleTapRippleState? = null,
    val showResumeBanner: Boolean = false,
    val resumePositionMs: Long = 0L,
    val isOnlineSubtitlesSheetVisible: Boolean = false,
) {
    /** Proposition de la vidéo suivante, affichée en fin de lecture tant qu'elle n'est pas annulée. */
    val isNextVideoPromptVisible: Boolean
        get() = isEnded && nextVideo != null && !isNextVideoPromptDismissed
}

@Suppress("TooManyFunctions", "LongMethod", "LargeClass")
class PlayerViewModel(
    val videoName: String,
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private data class SavePositionRequest(
        val videoName: String,
        val positionMs: Long,
        val durationMs: Long,
    )

    private val savePositionChannel = Channel<SavePositionRequest>(Channel.CONFLATED)

    private val sleepTimerExpiredChannel = Channel<Unit>(Channel.CONFLATED)

    /** Émis à la fin de la minuterie de veille : l'écran du lecteur doit mettre ExoPlayer en pause. */
    val sleepTimerExpired: Flow<Unit> = sleepTimerExpiredChannel.receiveAsFlow()

    private var hasMarkedWatchedThisSession = false

    private var resumeBannerJob: Job? = null
    private var resumeBannerPlayedMs = 0L

    init {
        viewModelScope.launch {
            // Throttle, pas debounce : pendant une lecture continue la position arrive toutes
            // les 250 ms, un debounce ne se déclencherait donc jamais. Le canal CONFLATED ne
            // garde que la dernière position reçue pendant l'intervalle.
            for (req in savePositionChannel) {
                container.watchStateRepository.savePlaybackState(
                    videoName = req.videoName,
                    positionMs = req.positionMs,
                    durationMs = req.durationMs,
                )
                delay(SAVE_POSITION_INTERVAL_MS)
            }
        }
        viewModelScope.launch {
            container.settingsRepository.observePlayerMode.collect { mode ->
                _uiState.update { it.copy(playerMode = mode) }
            }
        }
        viewModelScope.launch {
            container.settingsRepository.observeExternalPlayer.collect { extPlayer ->
                _uiState.update { it.copy(selectedExternalPlayer = extPlayer) }
            }
        }
        viewModelScope.launch {
            container.settingsRepository.autoPlayNext.collect { enabled ->
                _uiState.update { it.copy(isAutoPlayNextEnabled = enabled) }
            }
        }
        loadVideoDetails()
    }

    private fun loadVideoDetails() {
        viewModelScope.launch {
            var allRaw = container.videoRepository.getRawVideos()
            var allGrouped = container.videoRepository.getGroupedVideos()

            if (allRaw.isEmpty() && allGrouped.isEmpty()) {
                container.videoRepository.scanAndLoad()
                allRaw = container.videoRepository.getRawVideos()
                allGrouped = container.videoRepository.getGroupedVideos()
            }

            val watchedMap = container.watchStateRepository.getWatchedMap()
            val playbackStatesMap = container.watchStateRepository.getPlaybackStatesMap()
            val targetVideo = resolveTargetVideo(
                rawName = videoName,
                allGrouped = allGrouped,
                allRaw = allRaw,
                watchedMap = watchedMap,
                playbackStatesMap = playbackStatesMap,
            )

            val isWatched = watchedMap[targetVideo.name] == true
            val state = playbackStatesMap[targetVideo.name]
            val rawPos = state?.positionMs ?: 0L
            val pct = state?.progressPct ?: 0.0
            val pos = if (isFinished(isWatched, pct, rawPos, targetVideo.duration * 1000L)) 0L else rawPos
            hasMarkedWatchedThisSession = isWatched

            val targetDur = if (targetVideo.duration > 0L) {
                targetVideo.duration * 1000L
            } else if (pct > 0.0 && rawPos > 0L) {
                (rawPos / (pct / 100.0)).toLong()
            } else {
                0L
            }

            _positionMs.value = pos
            val parentGroup = allGrouped.find { group ->
                (targetVideo.seriesName != null && group.name == targetVideo.seriesName) ||
                    group.episodes?.any { it.name == targetVideo.name } == true
            }
            val episodes = parentGroup?.episodes.orEmpty()
            val hasResume = pos > 10_000L
            val subtitles = loadLocalSubtitles(targetVideo)

            _uiState.update {
                it.copy(
                    initialPositionMs = pos,
                    positionMs = pos,
                    durationMs = if (targetDur > 0L) targetDur else it.durationMs,
                    currentVideo = targetVideo,
                    subtitleTracks = subtitles,
                    selectedSubtitleTrackId = subtitles.firstOrNull { sub -> sub.isSelected }?.id,
                    availableEpisodes = episodes,
                    showResumeBanner = hasResume,
                    resumePositionMs = pos,
                )
            }
            restartResumeBannerCountdown()

            resolveNextVideo(targetVideo, allGrouped)
        }
    }

    /**
     * Sous-titres placés à côté de la vidéo. Celui sans indication de langue, ou dans la langue de
     * l'appareil, est activé d'office ; les autres sont seulement proposés dans la liste.
     */
    private suspend fun loadLocalSubtitles(video: VideoItem): List<SubtitleTrackUiState> =
        withContext(container.ioDispatcher) {
            val suffixes = container.videoRepository.findSubtitles(video)
                .associateWith { VideoNameParser.subtitleSuffix(it.name, video.fileName).orEmpty() }
            val deviceLanguage = Locale.getDefault().language
            // Le suffixe le plus court : « fr » plutôt que « fr.forced ».
            val preferred = suffixes.filterValues { it.isEmpty() || it.startsWith(deviceLanguage) }
                .minWithOrNull(compareBy({ it.value.isEmpty() }, { it.value.length }))?.key

            suffixes.mapNotNull { (subtitle, suffix) ->
                container.subtitleImporter.importFile(subtitle.uri, subtitle.name)?.let { uri ->
                    SubtitleTrackUiState(
                        id = "local_${subtitle.name}",
                        label = subtitle.name,
                        language = suffix.substringBefore('.').takeIf { it.length in 2..3 },
                        isSelected = subtitle == preferred,
                        isExternal = true,
                        uriString = uri,
                    )
                }
            }
        }

    private fun resolveTargetVideo(
        rawName: String,
        allGrouped: List<VideoItem>,
        allRaw: List<VideoItem>,
        watchedMap: Map<String, Boolean>,
        playbackStatesMap: Map<String, PlaybackStateEntity>,
    ): VideoItem {
        val decodedName = decodeUri(rawName)
        val rawVideo = allRaw.find { it.name == decodedName || it.name == rawName }
        val foundGroup = allGrouped.find { group ->
            group.name == decodedName || group.name == rawName
        }

        return when {
            foundGroup != null && foundGroup.isSeriesGroup && !foundGroup.episodes.isNullOrEmpty() -> {
                foundGroup.episodes.firstOrNull { ep ->
                    val state = playbackStatesMap[ep.name]
                    (state?.positionMs ?: 0L) > 0L && watchedMap[ep.name] != true
                } ?: foundGroup.episodes.firstOrNull { ep ->
                    watchedMap[ep.name] != true
                } ?: foundGroup.episodes.first()
            }
            rawVideo != null -> rawVideo
            else -> allGrouped.firstNotNullOfOrNull { group ->
                group.episodes?.find { it.name == decodedName || it.name == rawName }
            } ?: createFallbackVideoItem(decodedName)
        }
    }

    /**
     * La suite se limite au groupe de la vidéo (épisodes d'une série, films d'une saga). Hors groupe,
     * rien n'est proposé : le scan brut contient aussi les vidéos personnelles masquées ailleurs.
     */
    private fun resolveNextVideo(video: VideoItem, allGrouped: List<VideoItem>) {
        val parentGroup = allGrouped.find { group ->
            (video.seriesName != null && group.name == video.seriesName) ||
                group.episodes?.any { it.name == video.name } == true
        }
        val episodes = parentGroup?.episodes.orEmpty()
        val currentIndex = episodes.indexOfFirst { it.name == video.name }
        val nextVid = if (currentIndex >= 0) episodes.getOrNull(currentIndex + 1) else null
        _uiState.update { it.copy(nextVideo = nextVid) }
    }

    fun setBuffering(isBuffering: Boolean) {
        _uiState.update { it.copy(isBuffering = isBuffering) }
    }

    fun setErrorMessage(msg: String?) {
        _uiState.update { it.copy(errorMessage = msg) }
    }

    fun retryPlayback() {
        _uiState.update { it.copy(errorMessage = null, isBuffering = true) }
    }

    fun onPlayingStateChanged(isPlaying: Boolean) {
        _uiState.update { it.copy(isPlaying = isPlaying) }
        updateResumeBannerCountdown()
        if (!isPlaying) {
            saveCurrentPosition()
        }
    }

    fun onPositionChanged(positionMs: Long, durationMs: Long) {
        _positionMs.value = positionMs
        if (durationMs > 0L && durationMs != _uiState.value.durationMs) {
            _uiState.update { it.copy(durationMs = durationMs) }
        }
        val video = _uiState.value.currentVideo ?: return

        if (positionMs > 0L) {
            savePositionChannel.trySend(
                SavePositionRequest(
                    videoName = video.name,
                    positionMs = positionMs,
                    durationMs = durationMs,
                )
            )
        }

        val isThresholdReached = durationMs > 0L && positionMs >= (durationMs * WATCHED_THRESHOLD_RATIO)
        if (isThresholdReached && !hasMarkedWatchedThisSession) {
            hasMarkedWatchedThisSession = true
            viewModelScope.launch {
                container.watchStateRepository.setWatched(
                    videoName = video.name,
                    watched = true,
                    mediaStoreId = video.mediaStoreId,
                )
            }
        }
    }

    private fun saveCurrentPosition() {
        val video = _uiState.value.currentVideo ?: return
        val pos = _positionMs.value
        val dur = _uiState.value.durationMs
        if (pos > 0L) {
            viewModelScope.launch {
                container.watchStateRepository.savePlaybackState(
                    videoName = video.name,
                    positionMs = pos,
                    durationMs = dur,
                )
            }
        }
    }

    fun onVideoEnded() {
        _uiState.update { it.copy(isEnded = true, isPlaying = false) }
        val video = _uiState.value.currentVideo ?: return
        if (!hasMarkedWatchedThisSession) {
            hasMarkedWatchedThisSession = true
            viewModelScope.launch {
                container.watchStateRepository.setWatched(
                    videoName = video.name,
                    watched = true,
                    mediaStoreId = video.mediaStoreId,
                )
            }
        }
    }

    /** La lecture repart après la fin (retour en arrière) : la proposition de suite n'a plus lieu d'être. */
    fun onPlaybackLeftEnd() {
        _uiState.update {
            if (it.isEnded) it.copy(isEnded = false, isNextVideoPromptDismissed = false) else it
        }
    }

    fun dismissNextVideoPrompt() {
        _uiState.update { it.copy(isNextVideoPromptDismissed = true) }
    }

    fun toggleControlsVisibility() {
        _uiState.update { if (!it.isLocked) it.copy(isControlsVisible = !it.isControlsVisible) else it }
    }

    fun setControlsVisible(visible: Boolean) {
        _uiState.update { if (!it.isLocked) it.copy(isControlsVisible = visible) else it }
    }

    fun toggleLock() {
        _uiState.update {
            val newLocked = !it.isLocked
            it.copy(isLocked = newLocked, isControlsVisible = !newLocked)
        }
    }

    fun cycleAspectRatio() {
        _uiState.update {
            val next = when (it.aspectRatioMode) {
                AspectRatioMode.FIT -> AspectRatioMode.FILL
                AspectRatioMode.FILL -> AspectRatioMode.ZOOM
                AspectRatioMode.ZOOM -> AspectRatioMode.RATIO_16_9
                AspectRatioMode.RATIO_16_9 -> AspectRatioMode.RATIO_4_3
                AspectRatioMode.RATIO_4_3 -> AspectRatioMode.FIT
            }
            it.copy(aspectRatioMode = next)
        }
    }

    fun cyclePlaybackSpeed() {
        _uiState.update {
            val next = when (it.playbackSpeed) {
                0.5f -> 0.75f
                0.75f -> 1.0f
                1.0f -> 1.25f
                1.25f -> 1.5f
                1.5f -> 2.0f
                else -> 0.5f
            }
            it.copy(playbackSpeed = next)
        }
    }

    fun adjustVolume(deltaPercent: Float) {
        setVolumePercent(_uiState.value.volumePercent + deltaPercent)
    }

    fun setInitialVolumePercent(newVol: Float) {
        setInitialVolumePercentInternal(newVol)
    }

    fun initVolumePercent(newVol: Float) {
        setInitialVolumePercent(newVol)
    }

    private fun setInitialVolumePercentInternal(newVol: Float) {
        _uiState.update { it.copy(volumePercent = newVol.coerceIn(0f, MAX_VOLUME_PERCENT)) }
    }

    fun setVolumePercent(newVol: Float) {
        val coerced = newVol.coerceIn(0f, MAX_VOLUME_PERCENT)
        val coercedInt = coerced.roundToInt()
        _uiState.update {
            it.copy(
                volumePercent = coerced,
                gestureFeedback = GestureFeedback(
                    type = FeedbackType.VOLUME,
                    valuePercent = coercedInt,
                    text = "Volume: $coercedInt%",
                ),
            )
        }
    }

    fun adjustBrightness(deltaPercent: Float) {
        val current = _uiState.value.brightnessPercent
        val baseline = if (current < 0f) 1.0f else current
        setBrightnessPercent(baseline + deltaPercent)
    }

    fun scaleBrightness(factor: Float) {
        val current = _uiState.value.brightnessPercent
        val baseline = if (current < 0f) DEFAULT_BRIGHTNESS else current
        setBrightnessPercent(baseline * factor)
    }

    fun setBrightnessPercent(newBright: Float) {
        val coerced = newBright.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        val pct = (coerced * 100).roundToInt()
        _uiState.update {
            it.copy(
                brightnessPercent = coerced,
                gestureFeedback = GestureFeedback(
                    type = FeedbackType.BRIGHTNESS,
                    valuePercent = pct,
                    text = "Luminosité: $pct%",
                ),
            )
        }
    }

    fun seekBy(deltaMs: Long) {
        val curPos = _positionMs.value
        val dur = _uiState.value.durationMs
        val newPos = (curPos + deltaMs).coerceIn(0L, dur.coerceAtLeast(1L))
        _positionMs.value = newPos
        val type = if (deltaMs >= 0) FeedbackType.SEEK_FORWARD else FeedbackType.SEEK_REWIND
        val seconds = deltaMs / ONE_SECOND_MS
        val text = if (deltaMs >= 0) "+${seconds}s" else "${seconds}s"
        _uiState.update {
            it.copy(
                positionMs = newPos,
                gestureFeedback = GestureFeedback(
                    type = type,
                    text = text,
                ),
            )
        }
    }

    fun clearGestureFeedback() {
        _uiState.update { it.copy(gestureFeedback = null) }
    }

    private fun mergeSubtitleTracks(
        internalSubs: List<SubtitleTrackUiState>,
        externalTracks: List<SubtitleTrackUiState>,
    ): List<SubtitleTrackUiState> {
        val matchedExternalKeys = mutableSetOf<String>()

        val merged = internalSubs.map { sub ->
            val matchingExt = externalTracks.find { ext ->
                ext.id == sub.id ||
                    (ext.label.isNotBlank() && ext.label.equals(sub.label, ignoreCase = true))
            }
            if (matchingExt != null) {
                matchedExternalKeys.add(matchingExt.id)
                matchedExternalKeys.add(matchingExt.label.lowercase())
                sub.copy(
                    label = matchingExt.label,
                    isExternal = true,
                    uriString = matchingExt.uriString,
                )
            } else {
                sub
            }
        }

        val remainingExternals = externalTracks.filter { ext ->
            ext.id !in matchedExternalKeys &&
                ext.label.lowercase() !in matchedExternalKeys &&
                internalSubs.none { sub ->
                    ext.label.isNotBlank() && ext.label.equals(sub.label, ignoreCase = true)
                }
        }

        return merged + remainingExternals
    }

    private fun resolveSelectedSubtitleId(
        currentId: String?,
        externalTracks: List<SubtitleTrackUiState>,
        mergedSubs: List<SubtitleTrackUiState>,
    ): String? = if (currentId == null) {
        mergedSubs.firstOrNull { it.isSelected }?.id
    } else {
        val wasSelectedExt = externalTracks.find { it.id == currentId }
        val unified = if (wasSelectedExt != null) {
            mergedSubs.find {
                it.id == currentId ||
                    (it.label.isNotBlank() && it.label.equals(wasSelectedExt.label, ignoreCase = true))
            }
        } else {
            null
        }
        unified?.id ?: currentId
    }

    fun updateTracks(
        audio: List<AudioTrackUiState>,
        subtitles: List<SubtitleTrackUiState>,
    ) {
        _uiState.update { state ->
            val externalTracks = state.subtitleTracks.filter { it.isExternal }
            val mergedSubtitles = mergeSubtitleTracks(subtitles, externalTracks)
            val resolvedSelectedSub = resolveSelectedSubtitleId(
                state.selectedSubtitleTrackId,
                externalTracks,
                mergedSubtitles,
            )
            val selectedAudio = state.selectedAudioTrackId ?: audio.firstOrNull { it.isSelected }?.id

            val finalSubtitles = if (resolvedSelectedSub != null) {
                mergedSubtitles.map { it.copy(isSelected = it.id == resolvedSelectedSub) }
            } else {
                mergedSubtitles
            }
            val finalAudio = if (selectedAudio != null) {
                audio.map { it.copy(isSelected = it.id == selectedAudio) }
            } else {
                audio
            }

            val isAudioUnchanged = state.audioTracks == finalAudio && state.selectedAudioTrackId == selectedAudio
            val isSubUnchanged = state.subtitleTracks == finalSubtitles && state.selectedSubtitleTrackId == resolvedSelectedSub

            if (isAudioUnchanged && isSubUnchanged) {
                state
            } else {
                state.copy(
                    audioTracks = finalAudio,
                    subtitleTracks = finalSubtitles,
                    selectedAudioTrackId = selectedAudio,
                    selectedSubtitleTrackId = resolvedSelectedSub,
                )
            }
        }
    }

    fun selectAudioTrack(id: String) {
        _uiState.update { state ->
            state.copy(
                selectedAudioTrackId = id,
                audioTracks = state.audioTracks.map { it.copy(isSelected = it.id == id) },
            )
        }
    }

    fun selectSubtitleTrack(id: String?) {
        _uiState.update { state ->
            state.copy(
                selectedSubtitleTrackId = id,
                subtitleTracks = state.subtitleTracks.map { it.copy(isSelected = it.id == id) },
            )
        }
    }

    fun addExternalSubtitle(label: String, uriString: String) {
        val id = "ext_${System.currentTimeMillis()}"
        val newTrack = SubtitleTrackUiState(
            id = id,
            label = label,
            isSelected = true,
            isExternal = true,
            uriString = uriString,
        )
        _uiState.update { state ->
            val updated = state.subtitleTracks.map { it.copy(isSelected = false) } + newTrack
            state.copy(
                subtitleTracks = updated,
                selectedSubtitleTrackId = id,
            )
        }
    }

    fun playNextVideo() {
        val next = _uiState.value.nextVideo ?: return
        videoNameFlowOrLoad(next.name)
    }

    @Suppress("CyclomaticComplexMethod")
    private fun videoNameFlowOrLoad(newName: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isEnded = false, isNextVideoPromptDismissed = false) }
            var allRaw = container.videoRepository.getRawVideos()
            var allGrouped = container.videoRepository.getGroupedVideos()

            if (allRaw.isEmpty() && allGrouped.isEmpty()) {
                container.videoRepository.scanAndLoad()
                allRaw = container.videoRepository.getRawVideos()
                allGrouped = container.videoRepository.getGroupedVideos()
            }

            val watchedMap = container.watchStateRepository.getWatchedMap()
            val playbackStatesMap = container.watchStateRepository.getPlaybackStatesMap()
            val video = resolveTargetVideo(
                rawName = newName,
                allGrouped = allGrouped,
                allRaw = allRaw,
                watchedMap = watchedMap,
                playbackStatesMap = playbackStatesMap,
            )

            val isWatched = watchedMap[video.name] == true
            val state = playbackStatesMap[video.name]
            val rawPos = state?.positionMs ?: 0L
            val pct = state?.progressPct ?: 0.0
            val pos = if (isFinished(isWatched, pct, rawPos, video.duration * 1000L)) 0L else rawPos
            hasMarkedWatchedThisSession = isWatched

            val targetDur = if (video.duration > 0L) {
                video.duration * 1000L
            } else if (pct > 0.0 && rawPos > 0L) {
                (rawPos / (pct / 100.0)).toLong()
            } else {
                0L
            }

            _positionMs.value = pos
            val parentGroup = allGrouped.find { group ->
                (video.seriesName != null && group.name == video.seriesName) ||
                    group.episodes?.any { it.name == video.name } == true
            }
            val episodes = parentGroup?.episodes.orEmpty()
            val hasResume = pos > 10_000L
            val subtitles = loadLocalSubtitles(video)

            _uiState.update {
                it.copy(
                    initialPositionMs = pos,
                    positionMs = pos,
                    durationMs = if (targetDur > 0L) targetDur else it.durationMs,
                    currentVideo = video,
                    availableEpisodes = episodes,
                    showResumeBanner = hasResume,
                    resumePositionMs = pos,
                    subtitleTracks = subtitles,
                    selectedSubtitleTrackId = subtitles.firstOrNull { sub -> sub.isSelected }?.id,
                    subtitleOffsetMs = 0L,
                )
            }
            restartResumeBannerCountdown()

            resolveNextVideo(video, allGrouped)
        }
    }

    fun adjustSubtitleOffset(deltaMs: Long) {
        _uiState.update {
            val newOffset = (it.subtitleOffsetMs + deltaMs).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
            it.copy(
                subtitleOffsetMs = newOffset,
                gestureFeedback = GestureFeedback(
                    type = FeedbackType.SEEK_FORWARD,
                    text = "Sous-titres : ${if (newOffset >= 0) "+$newOffset" else "$newOffset"}ms",
                ),
            )
        }
    }

    fun resetSubtitleOffset() {
        _uiState.update { it.copy(subtitleOffsetMs = 0L) }
    }

    fun setAudioBoost(enabled: Boolean, level: Int = 50) {
        _uiState.update { it.copy(isAudioBoostEnabled = enabled, audioBoostLevel = level) }
    }

    fun setQuickSpeedActive(active: Boolean) {
        _uiState.update { it.copy(isQuickSpeedActive = active) }
    }

    private var sleepTimerJob: Job? = null

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _uiState.update { it.copy(sleepTimerRemainingSeconds = null, isSleepTimerDialogVisible = false) }
            return
        }
        val totalSeconds = minutes * SECONDS_PER_MINUTE
        _uiState.update {
            it.copy(
                sleepTimerRemainingSeconds = totalSeconds,
                isSleepTimerDialogVisible = false,
                gestureFeedback = GestureFeedback(
                    type = FeedbackType.VOLUME,
                    text = "Mise en veille dans $minutes min",
                ),
            )
        }
        sleepTimerJob = viewModelScope.launch {
            var remaining = totalSeconds
            while (remaining > 0) {
                delay(ONE_SECOND_MS)
                remaining--
                _uiState.update { it.copy(sleepTimerRemainingSeconds = remaining) }
            }
            // isPlaying n'est pas modifié ici : il suit l'état réel d'ExoPlayer (onIsPlayingChanged).
            // Si la vidéo est déjà finie, la suite ne doit pas démarrer après la mise en veille.
            _uiState.update {
                it.copy(sleepTimerRemainingSeconds = null, isNextVideoPromptDismissed = it.isEnded)
            }
            sleepTimerExpiredChannel.trySend(Unit)
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _uiState.update { it.copy(sleepTimerRemainingSeconds = null, isSleepTimerDialogVisible = false) }
    }

    fun setEpisodesSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isEpisodesSheetVisible = visible) }
    }

    fun setSleepTimerDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(isSleepTimerDialogVisible = visible) }
    }

    fun setOnlineSubtitlesSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isOnlineSubtitlesSheetVisible = visible) }
    }

    fun selectEpisode(episode: VideoItem) {
        setEpisodesSheetVisible(false)
        videoNameFlowOrLoad(episode.name)
    }

    fun dismissResumeBanner() {
        _uiState.update { it.copy(showResumeBanner = false) }
        updateResumeBannerCountdown()
    }

    private fun restartResumeBannerCountdown() {
        resumeBannerPlayedMs = 0L
        updateResumeBannerCountdown()
    }

    /**
     * Sans « Recommencer », la bannière de reprise s'efface après [RESUME_BANNER_TIMEOUT_MS] de
     * lecture effective : la pause (et le chargement) suspendent le compte sans le remettre à zéro.
     */
    private fun updateResumeBannerCountdown() {
        resumeBannerJob?.cancel()
        val state = _uiState.value
        if (!state.showResumeBanner || !state.isPlaying) return
        resumeBannerJob = viewModelScope.launch {
            while (resumeBannerPlayedMs < RESUME_BANNER_TIMEOUT_MS) {
                delay(RESUME_BANNER_TICK_MS)
                resumeBannerPlayedMs += RESUME_BANNER_TICK_MS
            }
            _uiState.update { it.copy(showResumeBanner = false) }
        }
    }

    fun restartFromBeginning() {
        _positionMs.value = 0L
        _uiState.update {
            it.copy(
                positionMs = 0L,
                showResumeBanner = false,
                initialPositionMs = 0L,
            )
        }
        updateResumeBannerCountdown()
        val video = _uiState.value.currentVideo ?: return
        viewModelScope.launch {
            container.watchStateRepository.savePlaybackState(
                videoName = video.name,
                positionMs = 0L,
                durationMs = _uiState.value.durationMs,
            )
        }
    }

    fun triggerDoubleTapSeek(side: RippleSide, deltaSeconds: Int = 10) {
        val currentRipple = _uiState.value.doubleTapRipple
        val now = System.currentTimeMillis()
        val isConsecutive = currentRipple != null &&
            currentRipple.side == side &&
            now - currentRipple.timestamp < 1000L

        val accumulated = if (isConsecutive) {
            currentRipple!!.secondsAccumulated + deltaSeconds
        } else {
            deltaSeconds
        }

        _uiState.update {
            it.copy(
                doubleTapRipple = DoubleTapRippleState(
                    side = side,
                    secondsAccumulated = accumulated,
                    timestamp = now,
                ),
            )
        }

        val deltaMs = if (side == RippleSide.RIGHT) deltaSeconds * 1000L else -deltaSeconds * 1000L
        seekBy(deltaMs)
    }

    fun clearDoubleTapRipple() {
        _uiState.update { it.copy(doubleTapRipple = null) }
    }

    fun skipIntro() {
        seekBy(INTRO_SKIP_MS)
    }

    override fun onCleared() {
        super.onCleared()
        // viewModelScope est déjà annulé ici : la dernière écriture passe par la portée applicative.
        val video = _uiState.value.currentVideo ?: return
        val pos = _positionMs.value
        if (pos <= 0L) return
        val dur = _uiState.value.durationMs
        container.applicationScope.launch {
            container.watchStateRepository.savePlaybackState(
                videoName = video.name,
                positionMs = pos,
                durationMs = dur,
            )
        }
    }

    companion object {
        /** Intervalle max entre deux sauvegardes de position pendant la lecture. */
        const val SAVE_POSITION_INTERVAL_MS = 10_000L
        private const val WATCHED_THRESHOLD_RATIO = 0.90
        const val MAX_VOLUME_PERCENT: Float = 100f
        const val MIN_BRIGHTNESS: Float = 0.05f
        const val MAX_BRIGHTNESS: Float = 1.0f
        private const val DEFAULT_BRIGHTNESS: Float = 1.0f
        private const val MAX_OFFSET_MS: Long = 10000L
        private const val SECONDS_PER_MINUTE: Int = 60
        private const val ONE_SECOND_MS: Long = 1000L
        /** Saut du bouton « +85s Intro » : partagé avec le seek du lecteur dans PlayerScreen. */
        const val INTRO_SKIP_MS: Long = 85000L

        /** Durée de lecture après laquelle la bannière « Reprise à … » s'efface d'elle-même. */
        const val RESUME_BANNER_TIMEOUT_MS: Long = 10_000L
        private const val RESUME_BANNER_TICK_MS: Long = 100L

        fun factory(videoName: String, container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PlayerViewModel(videoName, container) as T
                }
            }
    }
}

private fun isFinished(isWatched: Boolean, pct: Double, pos: Long, durMs: Long): Boolean {
    if (isWatched || pct >= 90.0) {
        return true
    }
    return durMs > 0L && pos >= durMs - 5000L
}

private fun decodeUri(value: String): String =
    runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

private fun createFallbackVideoItem(name: String): VideoItem {
    val isUrl = name.startsWith("http://") || name.startsWith("https://") ||
            name.startsWith("content://") || name.startsWith("file://")
    return VideoItem(
        name = name,
        url = if (isUrl) name else "",
        nativeUri = if (name.startsWith("content://") || name.startsWith("file://")) name else null,
    )
}
