package com.localstream.app.ui.player

import androidx.media3.common.PlaybackException
import com.localstream.app.R
import com.localstream.app.domain.model.TrackChoice
import com.localstream.app.ui.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackPreferencesTest {
    private val french = SubtitleTrackUiState("fr", "Français", language = "fr")
    private val english = SubtitleTrackUiState("en", "Anglais", language = "en")
    private val forced = SubtitleTrackUiState("forced", "Français forcé", language = "fr", isForced = true)
    private val tracks = listOf(english, forced, french)

    @Test
    fun `the chosen audio language wins over the default track`() {
        val original = AudioTrackUiState("a", "Anglais", language = "en", isSelected = true)
        val dubbed = AudioTrackUiState("b", "Français", language = "fr")
        val list = listOf(original, dubbed)

        assertEquals(original, preferredAudioTrack(list, TrackChoice()))
        assertEquals(dubbed, preferredAudioTrack(list, TrackChoice(audioLanguage = "fr")))
        assertEquals(original, preferredAudioTrack(list, TrackChoice(audioLanguage = "de")))
        val undecodable = listOf(original, dubbed.copy(isSupported = false))
        assertEquals(original, preferredAudioTrack(undecodable, TrackChoice(audioLanguage = "fr")))
    }

    @Test
    fun `forced subtitles follow the audio language unless refused`() {
        assertEquals(french, preferredSubtitleTrack(tracks, TrackChoice(subtitleLanguage = "fr"), "en"))
        assertEquals(forced, preferredSubtitleTrack(tracks, TrackChoice(), "fr"))
        assertNull(preferredSubtitleTrack(tracks, TrackChoice(), "en"))
        assertEquals(forced, preferredSubtitleTrack(tracks, TrackChoice(subtitleLanguage = TrackChoice.SUBTITLES_OFF), "fr"))
        assertNull(preferredSubtitleTrack(tracks, TrackChoice(subtitleLanguage = TrackChoice.SUBTITLES_NEVER), "fr"))
    }

    @Test
    fun `errors are explained in plain words`() {
        assertEquals(
            PlayerViewModel.MISSING_FILE_MESSAGE,
            playbackErrorMessage(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND),
        )
        assertEquals(
            uiText(R.string.error_decoding),
            playbackErrorMessage(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
        )
        assertEquals(
            uiText(R.string.error_connection),
            playbackErrorMessage(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
    }
}
