@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.media3.common.util.UnstableApi::class,
)

package com.localstream.app.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Rational
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.localstream.app.LocalStreamApplication
import com.localstream.app.R
import com.localstream.app.data.local.SubtitleImporter
import com.localstream.app.domain.PlaybackResolver
import com.localstream.app.ui.asString
import com.localstream.app.ui.subtitles.SubtitlePickerSheet
import com.localstream.app.ui.subtitles.SubtitlePickerViewModel
import com.localstream.app.ui.theme.AppIcons
import com.localstream.app.ui.theme.Black
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc800
import com.localstream.app.ui.theme.Zinc900
import com.localstream.app.ui.uiText
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

private const val CONTROLS_TIMEOUT_MS = 4000L
private const val FEEDBACK_TIMEOUT_MS = 1500L
private const val DRAG_SEEK_THROTTLE_MS = 100L

@Suppress("LongMethod", "CyclomaticComplexMethod", "TooManyFunctions")
@Composable
fun PlayerScreen(
    videoName: String,
    onBack: () -> Unit,
    queue: List<String> = emptyList(),
    viewModel: PlayerViewModel = run {
        val container = (LocalContext.current.applicationContext as LocalStreamApplication).container
        // Clé : une vidéo lancée pendant qu'une autre est en fenêtre flottante a son propre état.
        viewModel(key = "$videoName|${queue.hashCode()}", factory = PlayerViewModel.factory(videoName, container, queue))
    },
) {
    val context = LocalContext.current
    val videoDescription = stringResource(R.string.player_video)
    val toggleControlsLabel = stringResource(R.string.player_toggle_controls)
    val appContainer = (context.applicationContext as LocalStreamApplication).container
    val activity = context as? Activity
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val subtitlePickerViewModel: SubtitlePickerViewModel = viewModel(
        factory = SubtitlePickerViewModel.factory(appContainer)
    )
    val subPickerUiState by subtitlePickerViewModel.uiState.collectAsStateWithLifecycle()

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(activity) {
        val window = activity?.window
        val isDedicatedPlayer = activity is PlayerActivity
        val requestLandscape = if (!isDedicatedPlayer) {
            // Dans MainActivity (fallback) : setRequestedOrientation est un IPC synchrone
            // posté pour que la première image soit dessinée avant l'aller-retour window manager.
            Runnable {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else {
            null
        }
        if (requestLandscape != null) {
            window?.decorView?.post(requestLandscape) ?: requestLandscape.run()
        }
        if (window != null) {
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (requestLandscape != null) {
                // Sortie avant l'exécution du Runnable : ne pas repasser en paysage après coup.
                window?.decorView?.removeCallbacks(requestLandscape)
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, window.decorView)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
            if (!isDedicatedPlayer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activity != null) {
                runCatching {
                    activity.setPictureInPictureParams(
                        PictureInPictureParams.Builder().setAutoEnterEnabled(false).build(),
                    )
                }
            }
        }
    }

    var isVolumeInitialized by remember { mutableStateOf(false) }
    var dragStartVolume by remember { mutableFloatStateOf(0f) }
    var dragStartBrightness by remember { mutableFloatStateOf(0f) }
    var dragStartSeekPos by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        audioManager?.musicVolumePercent()?.let(viewModel::setInitialVolumePercent)
        isVolumeInitialized = true
    }

    LaunchedEffect(uiState.volumePercent, isVolumeInitialized) {
        if (!isVolumeInitialized) return@LaunchedEffect
        try {
            audioManager?.let { am ->
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                if (maxVol > 0) {
                    val targetVol = ((uiState.volumePercent / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
                    val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    if (curVol != targetVol) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    var showTracksSheet by remember { mutableStateOf(false) }

    val subtitleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.importSubtitle(it.toString())
            showTracksSheet = false
            viewModel.setOnlineSubtitlesSheetVisible(false)
        }
    }

    // TalkBack a besoin de temps pour parcourir les commandes : elles restent alors affichées.
    val isTouchExplorationEnabled = remember(context) {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        manager?.isTouchExplorationEnabled == true
    }
    LaunchedEffect(uiState.isControlsVisible, uiState.isPlaying, uiState.isLocked) {
        val canAutoHide = !uiState.isLocked && !isTouchExplorationEnabled
        if (uiState.isControlsVisible && uiState.isPlaying && canAutoHide) {
            delay(CONTROLS_TIMEOUT_MS)
            viewModel.setControlsVisible(false)
        }
    }

    LaunchedEffect(uiState.gestureFeedback) {
        if (uiState.gestureFeedback != null) {
            delay(FEEDBACK_TIMEOUT_MS)
            viewModel.clearGestureFeedback()
        }
    }

    LaunchedEffect(uiState.brightnessPercent) {
        val brightness = uiState.brightnessPercent
        if (brightness >= 0f) {
            activity?.window?.attributes = activity?.window?.attributes?.apply {
                screenBrightness = brightness
            }
        }
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.attributes = activity?.window?.attributes?.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    val renderersFactory = remember(context) { SubtitleOffsetRenderersFactory(context) }
    LaunchedEffect(renderersFactory, uiState.subtitleOffsetMs) {
        renderersFactory.offsetMs = uiState.subtitleOffsetMs
    }

    val exoPlayer = remember(context) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        renderersFactory
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .build()
    }

    var loudnessEnhancer by remember { mutableStateOf<LoudnessEnhancer?>(null) }

    LaunchedEffect(uiState.isAudioBoostEnabled) {
        if (uiState.isAudioBoostEnabled && loudnessEnhancer == null) {
            try {
                val audioSessionId = exoPlayer.audioSessionId
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId != 0) {
                    loudnessEnhancer = LoudnessEnhancer(audioSessionId)
                }
            } catch (_: Exception) {
                loudnessEnhancer = null
            }
        } else if (!uiState.isAudioBoostEnabled && loudnessEnhancer != null) {
            try {
                loudnessEnhancer?.release()
            } catch (_: Exception) {
            }
            loudnessEnhancer = null
        }
    }

    LaunchedEffect(uiState.isAudioBoostEnabled, uiState.audioBoostLevel, loudnessEnhancer) {
        try {
            loudnessEnhancer?.let { enhancer ->
                enhancer.enabled = uiState.isAudioBoostEnabled
                if (uiState.isAudioBoostEnabled) {
                    enhancer.setTargetGain((uiState.audioBoostLevel * 20).coerceIn(0, 2000))
                }
            }
        } catch (_: Exception) {
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                loudnessEnhancer?.release()
                loudnessEnhancer = null
            } catch (_: Exception) {
            }
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        // ON_STOP et non ON_PAUSE : en fenêtre flottante l'activité est en pause mais reste visible.
        // Fermer cette fenêtre, éteindre l'écran ou changer d'app déclenche ON_STOP.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) exoPlayer.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(exoPlayer) {
        viewModel.sleepTimerExpired.collect { exoPlayer.pause() }
    }

    var aspectRatio by remember { mutableStateOf(Rational(16, 9)) }
    val isInPictureInPicture = rememberPictureInPictureMode(activity, exoPlayer, uiState.isPlaying, aspectRatio)
    PlayerMediaSession(exoPlayer)

    val pickSubtitleFile: () -> Unit = {
        // En pause d'abord : ouvrir le sélecteur ne doit pas passer la vidéo en fenêtre flottante.
        exoPlayer.pause()
        subtitleFilePicker.launch(SubtitleImporter.PICKER_MIME_TYPES)
    }

    var isPlayerReady by remember { mutableStateOf(false) }
    var currentTracksState by remember { mutableStateOf(Tracks.EMPTY) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> {
                        viewModel.setBuffering(true)
                        viewModel.onPlaybackLeftEnd()
                    }
                    Player.STATE_READY -> {
                        viewModel.setBuffering(false)
                        viewModel.setErrorMessage(null)
                        isPlayerReady = true
                        val dur = exoPlayer.duration.coerceAtLeast(0L)
                        if (dur > 0L) {
                            viewModel.onPositionChanged(exoPlayer.currentPosition.coerceAtLeast(0L), dur)
                        }
                    }
                    Player.STATE_ENDED -> {
                        viewModel.setBuffering(false)
                        viewModel.onVideoEnded()
                    }
                    else -> viewModel.setBuffering(false)
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                pictureInPictureRatio(videoSize.width, videoSize.height)?.let { aspectRatio = it }
            }

            override fun onPlayerError(error: PlaybackException) {
                viewModel.setBuffering(false)
                viewModel.setErrorMessage(playbackErrorMessage(error.errorCode), error.errorCodeName)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                viewModel.onPlayingStateChanged(isPlaying)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) {
                    viewModel.onPositionChanged(exoPlayer.currentPosition.coerceAtLeast(0L), dur)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracksState = tracks
                unsupportedTrackNotice(tracks)?.let(viewModel::setNotice)
                val audioList = mutableListOf<AudioTrackUiState>()
                val subList = mutableListOf<SubtitleTrackUiState>()

                for (groupIndex in 0 until tracks.groups.size) {
                    val group = tracks.groups[groupIndex]
                    val trackType = group.type
                    for (i in 0 until group.length) {
                        val format = group.getTrackFormat(i)
                        val id = format.id ?: "$trackType-$groupIndex-$i"
                        val isSelected = group.isTrackSelected(i)

                        if (trackType == C.TRACK_TYPE_AUDIO) {
                            val audioChannels = when (format.channelCount) {
                                1 -> "Mono"
                                2 -> context.getString(R.string.track_stereo)
                                6 -> "5.1"
                                8 -> "7.1"
                                else -> if (format.channelCount > 0) context.getString(R.string.track_channels, format.channelCount) else null
                            }
                            val audioCodec = format.sampleMimeType?.substringAfterLast('/')?.uppercase()
                            val baseLabel = buildString {
                                append(format.label ?: format.language ?: context.getString(R.string.track_number, i + 1))
                                val extras = listOfNotNull(audioChannels, audioCodec).joinToString(", ")
                                if (extras.isNotBlank()) {
                                    append(" ($extras)")
                                }
                            }
                            val richLabel = if (group.isTrackSupported(i)) {
                                baseLabel
                            } else {
                                context.getString(R.string.track_unsupported, baseLabel)
                            }
                            audioList.add(
                                AudioTrackUiState(
                                    id = id,
                                    label = richLabel,
                                    language = format.language,
                                    isSelected = isSelected,
                                    isSupported = group.isTrackSupported(i),
                                )
                            )
                        } else if (trackType == C.TRACK_TYPE_TEXT) {
                            val label = format.label ?: format.language ?: context.getString(R.string.track_number, i + 1)
                            subList.add(
                                SubtitleTrackUiState(
                                    id = id,
                                    label = label,
                                    language = format.language,
                                    isSelected = isSelected,
                                    isForced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
                                )
                            )
                        }
                    }
                }
                viewModel.updateTracks(audioList, subList)
            }
        }
        val keyframeAligner = KeyframeSeekAligner(exoPlayer)
        exoPlayer.addListener(listener)
        exoPlayer.addListener(keyframeAligner)
        exoPlayer.setVideoFrameMetadataListener(keyframeAligner)
        onDispose {
            keyframeAligner.release()
            exoPlayer.clearVideoFrameMetadataListener(keyframeAligner)
            exoPlayer.removeListener(keyframeAligner)
            exoPlayer.removeListener(listener)
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            exoPlayer.release()
        }
    }

    LaunchedEffect(uiState.selectedAudioTrackId, uiState.selectedSubtitleTrackId, currentTracksState) {
        val tracks = currentTracksState
        val builder = exoPlayer.trackSelectionParameters.buildUpon()

        val selAudioId = uiState.selectedAudioTrackId
        if (selAudioId != null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            findTrackOverride(tracks, C.TRACK_TYPE_AUDIO, selAudioId)?.let {
                builder.setOverrideForType(it)
            }
        }

        val selSubId = uiState.selectedSubtitleTrackId
        if (selSubId == null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            findTrackOverride(tracks, C.TRACK_TYPE_TEXT, selSubId, uiState.subtitleTracks)?.let {
                builder.setOverrideForType(it)
            }
        }

        exoPlayer.trackSelectionParameters = builder.build()
    }

    val externalTracks = remember(uiState.subtitleTracks) {
        uiState.subtitleTracks.filter { it.isExternal && !it.uriString.isNullOrBlank() }
    }
    val externalUris = remember(externalTracks) {
        externalTracks.mapNotNull { it.uriString }.toSet()
    }

    var attachedSubtitleUris by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(uiState.currentVideo) {
        val video = uiState.currentVideo ?: return@LaunchedEffect

        attachedSubtitleUris = externalUris
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        isPlayerReady = false
        // Fichier absent : le message est déjà affiché par le ViewModel.
        val uri = videoUri(video) ?: return@LaunchedEffect
        // Sous-titres locaux fournis dès le départ : une seule préparation du média.
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setSubtitleConfigurations(externalTracks.map(::subtitleConfiguration))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(uiState.mediaTitle)
                    .setArtworkUri(uiState.artworkUrl?.let(Uri::parse))
                    .build(),
            )
            .build()
        try {
            exoPlayer.setMediaItem(mediaItem, uiState.initialPositionMs)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        } catch (e: IllegalStateException) {
            // Lien d'un type sans module de lecture (DASH…) : ExoPlayer lève l'erreur au lieu de la signaler.
            viewModel.setErrorMessage(uiText(R.string.error_link_type), e.message)
        }
    }

    LaunchedEffect(externalUris) {
        if (externalUris.isEmpty() || externalUris == attachedSubtitleUris) return@LaunchedEffect
        val currentVideo = uiState.currentVideo ?: return@LaunchedEffect
        val uri = videoUri(currentVideo) ?: return@LaunchedEffect

        val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val currentMediaItem = exoPlayer.currentMediaItem
        val mediaItem = (currentMediaItem?.buildUpon() ?: MediaItem.Builder().setUri(uri))
            .setSubtitleConfigurations(externalTracks.map(::subtitleConfiguration))
            .build()

        attachedSubtitleUris = externalUris
        exoPlayer.setMediaItem(mediaItem, currentPos)
        exoPlayer.prepare()
        exoPlayer.play()
    }

    LaunchedEffect(exoPlayer, isPlayerReady, uiState.isPlaying) {
        if (isPlayerReady && uiState.isPlaying) {
            while (isActive) {
                viewModel.onPlaybackTick(
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    durationMs = exoPlayer.duration.coerceAtLeast(0L),
                )
                delay(PlayerViewModel.PLAYBACK_TICK_MS)
            }
        }
    }

    LaunchedEffect(uiState.playbackSpeed) {
        if (!uiState.isQuickSpeedActive) {
            exoPlayer.setPlaybackSpeed(uiState.playbackSpeed)
        }
    }

    BackHandler {
        onBack()
    }

    val openInExternalPlayer: () -> Unit = {
        uiState.currentVideo?.let { video ->
            exoPlayer.pause()
            val request = ExternalPlayback.Request(video, viewModel.positionMs.value)
            openExternally(context, request, packageName = "", launch = context::startActivity)
        }
    }

    var pendingSeekTargetMs by remember { mutableStateOf<Long?>(null) }
    var lastRealSeekAtMs by remember { mutableStateOf(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .semantics {
                contentDescription = videoDescription
                onClick(label = toggleControlsLabel) {
                    viewModel.toggleControlsVisibility()
                    true
                }
            }
            .pointerInput(Unit) {
                detectPlayerGestures(
                    PlayerGestureCallbacks(
                        onTap = {
                            viewModel.toggleControlsVisibility()
                        },
                        onDoubleTapLeft = {
                            if (!uiState.isLocked) {
                                viewModel.triggerDoubleTapSeek(RippleSide.LEFT, 10)
                                exoPlayer.skipBy(-SKIP_MS)
                            }
                        },
                        onDoubleTapRight = {
                            if (!uiState.isLocked) {
                                viewModel.triggerDoubleTapSeek(RippleSide.RIGHT, 10)
                                exoPlayer.skipBy(SKIP_MS)
                            }
                        },
                        onLongPressStart = {
                            if (!uiState.isLocked) {
                                viewModel.setQuickSpeedActive(true)
                                exoPlayer.setPlaybackSpeed(2.0f)
                            }
                        },
                        onLongPressEnd = {
                            if (!uiState.isLocked) {
                                viewModel.setQuickSpeedActive(false)
                                exoPlayer.setPlaybackSpeed(uiState.playbackSpeed)
                            }
                        },
                        onDragStart = {
                            // Les boutons du téléphone ont pu changer le volume depuis le dernier geste.
                            audioManager?.musicVolumePercent()?.let(viewModel::setInitialVolumePercent)
                            dragStartVolume = viewModel.uiState.value.volumePercent
                            val curB = uiState.brightnessPercent
                            dragStartBrightness = if (curB >= 0f) curB else getScreenBrightness(activity)
                            dragStartSeekPos = pendingSeekTargetMs ?: exoPlayer.currentPosition
                        },
                        onVerticalDragLeft = { deltaRatio ->
                            if (!uiState.isLocked) {
                                val target = (dragStartBrightness + deltaRatio).coerceIn(0.05f, 1.0f)
                                viewModel.setBrightnessPercent(target)
                            }
                        },
                        onVerticalDragRight = { deltaRatio ->
                            if (!uiState.isLocked) {
                                val target = (dragStartVolume + deltaRatio * 100f).coerceIn(0f, 100f)
                                viewModel.setVolumePercent(target)
                            }
                        },
                        onHorizontalDrag = { ratio ->
                            if (!uiState.isLocked) {
                                val dur = exoPlayer.duration.coerceAtLeast(1L)
                                val seekOffset = (ratio * 60000L).toLong()
                                val targetPos = (dragStartSeekPos + seekOffset).coerceIn(0L, dur)
                                pendingSeekTargetMs = targetPos
                                viewModel.previewPosition(targetPos)
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastRealSeekAtMs >= DRAG_SEEK_THROTTLE_MS) {
                                    lastRealSeekAtMs = now
                                    exoPlayer.seekTo(targetPos)
                                }
                            }
                        },
                        onDragEnd = {
                            val target = pendingSeekTargetMs
                            if (target != null) {
                                exoPlayer.seekTo(target)
                            }
                            pendingSeekTargetMs = null
                        },
                    ),
                )
            },
    ) {
        AndroidView(
            factory = { ctx ->
                RatioPlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    subtitleView?.apply {
                        val captionStyle = CaptionStyleCompat(
                            AndroidColor.WHITE,
                            AndroidColor.TRANSPARENT,
                            AndroidColor.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            AndroidColor.BLACK,
                            Typeface.DEFAULT_BOLD,
                        )
                        setStyle(captionStyle)
                        setBottomPaddingFraction(SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
                    }
                }
            },
            update = { playerView ->
                // L'écran peut s'éteindre en pause, en fin de vidéo ou après une erreur.
                playerView.keepScreenOn = uiState.isPlaying || uiState.isBuffering
                playerView.subtitleView?.setFractionalTextSize(
                    SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 0.95f * uiState.subtitleScale,
                )
                playerView.applyAspectRatio(uiState.aspectRatioMode, isInPictureInPicture)
            },
            modifier = Modifier.fillMaxSize(),
        )

        if ((uiState.isBuffering || uiState.isImportingSubtitle) && uiState.errorMessage == null) {
            CircularProgressIndicator(
                color = Red600,
                modifier = Modifier
                    .size(56.dp)
                    .align(Alignment.Center),
            )
        }

        // Fenêtre flottante : la vidéo seule.
        if (isInPictureInPicture) return@Box

        uiState.errorMessage?.let { errorMsg ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Zinc900.copy(alpha = 0.95f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = AppIcons.ErrorOutline,
                        contentDescription = null,
                        tint = Red600,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.player_error_title),
                        color = White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = errorMsg.asString(),
                        color = Color.LightGray,
                        fontSize = 14.sp,
                    )
                    uiState.errorDetail?.let { detail ->
                        Text(
                            text = detail,
                            color = Color.LightGray,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.retryPlayback()
                                exoPlayer.prepare()
                                exoPlayer.play()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Red600),
                        ) {
                            Text(stringResource(R.string.action_retry), color = White)
                        }
                        if (uiState.errorMessage != PlayerViewModel.MISSING_FILE_MESSAGE) {
                            Button(
                                onClick = openInExternalPlayer,
                                colors = ButtonDefaults.buttonColors(containerColor = Zinc800),
                            ) {
                                Text(stringResource(R.string.player_external), color = White)
                            }
                        }
                    }
                }
            }
        }

        uiState.gestureFeedback?.let { feedback ->
            GestureFeedbackCard(
                feedback = feedback,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        DoubleTapRippleOverlay(
            rippleState = uiState.doubleTapRipple,
            onDismiss = viewModel::clearDoubleTapRipple,
        )

        if (uiState.showResumeBanner && uiState.resumePositionMs > 0L) {
            ResumeBanner(
                positionMs = uiState.resumePositionMs,
                onRestart = {
                    viewModel.restartFromBeginning()
                    exoPlayer.seekTo(0L)
                },
                onDismiss = viewModel::dismissResumeBanner,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, bottom = 80.dp),
            )
        }

        uiState.notice?.let { notice ->
            PlayerNoticeCard(
                notice = notice,
                onOpenExternalPlayer = openInExternalPlayer,
                onDismiss = { viewModel.setNotice(null) },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp, start = 24.dp, end = 24.dp),
            )
        }

        PlayerControlsOverlay(
            isVisible = uiState.isControlsVisible,
            isLocked = uiState.isLocked,
            title = uiState.mediaTitle ?: videoName,
            aspectRatioMode = uiState.aspectRatioMode,
            playbackSpeed = uiState.playbackSpeed,
            isPlaying = uiState.isPlaying,
            hasNextVideo = uiState.nextVideo != null,
            hasEpisodes = uiState.availableEpisodes.isNotEmpty(),
            sleepTimerActive = uiState.sleepTimerRemainingSeconds != null,
            isQuickSpeedActive = uiState.isQuickSpeedActive,
            positionMsFlow = viewModel.positionMs,
            durationMs = uiState.durationMs,
            onBack = onBack,
            onOpenTracks = { showTracksSheet = true },
            onOpenEpisodes = { viewModel.setEpisodesSheetVisible(true) },
            onOpenSleepTimer = { viewModel.setSleepTimerDialogVisible(true) },
            onSkipIntro = {
                viewModel.skipIntro()
                exoPlayer.seekTo(
                    (exoPlayer.currentPosition + PlayerViewModel.INTRO_SKIP_MS).coerceAtMost(exoPlayer.duration),
                )
            },
            onCycleAspect = viewModel::cycleAspectRatio,
            onCycleSpeed = viewModel::cyclePlaybackSpeed,
            onTogglePlay = {
                exoPlayer.togglePlayback()
            },
            onRewind = {
                viewModel.seekBy(-SKIP_MS)
                exoPlayer.skipBy(-SKIP_MS)
            },
            onForward = {
                viewModel.seekBy(SKIP_MS)
                exoPlayer.skipBy(SKIP_MS)
            },
            onNextVideo = viewModel::playNextVideo,
            onSeek = { newPos ->
                viewModel.previewPosition(newPos)
                exoPlayer.seekTo(newPos)
            },
            onToggleLock = viewModel::toggleLock,
            onEnterPip = {
                enterPictureInPicture(activity)
            },
        )

        if (uiState.isLocked) {
            IconButton(
                onClick = viewModel::toggleLock,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp)
                    .background(Zinc900.copy(alpha = 0.8f), CircleShape),
            ) {
                Icon(Icons.Filled.Lock, contentDescription = stringResource(R.string.player_unlock), tint = Red600)
            }
        }

        val nextVideo = uiState.nextVideo
        if (uiState.isNextVideoPromptVisible && nextVideo != null) {
            NextEpisodeOverlay(
                nextVideo = nextVideo,
                isAutoPlayEnabled = uiState.isAutoPlayNextEnabled,
                onPlayNext = viewModel::playNextVideo,
                onDismiss = viewModel::dismissNextVideoPrompt,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(24.dp),
            )
        }
    }

    if (showTracksSheet && !isInPictureInPicture) {
        TracksSelectionSheet(
            audioTracks = uiState.audioTracks,
            subtitleTracks = uiState.subtitleTracks,
            subtitleOffsetMs = uiState.subtitleOffsetMs,
            isAudioBoostEnabled = uiState.isAudioBoostEnabled,
            onSelectAudio = viewModel::selectAudioTrack,
            onSelectSubtitle = viewModel::selectSubtitleTrack,
            onAdjustSubtitleOffset = viewModel::adjustSubtitleOffset,
            onResetSubtitleOffset = viewModel::resetSubtitleOffset,
            onToggleAudioBoost = { viewModel.setAudioBoost(it) },
            subtitleScale = uiState.subtitleScale,
            onSelectSubtitleScale = viewModel::setSubtitleScale,
            onPickSubtitleFile = pickSubtitleFile,
            onOpenOnlineSubtitles = {
                showTracksSheet = false
                viewModel.setOnlineSubtitlesSheetVisible(true)
            },
            onDismiss = { showTracksSheet = false },
        )
    }

    if (uiState.isEpisodesSheetVisible && !isInPictureInPicture) {
        EpisodesSelectionSheet(
            episodes = uiState.availableEpisodes,
            currentVideoName = uiState.currentVideo?.name,
            onSelectEpisode = viewModel::selectEpisode,
            onDismiss = { viewModel.setEpisodesSheetVisible(false) },
        )
    }

    if (uiState.isSleepTimerDialogVisible && !isInPictureInPicture) {
        SleepTimerDialog(
            remainingSeconds = uiState.sleepTimerRemainingSeconds,
            onSetTimer = viewModel::startSleepTimer,
            onCancelTimer = viewModel::cancelSleepTimer,
            onDismiss = { viewModel.setSleepTimerDialogVisible(false) },
        )
    }

    if (uiState.isOnlineSubtitlesSheetVisible && !isInPictureInPicture) {
        SubtitlePickerSheet(
            uiState = subPickerUiState,
            // Une adresse ne part pas vers OpenSubtitles : elle peut contenir un jeton d'accès.
            initialQuery = uiState.currentVideo?.cleanTitle ?: videoName.takeUnless(PlaybackResolver::isStreamUrl).orEmpty(),
            onQueryChange = subtitlePickerViewModel::onQueryChange,
            onSearch = subtitlePickerViewModel::searchOpenSubtitles,
            onDownload = { subId, onDownloaded ->
                subtitlePickerViewModel.downloadSubtitle(subId, onDownloaded)
            },
            onPickLocal = pickSubtitleFile,
            onSubtitleSelected = { subtitle, file ->
                viewModel.addExternalSubtitle(subtitle.filename, Uri.fromFile(file).toString(), subtitle.language)
            },
            onDismiss = { viewModel.setOnlineSubtitlesSheetVisible(false) },
        )
    }
}

