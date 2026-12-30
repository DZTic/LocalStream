package com.localstream.app.ui.details

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.localstream.app.R
import com.localstream.app.data.ServiceException
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.UiText
import com.localstream.app.ui.uiText
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class MatchCorrectionUiState(
    val query: String = "",
    val isLoading: Boolean = false,
    /** Null tant qu'aucune recherche n'a abouti. */
    val results: List<TmdbMetadata>? = null,
    val error: UiText? = null,
)

/** « Corriger la correspondance » : recherche TMDB manuelle et choix du bon résultat. */
class MatchCorrectionViewModel(private val tmdbRepository: TmdbRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(MatchCorrectionUiState())
    val uiState: StateFlow<MatchCorrectionUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    fun start(title: String) {
        searchJob?.cancel()
        _uiState.value = MatchCorrectionUiState(query = title)
        search()
    }

    fun onQueryChange(query: String) = _uiState.update { it.copy(query = query) }

    fun search() {
        val query = _uiState.value.query.trim()
        if (query.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val result = tmdbRepository.searchMatches(query)
            _uiState.update {
                it.copy(isLoading = false, results = result.getOrNull(), error = result.exceptionOrNull()?.toMessage())
            }
        }
    }

    fun choose(video: VideoItem, match: TmdbMetadata, onDone: () -> Unit) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val result = tmdbRepository.correctMatch(video, match)
            _uiState.update { it.copy(isLoading = false, error = result.exceptionOrNull()?.toMessage()) }
            if (result.isSuccess) onDone()
        }
    }

    private fun Throwable.toMessage(): UiText = when (this) {
        is ServiceException -> uiText(R.string.error_check_tmdb_key)
        else -> uiText(R.string.error_tmdb_unreachable)
    }

    companion object {
        fun factory(tmdbRepository: TmdbRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { MatchCorrectionViewModel(tmdbRepository) }
        }
    }
}
