@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.localstream.app.ui.player

import android.content.Context
import android.os.Looper
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput

/** Décale les sous-titres pendant la lecture, qu'ils soient intégrés à la vidéo ou externes. */
class SubtitleOffsetRenderersFactory(context: Context) : DefaultRenderersFactory(context) {

    /** Positif : sous-titres affichés plus tard. Lu par le thread de lecture d'ExoPlayer. */
    @Volatile
    var offsetMs: Long = 0L

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val textRenderers = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, textRenderers)
        textRenderers.mapTo(out) { SubtitleOffsetRenderer(it) { offsetMs } }
    }
}

/** Fait croire au moteur de sous-titres que la lecture est décalée de [offsetMs]. */
internal class SubtitleOffsetRenderer(
    renderer: Renderer,
    private val offsetMs: () -> Long,
) : ForwardingRenderer(renderer) {

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
        super.render(shifted(positionUs), elapsedRealtimeUs)

    override fun resetPosition(positionUs: Long) = super.resetPosition(shifted(positionUs))

    /** Un sous-titre décalé au-delà de la fin ne doit pas retarder la fin de la vidéo. */
    override fun isEnded(): Boolean = true

    private fun shifted(positionUs: Long): Long = positionUs - offsetMs() * MICROS_PER_MILLI

    private companion object {
        const val MICROS_PER_MILLI = 1_000L
    }
}