@Composable
private fun ResumeBanner(
    positionMs: Long,
    onRestart: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Zinc900.copy(alpha = 0.95f)),
        modifier = modifier.padding(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.player_resumed_at, formatTimeMs(positionMs)),
                color = White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Button(
                onClick = onRestart,
                colors = ButtonDefaults.buttonColors(containerColor = Red600),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(stringResource(R.string.player_restart), color = White, fontSize = 12.sp)
            }
            IconButton(
                onClick = onDismiss,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = White.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PlayerNoticeCard(
    notice: PlayerNotice,
    onOpenExternalPlayer: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Zinc900.copy(alpha = 0.95f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = notice.text.asString(),
                color = White,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = 12.dp),
            )
            if (notice.offersExternalPlayer) {
                TextButton(onClick = onOpenExternalPlayer) {
                    Text(stringResource(R.string.player_external), color = Red400, fontWeight = FontWeight.Bold)
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close), tint = White)
            }
        }
    }
}

/** Volume réel de la lecture, de 0 à 100. */
private fun AudioManager.musicVolumePercent(): Float? = runCatching {
    val max = getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max > 0) getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max else null
}.getOrNull()

@Suppress("CyclomaticComplexMethod", "ReturnCount")
private fun getScreenBrightness(activity: Activity?): Float {
    if (activity != null) {
        val lp = activity.window.attributes.screenBrightness
        if (lp >= 0f) return lp
        try {
            val sysBright = android.provider.Settings.System.getInt(
                activity.contentResolver,
                android.provider.Settings.System.SCREEN_BRIGHTNESS,
            )
            return (sysBright / 255f).coerceIn(0.05f, 1.0f)
        } catch (_: Exception) {
        }
    }
    return 0.5f
}

