package com.localstream.app.ui.player

import java.io.File
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.localstream.app.R
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.PlaybackResolver
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.VideoUiSelectors
import com.localstream.app.domain.model.AttachedSubtitle
import com.localstream.app.domain.model.PlaybackPreferences
import com.localstream.app.domain.model.TrackChoice
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.UiText
import com.localstream.app.ui.uiText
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

/** [ratio] : proportions imposées à l'image, ou null pour garder celles de la vidéo. */
enum class AspectRatioMode(val label: UiText, val ratio: Float? = null) {
    FIT(uiText(R.string.ratio_fit)),
    FILL(uiText(R.string.ratio_fill)),
    ZOOM(uiText(R.string.ratio_zoom)),
    RATIO_16_9(UiText.Raw("16:9"), 16f / 9f),
    RATIO_4_3(UiText.Raw("4:3"), 4f / 3f),
}

enum class FeedbackType {
    VOLUME,
    BRIGHTNESS,
    SEEK_FORWARD,
    SEEK_REWIND,
    ASPECT_RATIO,
}

data class GestureFeedback(
    val type: FeedbackType,
    val valuePercent: Int = 0,
    val text: UiText = UiText.Raw(""),
    val timestamp: Long = System.currentTimeMillis(),
)

data class AudioTrackUiState(
    val id: String,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    /** False si l'appareil n'a pas de décodeur pour cette piste. */
    val isSupported: Boolean = true,
)

data class SubtitleTrackUiState(
    val id: String,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    val isExternal: Boolean = false,
    val uriString: String? = null,
    /** Traduit seulement les passages en langue étrangère : affiché même sans sous-titres. */
    val isForced: Boolean = false,
)

