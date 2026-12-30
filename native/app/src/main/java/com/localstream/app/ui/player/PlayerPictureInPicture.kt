package com.localstream.app.ui.player

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.media3.common.Player
import com.localstream.app.R

private const val ACTION_PIP_COMMAND = "com.localstream.app.PIP_COMMAND"
private const val EXTRA_COMMAND = "command"
internal const val SKIP_MS = 10_000L

/** Boutons de la fenêtre flottante. */
private enum class PipCommand(val icon: Int, val labelId: Int) {
    REWIND(android.R.drawable.ic_media_rew, R.string.player_rewind_10_seconds),
    PLAY(android.R.drawable.ic_media_play, R.string.action_play),
    PAUSE(android.R.drawable.ic_media_pause, R.string.action_pause),
    FORWARD(android.R.drawable.ic_media_ff, R.string.player_forward_10_seconds),
}

/** Lecture ou pause ; play() est sans effet sur une vidéo terminée, qui est donc relancée du début. */
internal fun Player.togglePlayback() {
    if (isPlaying) {
        pause()
    } else {
        if (playbackState == Player.STATE_ENDED) seekTo(0L)
        play()
    }
}

internal fun Player.skipBy(deltaMs: Long) {
    val target = (currentPosition + deltaMs).coerceAtLeast(0L)
    seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
}

/**
 * Gère la fenêtre flottante : ses boutons, ses proportions et son ouverture quand on quitte l'app
 * pendant la lecture. Renvoie true tant qu'elle est affichée.
 */
@Composable
internal fun rememberPictureInPictureMode(
    activity: Activity?,
    player: Player,
    isPlaying: Boolean,
    aspectRatio: Rational,
): Boolean {
    var isInPictureInPicture by remember { mutableStateOf(false) }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity !is ComponentActivity) return false

    LaunchedEffect(activity, isPlaying, aspectRatio) {
        runCatching { activity.setPictureInPictureParams(pictureInPictureParams(activity, isPlaying, aspectRatio)) }
    }
    DisposableEffect(activity) {
        isInPictureInPicture = activity.isInPictureInPictureMode
        val listener = Consumer<PictureInPictureModeChangedInfo> { isInPictureInPicture = it.isInPictureInPictureMode }
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
    }
    DisposableEffect(activity, player) {
        // À partir d'Android 12, setAutoEnterEnabled s'en charge, avec une meilleure animation.
        val listener = Runnable {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && player.isPlaying) enterPictureInPicture(activity)
        }
        activity.addOnUserLeaveHintListener(listener)
        onDispose { activity.removeOnUserLeaveHintListener(listener) }
    }
    DisposableEffect(activity, player, isInPictureInPicture) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (PipCommand.entries.getOrNull(intent.getIntExtra(EXTRA_COMMAND, -1))) {
                    PipCommand.REWIND -> player.skipBy(-SKIP_MS)
                    PipCommand.FORWARD -> player.skipBy(SKIP_MS)
                    PipCommand.PLAY, PipCommand.PAUSE -> player.togglePlayback()
                    null -> Unit
                }
            }
        }
        val isRegistered = isInPictureInPicture
        if (isRegistered) {
            val filter = IntentFilter(ACTION_PIP_COMMAND)
            ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        onDispose { if (isRegistered) activity.unregisterReceiver(receiver) }
    }
    return isInPictureInPicture
}

/** Ouvre la fenêtre flottante avec les derniers paramètres enregistrés. */
internal fun enterPictureInPicture(activity: Activity?) {
    if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    // Refusé si l'utilisateur a désactivé la fonction pour l'app dans les réglages système.
    runCatching { activity.enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }
}

@RequiresApi(Build.VERSION_CODES.O)
private fun pictureInPictureParams(context: Context, isPlaying: Boolean, aspectRatio: Rational): PictureInPictureParams {
    val commands = listOf(
        PipCommand.REWIND,
        if (isPlaying) PipCommand.PAUSE else PipCommand.PLAY,
        PipCommand.FORWARD,
    )
    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(aspectRatio)
        .setActions(commands.map { remoteAction(context, it) })
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(isPlaying)
    return builder.build()
}

@RequiresApi(Build.VERSION_CODES.O)
private fun remoteAction(context: Context, command: PipCommand): RemoteAction {
    val intent = Intent(ACTION_PIP_COMMAND)
        .setPackage(context.packageName)
        .putExtra(EXTRA_COMMAND, command.ordinal)
    val pendingIntent = PendingIntent.getBroadcast(context, command.ordinal, intent, PendingIntent.FLAG_IMMUTABLE)
    val label = context.getString(command.labelId)
    return RemoteAction(Icon.createWithResource(context, command.icon), label, label, pendingIntent)
}

/** Proportions acceptées par Android : au-delà, l'ouverture de la fenêtre échouerait. */
internal fun pictureInPictureRatio(width: Int, height: Int): Rational? {
    if (width <= 0 || height <= 0) return null
    val ratio = width.toFloat() / height
    return when {
        ratio > MAX_PIP_RATIO -> Rational(239, 100)
        ratio < 1 / MAX_PIP_RATIO -> Rational(100, 239)
        else -> Rational(width, height)
    }
}

private const val MAX_PIP_RATIO = 2.38f