private fun findTrackOverrideById(tracks: Tracks, trackType: @C.TrackType Int, targetId: String): TrackSelectionOverride? {
    for (groupIndex in 0 until tracks.groups.size) {
        val group = tracks.groups[groupIndex]
        if (group.type != trackType) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            val id = format.id ?: "$trackType-$groupIndex-$i"
            if (id == targetId || group.mediaTrackGroup.id == targetId) {
                return TrackSelectionOverride(group.mediaTrackGroup, i)
            }
        }
    }
    return null
}

private fun findSubtitleOverrideByLabel(tracks: Tracks, targetLabel: String): TrackSelectionOverride? {
    for (groupIndex in 0 until tracks.groups.size) {
        val group = tracks.groups[groupIndex]
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            val formatLabel = format.label?.trim()
            if (formatLabel != null && formatLabel.equals(targetLabel, ignoreCase = true)) {
                return TrackSelectionOverride(group.mediaTrackGroup, i)
            }
        }
    }
    return null
}

private fun findTrackOverride(
    tracks: Tracks,
    trackType: @C.TrackType Int,
    targetId: String,
    subtitleTracks: List<SubtitleTrackUiState> = emptyList(),
): TrackSelectionOverride? {
    val directMatch = findTrackOverrideById(tracks, trackType, targetId)
    val fallbackMatch = if (directMatch == null && trackType == C.TRACK_TYPE_TEXT) {
        val targetLabel = subtitleTracks.find { it.id == targetId }?.label?.trim()
        if (!targetLabel.isNullOrBlank()) findSubtitleOverrideByLabel(tracks, targetLabel) else null
    } else {
        null
    }
    return directMatch ?: fallbackMatch
}

private fun subtitleConfiguration(track: SubtitleTrackUiState): MediaItem.SubtitleConfiguration {
    val trackUriString = track.uriString.orEmpty()
    val mimeType = when {
        trackUriString.endsWith(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
        trackUriString.endsWith(".ass", ignoreCase = true) ||
            trackUriString.endsWith(".ssa", ignoreCase = true) -> MimeTypes.TEXT_SSA
        else -> MimeTypes.APPLICATION_SUBRIP
    }

    val subUri = if (trackUriString.startsWith("content://") || trackUriString.startsWith("file://")) {
        Uri.parse(trackUriString)
    } else {
        Uri.fromFile(File(trackUriString))
    }
    return MediaItem.SubtitleConfiguration.Builder(subUri)
        .setId(track.id)
        .setLabel(track.label)
        .setMimeType(mimeType)
        .setLanguage(track.language)
        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        .build()
}
