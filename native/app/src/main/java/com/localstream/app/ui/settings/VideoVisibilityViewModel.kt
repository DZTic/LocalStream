package com.localstream.app.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.Formatters
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ManagedVideo(
    val name: String,
    val path: String,
    val folder: String,
    val durationSec: Long,
    /** true si le filtre automatique la considère comme personnelle. */
    val isAutoHidden: Boolean,
)

@Immutable
data class VideoVisibilityUiState(
    val shown: List<ManagedVideo> = emptyList(),
    val hidden: List<ManagedVideo> = emptyList(),
)

/** Paramètres > Bibliothèque : masquer ou réafficher une vidéo trouvée sur le téléphone. */
class VideoVisibilityViewModel(
    private val container: AppContainer,
    computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val uiState: StateFlow<VideoVisibilityUiState> = combine(
        container.videoRepository.observeVideos,
        container.settingsRepository.whitelistedVideos,
        container.settingsRepository.hiddenVideos,
    ) { _, included, hidden ->
        val (shownVideos, hiddenVideos) = container.videoRepository.getRawVideos()
            .map(::toManagedVideo)
            .distinctBy { it.path }
            // Les plus courtes d'abord : ce sont les intrus les plus probables.
            .sortedWith(compareBy({ it.durationSec }, { it.name.lowercase() }))
            .partition { it.name !in hidden && (!it.isAutoHidden || it.name in included) }
        VideoVisibilityUiState(shown = shownVideos, hidden = hiddenVideos)
    }.flowOn(computationDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VideoVisibilityUiState(),
    )

    fun setVisible(video: ManagedVideo, isVisible: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setVideoVisible(video.name, isVisible, video.isAutoHidden)
        }
    }

    private fun toManagedVideo(video: VideoItem) = ManagedVideo(
        name = video.name,
        path = video.path.ifEmpty { video.url },
        folder = VideoNameParser.parentFolder(video.path).substringAfterLast('/'),
        durationSec = video.duration,
        isAutoHidden = Formatters.isPersonalVideo(video.fileName, video.path, video.duration),
    )

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { VideoVisibilityViewModel(container) }
        }
    }
}
