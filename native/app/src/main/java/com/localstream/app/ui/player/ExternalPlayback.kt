package com.localstream.app.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.PlaybackResolver
import com.localstream.app.domain.model.VideoItem
import java.io.File
import kotlinx.coroutines.launch

private const val VLC_PACKAGE = "org.videolan.vlc"
private const val WATCHED_RATIO = 0.90
private const val NO_EXTERNAL_PLAYER_MESSAGE = "Aucune application compatible n'est installée."

/** Position renvoyée par un lecteur externe à sa fermeture. */
data class ExternalPlaybackResult(val positionMs: Long, val durationMs: Long, val isCompleted: Boolean)

/** Lecture dans une autre application : vidéo et position de départ, puis progression au retour. */
class ExternalPlayback(private val container: AppContainer) {

    data class Request(val video: VideoItem, val positionMs: Long)

    suspend fun prepare(name: String): Request {
        val watchedDates = container.watchStateRepository.getWatchedDates()
        val states = container.watchStateRepository.getPlaybackStatesMap()
        val video = PlaybackResolver.resolveVideo(
            name = name,
            grouped = container.videoRepository.getGroupedVideos(),
            raw = container.videoRepository.getRawVideos(),
            watched = watchedDates.keys,
            playbackStates = states,
        )
        val position = PlaybackResolver.resumePositionMs(
            state = states[video.name],
            watchedAt = watchedDates[video.name],
            durationMs = video.duration * 1000L,
        )
        return Request(video, position)
    }

    suspend fun saveResult(videoName: String, result: ExternalPlaybackResult) {
        val video = container.videoRepository.getRawVideos().find { it.name == videoName }
        val durationMs = result.durationMs.takeIf { it > 0L } ?: ((video?.duration ?: 0L) * 1000L)
        if (result.positionMs > 0L) {
            container.watchStateRepository.savePlaybackState(videoName, result.positionMs, durationMs)
        }
        val isWatched = result.isCompleted || (durationMs > 0L && result.positionMs >= durationMs * WATCHED_RATIO)
        if (isWatched) container.watchStateRepository.setWatched(videoName, true, video?.mediaStoreId)
    }
}

/** Ouvre une vidéo dans le lecteur choisi dans les Paramètres ; [queue] n'est suivie que par le lecteur intégré. */
@Composable
fun rememberVideoLauncher(container: AppContainer): (name: String, queue: List<String>) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val externalPlayback = remember(container) { ExternalPlayback(container) }
    val mode by container.settingsRepository.observePlayerMode.collectAsStateWithLifecycle("internal")
    val externalPackage by container.settingsRepository.observeExternalPlayer.collectAsStateWithLifecycle("")
    var externalVideoName by rememberSaveable { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { activityResult ->
        val name = externalVideoName
        val result = activityResult.data?.let(::readExternalResult)
        if (name != null && result != null) {
            container.applicationScope.launch { externalPlayback.saveResult(name, result) }
        }
    }

    return { name, queue ->
        if (mode == "external") {
            scope.launch {
                val request = externalPlayback.prepare(name)
                externalVideoName = request.video.name
                openExternally(context, request, externalPackage, launcher::launch)
            }
        } else {
            context.startActivity(PlayerActivity.createIntent(context, name, queue))
        }
    }
}

/** Essaie [packageName], puis toute autre application ; explique l'échec si aucune ne convient. */
internal fun openExternally(
    context: Context,
    request: ExternalPlayback.Request,
    packageName: String,
    launch: (Intent) -> Unit,
) {
    val uri = videoUri(request.video)
    if (uri == null) {
        Toast.makeText(context, PlayerViewModel.MISSING_FILE_MESSAGE, Toast.LENGTH_LONG).show()
        return
    }
    val hasOpened = listOf(packageName, "").distinct().any { target ->
        // ActivityNotFoundException, ou SecurityException si l'application refuse l'appel.
        runCatching { launch(externalPlayerIntent(uri, request, target)) }.isSuccess
    }
    if (!hasOpened) Toast.makeText(context, NO_EXTERNAL_PLAYER_MESSAGE, Toast.LENGTH_LONG).show()
}

private fun externalPlayerIntent(uri: Uri, request: ExternalPlayback.Request, packageName: String): Intent =
    Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (packageName.isNotBlank()) setPackage(packageName)
        putExtra("title", request.video.cleanTitle ?: request.video.fileName)
        // MX Player et ses équivalents ne renvoient la position que si on la demande.
        putExtra("return_result", true)
        if (request.positionMs > 0L) {
            // VLC attend un Long, les autres lecteurs un Int.
            if (packageName == VLC_PACKAGE) {
                putExtra("position", request.positionMs)
            } else {
                putExtra("position", request.positionMs.toInt())
            }
        }
    }

/** VLC renvoie `extra_position` ; MX Player, mpv et Just Player `position`, avec `end_by` en fin de lecture. */
private fun readExternalResult(data: Intent): ExternalPlaybackResult? {
    fun number(vararg keys: String): Long =
        keys.firstNotNullOfOrNull { key -> readNumber(data, key).takeIf { it > 0L } } ?: 0L

    val position = number("extra_position", "position")
    val isCompleted = data.getStringExtra("end_by") == "playback_completion"
    if (position <= 0L && !isCompleted) return null
    return ExternalPlaybackResult(position, number("extra_duration", "duration"), isCompleted)
}

/** Selon le lecteur, la valeur est un Int ou un Long. */
private fun readNumber(data: Intent, key: String): Long {
    val asInt = data.getIntExtra(key, 0)
    return if (asInt != 0) asInt.toLong() else data.getLongExtra(key, 0L)
}

internal fun videoUri(video: VideoItem): Uri? {
    val source = PlaybackResolver.sourceOf(video) ?: return null
    val parsed = Uri.parse(source)
    return if (parsed.scheme != null) parsed else Uri.fromFile(File(source))
}
