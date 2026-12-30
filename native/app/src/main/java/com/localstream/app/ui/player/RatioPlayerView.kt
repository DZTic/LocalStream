package com.localstream.app.ui.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Vue du lecteur qui peut imposer ses proportions à l'image, pour une vidéo mal encodée. */
@UnstableApi
class RatioPlayerView(context: Context) : PlayerView(context) {

    private var contentFrame: AspectRatioFrameLayout? = null
    private var videoRatio = 0f
    private var forcedRatio: Float? = null

    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        this.contentFrame = contentFrame
        videoRatio = aspectRatio
        updateFrame()
    }

    fun applyAspectRatio(mode: AspectRatioMode, isInPictureInPicture: Boolean) {
        resizeMode = when (mode) {
            AspectRatioMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectRatioMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        // La fenêtre flottante a déjà les proportions de la vidéo.
        forcedRatio = mode.ratio.takeUnless { isInPictureInPicture }
        updateFrame()
    }

    private fun updateFrame() {
        contentFrame?.setAspectRatio(forcedRatio ?: videoRatio)
    }
}