/** Information affichée sur la vidéo sans l'interrompre. */
data class PlayerNotice(val text: UiText, val offersExternalPlayer: Boolean = false)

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
    val initialPositionMs: Long = 0L,
    val isBuffering: Boolean = false,
    val errorMessage: UiText? = null,
    /** Détail technique de l'erreur, affiché en second plan. */
    val errorDetail: String? = null,
    val notice: PlayerNotice? = null,
    val isImportingSubtitle: Boolean = false,
    val subtitleScale: Float = 1f,
    /** Titre et affiche transmis au système (casque, montre, écran de verrouillage). */
    val mediaTitle: String? = null,
    val artworkUrl: String? = null,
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
    /** Vidéos à enchaîner (« Tout lire » d'une liste). Vide : la suite est celle de la série ou de la saga. */
    private val queue: List<String> = emptyList(),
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

    /** Durée réellement lue au-delà de 90 %, sans interruption. */
    private var playedNearEndMs = 0L

    private var trackChoice = TrackChoice()
    private var isSubtitleChoicePending = false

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
            container.settingsRepository.autoPlayNext.collect { enabled ->
                _uiState.update { it.copy(isAutoPlayNextEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            container.playbackPreferences.preferences.collect { preferences ->
                _uiState.update { it.copy(subtitleScale = preferences.subtitleScale) }
            }
        }
        loadVideo(videoName)
    }

    private fun loadVideo(name: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isEnded = false, isNextVideoPromptDismissed = false) }
            val repository = container.videoRepository
            if (repository.getRawVideos().isEmpty() && repository.getGroupedVideos().isEmpty()) {
                // Lecteur restauré seul par Android : le catalogue n'est pas encore chargé.
                withContext(container.ioDispatcher) { repository.scanAndLoad() }
            }
            val allGrouped = repository.getGroupedVideos()
            val watchedDates = container.watchStateRepository.getWatchedDates()
            val playbackStates = container.watchStateRepository.getPlaybackStatesMap()
            val video = PlaybackResolver.resolveVideo(
                name = name,
                grouped = allGrouped,
                raw = repository.getRawVideos(),
                watched = watchedDates.keys,
                playbackStates = playbackStates,
            )

            val state = playbackStates[video.name]
            val knownDurationMs = if (video.duration > 0L) video.duration * 1000L else estimateDurationMs(state)
            val position = PlaybackResolver.resumePositionMs(state, watchedDates[video.name], video.duration * 1000L)
            hasMarkedWatchedThisSession = video.name in watchedDates
            playedNearEndMs = 0L
            _positionMs.value = position

            val group = allGrouped.find { group ->
                (video.seriesName != null && group.name == video.seriesName) ||
                    group.episodes?.any { it.name == video.name } == true
            }
            val preferences = container.playbackPreferences.current()
            trackChoice = preferences.choiceFor(video)
            val subtitles = loadSubtitles(video, preferences)
            isSubtitleChoicePending = subtitles.none { it.isSelected }
            val artwork = container.tmdbRepository.getCachedMetadata(group?.name ?: video.name)?.posterUrl()

            _uiState.update {
                it.copy(
                    initialPositionMs = position,
                    positionMs = position,
                    durationMs = if (knownDurationMs > 0L) knownDurationMs else it.durationMs,
                    currentVideo = video,
                    mediaTitle = mediaTitle(video, group),
                    artworkUrl = artwork,
                    availableEpisodes = group?.episodes.orEmpty(),
                    nextVideo = findNextVideo(video, group),
                    showResumeBanner = position > RESUME_BANNER_MIN_MS,
                    resumePositionMs = position,
                    audioTracks = emptyList(),
                    selectedAudioTrackId = null,
                    subtitleTracks = subtitles,
                    selectedSubtitleTrackId = subtitles.firstOrNull { sub -> sub.isSelected }?.id,
                    subtitleOffsetMs = 0L,
                    notice = null,
                    errorDetail = null,
                    errorMessage = if (PlaybackResolver.sourceOf(video) == null) MISSING_FILE_MESSAGE else null,
                )
            }
            restartResumeBannerCountdown()
        }
    }

    private fun estimateDurationMs(state: PlaybackStateEntity?): Long =
        if (state != null && state.progressPct > 0.0) (state.positionMs / (state.progressPct / 100.0)).toLong() else 0L

    private fun mediaTitle(video: VideoItem, group: VideoItem?): String =
        if (group?.isTvSeries == true) {
            "${group.name} • ${VideoUiSelectors.formatEpisodeLabel(group, video)}"
        } else {
            video.cleanTitle?.takeIf { it.isNotBlank() } ?: video.fileName
        }

    /** Sous-titre ajouté par l'utilisateur, puis ceux placés à côté de la vidéo. */
    private suspend fun loadSubtitles(video: VideoItem, preferences: PlaybackPreferences): List<SubtitleTrackUiState> =
        withContext(container.ioDispatcher) {
            val attached = preferences.attachedSubtitles[video.name]
                ?.takeIf { runCatching { File(URI(it.uri)).isFile }.getOrDefault(false) }
                ?.let {
                    SubtitleTrackUiState(
                        id = "attached_${it.label}",
                        label = it.label,
                        language = it.language,
                        isSelected = it.isActive,
                        isExternal = true,
                        uriString = it.uri,
                    )
                }
            val local = loadLocalSubtitles(video, canSelect = attached?.isSelected != true)
            listOfNotNull(attached) + local.filter { it.uriString != attached?.uriString }
        }

    /**
     * Sans choix enregistré, le sous-titre sans indication de langue, ou dans la langue de
     * l'appareil, est activé d'office ; les autres sont seulement proposés dans la liste.
     */
    private fun loadLocalSubtitles(video: VideoItem, canSelect: Boolean): List<SubtitleTrackUiState> {
        val suffixes = container.videoRepository.findSubtitles(video)
            .associateWith { VideoNameParser.subtitleSuffix(it.name, video.fileName).orEmpty() }
        val language = when (val choice = trackChoice.subtitleLanguage) {
            null, TrackChoice.UNKNOWN_LANGUAGE -> Locale.getDefault().language
            else -> choice
        }
        // Le suffixe le plus court : « fr » plutôt que « fr.forced ».
        val preferred = suffixes.filterValues { it.isEmpty() || it.startsWith(language) }
            .minWithOrNull(compareBy({ it.value.isEmpty() }, { it.value.length }))?.key
            .takeIf { canSelect && !areSubtitlesRefused(trackChoice) }

        return suffixes.mapNotNull { (subtitle, suffix) ->
            container.subtitleImporter.importFile(subtitle.uri, subtitle.name)?.let { uri ->
                SubtitleTrackUiState(
                    id = "local_${subtitle.name}",
                    label = subtitle.name,
                    language = suffix.substringBefore('.').takeIf { it.length in 2..3 },
                    isSelected = subtitle == preferred,
                    isExternal = true,
                    uriString = uri,
                    isForced = "forced" in suffix,
                )
            }
        }
    }

    /**
     * La suite est celle de la liste lancée par « Tout lire », sinon celle du groupe (épisodes d'une
     * série, films d'une saga). Hors groupe, rien n'est proposé : le scan brut contient aussi les
     * vidéos personnelles masquées ailleurs.
     */
    private fun findNextVideo(video: VideoItem, group: VideoItem?): VideoItem? {
        val queueIndex = queue.indexOf(video.name)
        if (queueIndex >= 0) {
            val nextName = queue.getOrNull(queueIndex + 1)
            return container.videoRepository.getRawVideos().find { it.name == nextName }
        }
        val episodes = group?.episodes.orEmpty()
        val currentIndex = episodes.indexOfFirst { it.name == video.name }
        return if (currentIndex >= 0) episodes.getOrNull(currentIndex + 1) else null
    }

    fun setBuffering(isBuffering: Boolean) {
        _uiState.update { it.copy(isBuffering = isBuffering) }
    }

    fun setErrorMessage(msg: UiText?, detail: String? = null) {
        _uiState.update { it.copy(errorMessage = msg, errorDetail = detail) }
    }

    fun setNotice(notice: PlayerNotice?) {
        _uiState.update { it.copy(notice = notice) }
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

    /** Position visée pendant un geste ou sur la barre : affichée, mais ni enregistrée ni comptée comme lue. */
    fun previewPosition(positionMs: Long) {
        _positionMs.value = positionMs
    }

    /** Appelé toutes les [PLAYBACK_TICK_MS] de lecture réelle. */
    fun onPlaybackTick(positionMs: Long, durationMs: Long) {
        onPositionChanged(positionMs, durationMs)
        val isNearEnd = durationMs > 0L && positionMs >= durationMs * WATCHED_THRESHOLD_RATIO
        playedNearEndMs = if (isNearEnd) playedNearEndMs + PLAYBACK_TICK_MS else 0L
        if (playedNearEndMs >= WATCHED_CONFIRMATION_MS) markWatched()
    }

    private fun markWatched() {
        val video = _uiState.value.currentVideo ?: return
        if (hasMarkedWatchedThisSession) return
        hasMarkedWatchedThisSession = true
        viewModelScope.launch {
            container.watchStateRepository.setWatched(
                videoName = video.name,
                watched = true,
                mediaStoreId = video.mediaStoreId,
            )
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
        // Fin atteinte en déplaçant la barre : la vidéo n'a pas été vue pour autant.
        if (playedNearEndMs > 0L) markWatched()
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
            it.copy(
                aspectRatioMode = next,
                gestureFeedback = GestureFeedback(type = FeedbackType.ASPECT_RATIO, text = uiText(R.string.player_format, next.label)),
            )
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

    /** Reprend le volume réel du téléphone, sans l'annoncer à l'écran. */
    fun setInitialVolumePercent(newVol: Float) {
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
                    text = uiText(R.string.feedback_volume, coercedInt),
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
                    text = uiText(R.string.feedback_brightness, pct),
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
                    text = UiText.Raw(text),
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
        val isChoosingSubtitle = isSubtitleChoicePending && (audio.isNotEmpty() || subtitles.isNotEmpty())
        if (isChoosingSubtitle) isSubtitleChoicePending = false
        _uiState.update { state ->
            val externalTracks = state.subtitleTracks.filter { it.isExternal }
            val mergedSubtitles = mergeSubtitleTracks(subtitles, externalTracks)
            val selectedAudio = state.selectedAudioTrackId ?: preferredAudioTrack(audio, trackChoice)?.id
            val audioLanguage = audio.find { it.id == selectedAudio }?.language
            val resolvedSelectedSub = resolveSelectedSubtitleId(
                state.selectedSubtitleTrackId,
                externalTracks,
                mergedSubtitles,
            ) ?: if (isChoosingSubtitle) preferredSubtitleTrack(mergedSubtitles, trackChoice, audioLanguage)?.id else null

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
        _uiState.value.audioTracks.find { it.id == id }?.language?.let { language ->
            rememberChoice { it.copy(audioLanguage = language) }
        }
        _uiState.update { state ->
            state.copy(
                selectedAudioTrackId = id,
                audioTracks = state.audioTracks.map { it.copy(isSelected = it.id == id) },
            )
        }
    }

    fun selectSubtitleTrack(id: String?) {
        isSubtitleChoicePending = false
        val tracks = _uiState.value.subtitleTracks
        val track = tracks.find { it.id == id }
        val language = when {
            track != null -> track.language ?: TrackChoice.UNKNOWN_LANGUAGE
            tracks.any { it.isSelected && it.isForced } -> TrackChoice.SUBTITLES_NEVER
            else -> TrackChoice.SUBTITLES_OFF
        }
        rememberChoice(selectedUri = track?.uriString) { it.copy(subtitleLanguage = language) }
        _uiState.update { state ->
            state.copy(
                selectedSubtitleTrackId = id,
                subtitleTracks = state.subtitleTracks.map { it.copy(isSelected = it.id == id) },
            )
        }
    }

    /** Enregistre le choix pour la suite de la série, et si le sous-titre ajouté reste celui à afficher. */
    private fun rememberChoice(selectedUri: String? = null, change: (TrackChoice) -> TrackChoice) {
        val video = _uiState.value.currentVideo ?: return
        val isSubtitleChoice = change(TrackChoice()).subtitleLanguage != null
        trackChoice = change(trackChoice)
        viewModelScope.launch {
            container.playbackPreferences.update { preferences ->
                val attached = preferences.attachedSubtitles[video.name]
                val updated = preferences.withChoice(video, change)
                if (attached == null || !isSubtitleChoice) {
                    updated
                } else {
                    val subtitle = attached.copy(isActive = attached.uri == selectedUri)
                    updated.copy(attachedSubtitles = updated.attachedSubtitles + (video.name to subtitle))
                }
            }
        }
    }

    /** Fichier choisi sur l'appareil : copié en arrière-plan, puis affiché. */
    fun importSubtitle(uri: String) {
        _uiState.update { it.copy(isImportingSubtitle = true) }
        viewModelScope.launch {
            val subtitle = withContext(container.ioDispatcher) { container.subtitleImporter.importPicked(uri) }
            _uiState.update { it.copy(isImportingSubtitle = false) }
            if (subtitle == null) {
                setNotice(PlayerNotice(UNREADABLE_SUBTITLE_MESSAGE))
            } else {
                addExternalSubtitle(subtitle.label, subtitle.uri)
            }
        }
    }

    fun addExternalSubtitle(label: String, uriString: String, language: String? = null) {
        isSubtitleChoicePending = false
        val id = "ext_${System.currentTimeMillis()}"
        val newTrack = SubtitleTrackUiState(
            id = id,
            label = label,
            language = language,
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
        val video = _uiState.value.currentVideo ?: return
        viewModelScope.launch {
            container.playbackPreferences.attachSubtitle(video.name, AttachedSubtitle(label, uriString, language))
        }
    }

    fun setSubtitleScale(scale: Float) {
        viewModelScope.launch { container.playbackPreferences.update { it.copy(subtitleScale = scale) } }
    }

    fun playNextVideo() {
        val next = _uiState.value.nextVideo ?: return
        loadVideo(next.name)
    }

    fun adjustSubtitleOffset(deltaMs: Long) {
        _uiState.update {
            val newOffset = (it.subtitleOffsetMs + deltaMs).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
            it.copy(
                subtitleOffsetMs = newOffset,
                gestureFeedback = GestureFeedback(
                    type = FeedbackType.SEEK_FORWARD,
                    text = uiText(
                        R.string.feedback_subtitles,
                        if (newOffset >= 0) "+$newOffset" else "$newOffset",
                    ),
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
                    text = uiText(R.string.feedback_timer, minutes),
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
        loadVideo(episode.name)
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

        /** Intervalle entre deux appels à [onPlaybackTick]. */
        const val PLAYBACK_TICK_MS = 250L

        /** Lecture nécessaire au-delà de 90 % pour marquer la vidéo comme vue. */
        const val WATCHED_CONFIRMATION_MS = 5_000L
        private const val RESUME_BANNER_MIN_MS = 10_000L
        val MISSING_FILE_MESSAGE = uiText(R.string.error_missing_file)
        private val UNREADABLE_SUBTITLE_MESSAGE = uiText(R.string.error_subtitle_file)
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

        fun factory(
            videoName: String,
            container: AppContainer,
            queue: List<String> = emptyList(),
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PlayerViewModel(videoName, container, queue) as T
                }
            }
    }
}
