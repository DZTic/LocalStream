package com.localstream.app.ui.player

import androidx.media3.exoplayer.Renderer
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleOffsetRendererTest {

    private var offsetMs = 0L
    private val positions = mutableListOf<Long>()
    private val textRenderer = Proxy.newProxyInstance(
        javaClass.classLoader,
        arrayOf(Renderer::class.java),
    ) { _, method, args ->
        if (method.name == "render" || method.name == "resetPosition") positions += args[0] as Long
        if (method.returnType == Boolean::class.javaPrimitiveType) false else null
    } as Renderer
    private val renderer = SubtitleOffsetRenderer(textRenderer) { offsetMs }

    @Test
    fun `a positive offset shows subtitles later, a negative one earlier`() {
        renderer.render(10_000_000L, 0L)
        offsetMs = 1_000L
        renderer.render(10_000_000L, 0L)
        renderer.resetPosition(20_000_000L)
        offsetMs = -500L
        renderer.render(10_000_000L, 0L)

        // Une réplique prévue à 9 s est lue quand la vidéo est à 10 s : elle a 1 s de retard.
        assertEquals(listOf(10_000_000L, 9_000_000L, 19_000_000L, 10_500_000L), positions)
    }

    @Test
    fun `delayed subtitles do not hold back the end of the video`() {
        assertTrue(renderer.isEnded)
    }
}
