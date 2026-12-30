package com.localstream.app.ui.playlists

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.localstream.app.R
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.model.PlaylistInfo
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoDisplayData
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.UiText
import com.localstream.app.ui.components.UndoableAction
import com.localstream.app.ui.uiText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class PlaylistEntry(
    /** Nom enregistré dans la liste. */
    val name: String,
    val video: VideoItem,
    /** False si le fichier n'est plus sur l'appareil. */
    val isAvailable: Boolean,
)

@Immutable
data class PlaylistsUiState(
    val playlists: List<PlaylistInfo> = emptyList(),
    val selectedPlaylist: PlaylistInfo? = null,
    val entries: List<PlaylistEntry> = emptyList(),
    val displayData: VideoDisplayData = VideoDisplayData(),
) {
    /** Vidéos à enchaîner, séries et sagas détaillées, à partir de la première non vue. */
    val playQueue: List<String>
        get() {
            val names = entries.filter { it.isAvailable }
                .flatMap { entry -> entry.video.episodes?.takeIf { it.isNotEmpty() } ?: listOf(entry.video) }
                .map { it.name }
                .distinct()
            return names.dropWhile { displayData.watched[it] == true }.ifEmpty { names }
        }
}

class PlaylistsViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val selectedPlaylistIdFlow = MutableStateFlow<String?>(null)
    private val undoChannel = Channel<UndoableAction>(Channel.CONFLATED)

    /** Suppressions que l'utilisateur peut encore annuler. */
    val undoableActions: Flow<UndoableAction> = undoChannel.receiveAsFlow()

    private val displayData: Flow<VideoDisplayData> = combine(
        container.tmdbRepository.observeAllMetadata,
        container.watchStateRepository.watchedItems,
        container.watchStateRepository.activePlaybackStates,
    ) { metadata: Map<String, TmdbMetadata>, watched, progress -> VideoDisplayData(metadata, watched, progress) }

    val uiState: StateFlow<PlaylistsUiState> = combine(
        container.playlistRepository.observePlaylists,
        selectedPlaylistIdFlow,
        container.videoRepository.observeVideos,
        displayData,
    ) { playlists, selectedId, videos, display ->
        val selected = playlists.find { it.id == selectedId }
        PlaylistsUiState(
            playlists = playlists,
            selectedPlaylist = selected,
            entries = selected?.let { entriesOf(it, videos) }.orEmpty(),
            displayData = display,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PlaylistsUiState(),
    )

    /** Un film ajouté avant d'être regroupé dans une saga n'est plus que dans le scan brut. */
    private fun entriesOf(playlist: PlaylistInfo, videos: List<VideoItem>): List<PlaylistEntry> {
        val byName = container.videoRepository.getRawVideos().associateBy { it.name } + videos.associateBy { it.name }
        return playlist.videoNames.map { name ->
            val video = byName[name]
            PlaylistEntry(
                name = name,
                video = video ?: VideoItem(name = name, cleanTitle = TitleCleaner.getCleanTitle(name)),
                isAvailable = video != null,
            )
        }
    }

    fun selectPlaylist(playlistId: String?) {
        selectedPlaylistIdFlow.value = playlistId
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val created = container.playlistRepository.createPlaylist(name.trim())
            selectedPlaylistIdFlow.value = created.id
        }
    }

    fun deletePlaylist(playlist: PlaylistInfo) {
        changeWithUndo(playlist.id, uiText(R.string.playlist_deleted, playlist.name)) {
            container.playlistRepository.deletePlaylist(playlist.id)
            if (selectedPlaylistIdFlow.value == playlist.id) selectedPlaylistIdFlow.value = null
        }
    }

    fun removeFromPlaylist(playlistId: String, videoName: String) {
        changeWithUndo(playlistId, uiText(R.string.playlist_removed)) {
            container.playlistRepository.removeFromPlaylist(playlistId, videoName)
        }
    }

    fun moveInPlaylist(playlistId: String, videoName: String, toIndex: Int) {
        viewModelScope.launch { container.playlistRepository.moveInPlaylist(playlistId, videoName, toIndex) }
    }

    private fun changeWithUndo(playlistId: String, message: UiText, change: suspend () -> Unit) {
        viewModelScope.launch {
            val snapshot = container.playlistRepository.snapshot(playlistId) ?: return@launch
            change()
            undoChannel.send(
                UndoableAction(message) {
                    viewModelScope.launch { container.playlistRepository.restore(snapshot) }
                },
            )
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PlaylistsViewModel(container) as T
                }
            }
    }
}
