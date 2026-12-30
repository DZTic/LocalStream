package com.localstream.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import java.util.UUID

/**
 * Rend la lecture visible du système : boutons d'un casque ou d'écouteurs, montre connectée.
 * La session n'existe que tant que la vidéo est à l'écran (fenêtre flottante comprise) : sinon, un
 * appui sur le casque relancerait le son d'un lecteur resté en arrière-plan.
 */
@Composable
internal fun PlayerMediaSession(player: Player) {
    val context = LocalContext.current
    LifecycleStartEffect(player) {
        // Identifiant unique exigé si l'ancien lecteur n'est pas encore fermé.
        val session = MediaSession.Builder(context, player).setId(UUID.randomUUID().toString()).build()
        onStopOrDispose { session.release() }
    }
}
