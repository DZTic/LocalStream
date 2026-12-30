package com.localstream.app.ui.library

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbAuthException
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.VideoFilterSorter
import com.localstream.app.domain.VideoUiSelectors
import com.localstream.app.domain.model.FilterSortOptions
import com.localstream.app.domain.model.MetadataError
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.ResolutionFilter
import com.localstream.app.domain.model.SortBy
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoDisplayData
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.domain.model.VisibilityRules
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.HttpException

/**
 * État de la bibliothèque partagé par les écrans Accueil / Recherche / Bibliothèque.
 * [videos] = groupé (séries + sagas) ; [filteredSorted] = après tri/filtres
 * (VideoFilterSorter, Phase 2) ; [displayData] = métadonnées TMDB, visionnage et progression (@Immutable).
 */
@Immutable
data class LibraryUiState(
    val isScanning: Boolean = false,
    /** Scan demandé par l'utilisateur : l'indicateur d'actualisation est affiché. */
    val isRefreshing: Boolean = false,
    val hasScanned: Boolean = false,
    val isFetchingMetadata: Boolean = false,
    val videos: List<VideoItem> = emptyList(),
    val filteredSorted: List<VideoItem> = emptyList(),
    val displayData: VideoDisplayData = VideoDisplayData(),
    val videoDurations: Map<String, Long> = emptyMap(),
    val sortBy: SortBy = SortBy.ALPHA,
    val filterGenre: Int? = null,
    val filterResolution: ResolutionFilter = ResolutionFilter.ALL,
    val searchResults: List<VideoItem> = emptyList(),
    /** null tant que la clé n'a pas été lue (évite d'afficher la bannière TMDB à tort). */
    val hasTmdbKey: Boolean? = null,
    val tmdbBannerDismissed: Boolean = false,
    val metadataError: MetadataError? = null,
) {
    val metadata: Map<String, TmdbMetadata> get() = displayData.metadata
    val watched: Map<String, Boolean> get() = displayData.watched
    val progress: Map<String, Double> get() = displayData.progress

    // Mémoïsation interne : reconstruites uniquement quand l'état change,
    // pas à chaque accès (withDerived y accède plusieurs fois par update).
    private val cachedReleaseDates: Map<String, String> by lazy {
        metadata.mapNotNull { (key, meta) ->
            meta.releaseDate?.takeIf { it.isNotBlank() }?.let { key to it }
        }.toMap()
    }
    private val cachedVideoGenres: Map<String, List<Int>> by lazy {
        metadata.mapValues { it.value.genreIds }
    }

    /** Dates de sortie par clé de lookup (tri par date). */
    val releaseDates: Map<String, String> get() = cachedReleaseDates

    /** Genres TMDB par clé de lookup (filtre par genre). */
    val videoGenres: Map<String, List<Int>> get() = cachedVideoGenres
}

/**
 * ViewModel maître de la bibliothèque (Phase 7) : pilote le scan MediaStore
 * (Phase 3), l'enrichissement TMDB (Phase 5) et observe l'état de visionnage
 * (Phase 4). Partagé entre les écrans via le scope de l'activité.
 */
@Suppress("TooManyFunctions", "LongParameterList")
class LibraryViewModel(
    private val videoRepository: VideoRepository,
    private val watchStateRepository: WatchStateRepository,
    private val tmdbRepository: TmdbRepository,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val metadataChunkSize: Int = DEFAULT_METADATA_CHUNK_SIZE,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    /** Requête de recherche immédiate (champ texte) ; les résultats sont débouncés. */
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private var scanJob: Job? = null
    private var enrichmentJob: Job? = null

    init {
        require(metadataChunkSize > 0)
        observeWatchState()
        observePreferences()
        observeVideoVisibility()
        observeTmdbKey()
        observeMetadataLanguage()
        observeSearchQuery()
        observeMatchCorrections()
    }

    // -------- Pipeline scan + métadonnées --------

    /** Lance le scan si nécessaire (ou forcé par l'utilisateur). */
    fun refreshLibrary(forceRefresh: Boolean = false) {
        if (scanJob?.isActive == true) return
        if (!forceRefresh && _uiState.value.hasScanned && _uiState.value.videos.isNotEmpty()) {
            return
        }
        // L'enrichissement en cours porte sur l'ancien catalogue : il reprendra après le scan.
        enrichmentJob?.cancel()
        scanJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true) }
            try {
                val rules = currentVisibilityRules()
                // Lecture chiffrée (Keystore, ~65 ms au premier accès) en parallèle du scan :
                // la clé ne sert qu'après la publication du catalogue.
                val hasKeyDeferred = async(ioDispatcher) { settingsRepository.getTmdbApiKey().isNotBlank() }
                // Avant le scan : les sagas et affiches déjà connues sont dans le premier affichage.
                val cached = loadCachedMetadata()
                if (cached.isNotEmpty()) {
                    withContext(computationDispatcher) { _uiState.update { it.withMetadataUpdate(cached) } }
                }

                val grouped = withContext(ioDispatcher) {
                    videoRepository.scanAndLoad(
                        // Connues dès le deuxième scan : les sagas affichées restent groupées.
                        movieCollections = movieCollections(),
                        releaseDates = _uiState.value.releaseDates,
                        rules = rules,
                        forceRefresh = forceRefresh,
                        onInitialContent = ::publishScanPreview,
                    ).also { watchStateRepository.adoptLegacyNames(videoRepository.getRawVideos()) }
                }
                publishVideos(grouped)

                val hasKey = hasKeyDeferred.await()
                _uiState.update { it.copy(hasTmdbKey = hasKey) }

                if (hasKey) startEnrichment()
            } finally {
                _uiState.update { it.copy(isScanning = false, isRefreshing = false, hasScanned = true) }
            }
        }
    }

    /** Actualisation demandée par l'utilisateur (geste ou bouton). */
    fun onUserRefresh() {
        _uiState.update { it.copy(isRefreshing = true) }
        refreshLibrary(forceRefresh = true)
    }

    /** Au retour dans l'app : relance le scan seulement si des vidéos ont changé sur l'appareil. */
    fun refreshIfChanged() {
        if (!_uiState.value.hasScanned || scanJob?.isActive == true) return
        viewModelScope.launch {
            if (withContext(ioDispatcher) { videoRepository.hasLibraryChanged() }) refreshLibrary(forceRefresh = true)
        }
    }

    /** Récupère les métadonnées manquantes, sans nouveau scan. Remplace la récupération en cours. */
    private fun startEnrichment() {
        val previous = enrichmentJob
        enrichmentJob = viewModelScope.launch {
            previous?.cancelAndJoin()
            _uiState.update { it.copy(isFetchingMetadata = true, metadataError = null) }
            try {
                enrichAndRegroup()
            } finally {
                _uiState.update { it.copy(isFetchingMetadata = false) }
            }
        }
    }

    fun retryMetadata() = startEnrichment()

    fun dismissMetadataError() {
        _uiState.update { it.copy(metadataError = null) }
    }

    private suspend fun publishVideos(grouped: List<VideoItem>) {
        val durations = videoRepository.getRawVideos().associate { it.name to it.duration }
        withContext(computationDispatcher) {
            _uiState.update {
                it.copy(videos = grouped, videoDurations = durations).withDerived()
            }
        }
    }

    /** Called on the scan's IO worker; never sorts or groups on the main thread. */
    private fun publishScanPreview(grouped: List<VideoItem>, raw: List<VideoItem>) {
        val durations = raw.associate { it.name to it.duration }
        _uiState.update {
            it.copy(videos = grouped, videoDurations = durations).withDerived()
        }
    }

    private suspend fun loadCachedMetadata(): Map<String, TmdbMetadata> =
        withContext(ioDispatcher) {
            tmdbRepository.getAllCachedMetadata()
        }

    /**
     * Enrichit via le réseau, en regroupant les films en sagas au fur et à mesure, puis met à jour
     * ce qui est déjà affiché mais trop ancien ou incomplet.
     */
    private suspend fun enrichAndRegroup() {
        regroupIfChanged()
        fetchMetadataIntoState(withoutMetadata(videoRepository.getGroupedVideos()))
        // Les sagas formées entre-temps ont leur propre affiche.
        regroupIfChanged()
        fetchMetadataIntoState(withoutMetadata(videoRepository.getGroupedVideos()))

        val videos = videoRepository.getGroupedVideos()
        fetchMetadataIntoState(withContext(ioDispatcher) { tmdbRepository.findExpired(videos) }, isUpdate = true)
        withContext(ioDispatcher) {
            videos.filter { it.isTvSeries }.forEach { tmdbRepository.fetchMissingEpisodes(it) }
        }
    }

    private suspend fun regroupIfChanged() {
        if (movieCollections().isEmpty()) return
        val regrouped = regroupWithCurrentRules()
        if (regrouped.map { it.name } != _uiState.value.videos.map { it.name }) publishVideos(regrouped)
    }

    private fun withoutMetadata(videos: List<VideoItem>): List<VideoItem> {
        val currentMeta = _uiState.value.metadata
        return videos.filter { VideoUiSelectors.metadataKey(it) !in currentMeta }
    }

    private fun movieCollections(): Map<String, MovieCollection> =
        _uiState.value.metadata.values
            .filter { it.collectionId != null && !it.collectionName.isNullOrBlank() }
            .associate {
                it.queryKey to MovieCollection(
                    id = it.collectionId.toString(),
                    name = it.collectionName.orEmpty(),
                )
            }

    /** Relit les choix de l'utilisateur : ils ont pu changer pendant l'enrichissement réseau. */
    private suspend fun regroupWithCurrentRules(): List<VideoItem> {
        val rules = currentVisibilityRules()
        return withContext(ioDispatcher) {
            videoRepository.regroup(
                movieCollections = movieCollections(),
                releaseDates = _uiState.value.releaseDates,
                rules = rules,
            )
        }
    }

    private suspend fun currentVisibilityRules() = VisibilityRules(
        included = settingsRepository.whitelistedVideos.firstOrNull().orEmpty(),
        hidden = settingsRepository.hiddenVideos.firstOrNull().orEmpty(),
    )

    /**
     * Récupère les métadonnées par paquets en tâche de fond et débounce/accumule
     * les émissions d'état pour éviter de reconstruire l'arbre UI et d'inonder
     * le thread principal pendant le scroll initial.
     * [isUpdate] : les vidéos ont déjà des métadonnées, un échec n'est donc pas signalé.
     */
    private suspend fun fetchMetadataIntoState(videos: List<VideoItem>, isUpdate: Boolean = false) {
        if (videos.isEmpty()) return

        coroutineScope {
            val results = Channel<TmdbMetadata>(metadataChunkSize)
            val remaining = ConcurrentLinkedQueue(videos.distinctBy(VideoUiSelectors::metadataKey))
            launch {
                try {
                    coroutineScope {
                        repeat(metadataChunkSize) {
                            launch {
                                while (true) {
                                    val video = remaining.poll() ?: break
                                    val result = withContext(ioDispatcher) {
                                        tmdbRepository.fetchMetadataForVideo(video, forceRefresh = isUpdate)
                                    }
                                    result.onSuccess { results.send(it) }
                                    result.onFailure { if (isFatalFailure(it, isUpdate)) remaining.clear() }
                                }
                            }
                        }
                    }
                } finally {
                    results.close()
                }
            }
            while (true) {
                val first = results.receiveCatching().getOrNull() ?: break
                val additionsToEmit = mutableMapOf(first.queryKey to first)
                // A fixed window also flushes while another request is stalled.
                withTimeoutOrNull(METADATA_EMIT_DEBOUNCE_MS) {
                    for (metadata in results) {
                        additionsToEmit[metadata.queryKey] = metadata
                    }
                }
                withContext(computationDispatcher) {
                    _uiState.update { it.withMetadataUpdate(additionsToEmit) }
                }
                if (additionsToEmit.values.any { it.collectionId != null }) regroupIfChanged()
            }
        }
    }

    private fun Throwable.toMetadataError(): MetadataError? = when (this) {
        is TmdbAuthException -> MetadataError.INVALID_KEY
        is IOException, is HttpException -> MetadataError.UNREACHABLE
        else -> null // Titre inconnu de TMDB : rien à signaler.
    }

    /** Signale l'échec ; true si les requêtes suivantes échoueraient aussi (clé refusée, téléphone hors ligne). */
    private fun isFatalFailure(cause: Throwable, isUpdate: Boolean): Boolean {
        val error = cause.toMetadataError()
        if (error != null && !isUpdate) reportMetadataError(error)
        return error == MetadataError.INVALID_KEY || cause is UnknownHostException || cause is ConnectException
    }

    private fun reportMetadataError(error: MetadataError) {
        _uiState.update {
            if (it.metadataError == MetadataError.INVALID_KEY) it else it.copy(metadataError = error)
        }
    }

    // -------- Observation des états persistés --------

    private fun observeWatchState() {
        viewModelScope.launch(computationDispatcher) {
            combine(
                watchStateRepository.watchedItems,
                watchStateRepository.activePlaybackStates,
            ) { watched, progress -> watched to progress }
                .flowOn(computationDispatcher)
                .collect { (watched, progress) ->
                    _uiState.update { previous ->
                        val next = previous.copy(
                            displayData = previous.displayData.copy(watched = watched, progress = progress),
                        )
                        if (next.needsWatchStateResort(previous)) {
                            next.withDerived()
                        } else {
                            // Seule la progression a changé : le tri/filtrage n'en dépend pas.
                            next
                        }
                    }
                }
        }
    }

    /** True si le tri/filtrage doit être recalculé après un changement d'état de visionnage. */
    private fun LibraryUiState.needsWatchStateResort(previous: LibraryUiState): Boolean =
        sortBy != previous.sortBy ||
            filterGenre != previous.filterGenre ||
            filterResolution != previous.filterResolution ||
            watched != previous.watched

    private fun observePreferences() {
        viewModelScope.launch {
            settingsRepository.tmdbBannerDismissed.collect { dismissed ->
                _uiState.update { it.copy(tmdbBannerDismissed = dismissed) }
            }
        }
    }

    /** Applique immédiatement une vidéo masquée ou réaffichée depuis les Paramètres, sans nouveau scan. */
    private fun observeVideoVisibility() {
        viewModelScope.launch {
            combine(settingsRepository.whitelistedVideos, settingsRepository.hiddenVideos, ::VisibilityRules)
                .distinctUntilChanged()
                .drop(1)
                .collectLatest {
                    if (videoRepository.getRawVideos().isEmpty()) return@collectLatest
                    val regrouped = regroupWithCurrentRules()
                    publishVideos(regrouped)
                    if (_uiState.value.hasTmdbKey == true) fetchMetadataIntoState(withoutMetadata(regrouped))
                }
        }
    }

    /** Un film corrigé depuis sa fiche peut changer d'affiche, mais aussi de saga. */
    private fun observeMatchCorrections() {
        viewModelScope.launch {
            tmdbRepository.matchCorrections.collect { metadata ->
                withContext(computationDispatcher) {
                    _uiState.update { it.withMetadataUpdate(mapOf(metadata.queryKey to metadata)) }
                }
                if (videoRepository.getRawVideos().isNotEmpty()) publishVideos(regroupWithCurrentRules())
            }
        }
    }

    /** Une clé ajoutée ou modifiée dans les Paramètres prend effet tout de suite, sans nouveau scan. */
    private fun observeTmdbKey() {
        viewModelScope.launch {
            settingsRepository.tmdbApiKeyChanges.collectLatest { key ->
                _uiState.update { it.copy(hasTmdbKey = key.isNotBlank(), metadataError = null) }
                // La clé est enregistrée à chaque caractère : on attend la fin de la saisie.
                delay(TMDB_KEY_SETTLE_MS)
                scanJob?.join()
                _uiState.update { it.copy(hasTmdbKey = key.isNotBlank()) }
                if (key.isBlank()) enrichmentJob?.cancel() else startEnrichment()
            }
        }
    }

    /** Affiches et résumés sont redemandés dans la langue choisie ; les anciens restent visibles en attendant. */
    private fun observeMetadataLanguage() {
        viewModelScope.launch {
            settingsRepository.metadataLanguage.distinctUntilChanged().drop(1).collectLatest {
                scanJob?.join()
                if (_uiState.value.hasTmdbKey == true) startEnrichment()
            }
        }
    }

    /** Résultats de recherche débouncés (250 ms comme le web), sur toute la bibliothèque. */
    @OptIn(FlowPreview::class)
    private fun observeSearchQuery() {
        viewModelScope.launch(computationDispatcher) {
            _searchQuery.debounce(SEARCH_DEBOUNCE_MS)
                .flowOn(computationDispatcher)
                .collectLatest { query ->
                    _uiState.update {
                        it.copy(searchResults = VideoUiSelectors.filterByQuery(it.videos, query, it.metadata))
                    }
                }
        }
    }

    // -------- Actions utilisateur --------

    fun onSearchChange(query: String) {
        _searchQuery.value = query
    }

    fun setSortBy(sortBy: SortBy) {
        viewModelScope.launch(computationDispatcher) {
            _uiState.update { it.copy(sortBy = sortBy).withDerived() }
        }
    }

    fun setFilterGenre(genreId: Int?) {
        viewModelScope.launch(computationDispatcher) {
            _uiState.update { it.copy(filterGenre = genreId).withDerived() }
        }
    }

    fun setFilterResolution(resolution: ResolutionFilter) {
        viewModelScope.launch(computationDispatcher) {
            _uiState.update { it.copy(filterResolution = resolution).withDerived() }
        }
    }

    /** Clic sur le logo : retour à l'état d'accueil (filtres et recherche réinitialisés). */
    fun resetFilters() {
        _searchQuery.value = ""
        viewModelScope.launch(computationDispatcher) {
            _uiState.update {
                it.copy(
                    sortBy = SortBy.ALPHA,
                    filterGenre = null,
                    filterResolution = ResolutionFilter.ALL,
                    searchResults = emptyList(),
                ).withDerived()
            }
        }
    }

    fun resetProgress(videoName: String) {
        viewModelScope.launch {
            val group = _uiState.value.videos.find {
                it.isSeriesGroup && (it.name == videoName || it.seriesName == videoName)
            }
            watchStateRepository.clearProgress(group?.episodes.orEmpty().map { it.name } + videoName)
        }
    }

    fun dismissTmdbBanner() {
        viewModelScope.launch { settingsRepository.dismissTmdbBanner() }
    }

    // -------- Dérivation filtre/tri --------

    /**
     * Dérive la liste filtrée/triée et les résultats de recherche (CPU-bound, exécuté sur [computationDispatcher]).
     */
    private fun LibraryUiState.withDerived(): LibraryUiState {
        val filtered = VideoFilterSorter.filterAndSortVideos(
            videos,
            FilterSortOptions(
                sortBy = sortBy,
                filterGenre = filterGenre,
                filterResolution = filterResolution,
                releaseDates = releaseDates,
                videoGenres = videoGenres,
                videoDurations = videoDurations,
                watchedVideos = watched,
            ),
        )
        return copy(
            filteredSorted = filtered,
            searchResults = VideoUiSelectors.filterByQuery(videos, _searchQuery.value, metadata),
        )
    }

    /**
     * Met à jour les métadonnées sans ré-exécuter filterAndSort si le tri et les filtres
     * actifs ne dépendent pas des métadonnées (évite 20 tris complets lors du streaming TMDB).
     */
    private fun LibraryUiState.withMetadataUpdate(additions: Map<String, TmdbMetadata>): LibraryUiState {
        val newDisplayData = displayData.copy(metadata = displayData.metadata + additions)
        val needsFilterSort = filterGenre != null || sortBy == SortBy.DATE
        val newFilteredSorted = if (needsFilterSort) {
            val newReleaseDates = newDisplayData.metadata.mapNotNull { (key, meta) ->
                meta.releaseDate?.takeIf { it.isNotBlank() }?.let { key to it }
            }.toMap()
            val newVideoGenres = newDisplayData.metadata.mapValues { it.value.genreIds }
            VideoFilterSorter.filterAndSortVideos(
                videos,
                FilterSortOptions(
                    sortBy = sortBy,
                    filterGenre = filterGenre,
                    filterResolution = filterResolution,
                    releaseDates = newReleaseDates,
                    videoGenres = newVideoGenres,
                    videoDurations = videoDurations,
                    watchedVideos = watched,
                ),
            )
        } else {
            filteredSorted
        }
        return copy(
            displayData = newDisplayData,
            filteredSorted = newFilteredSorted,
            searchResults = VideoUiSelectors.filterByQuery(videos, _searchQuery.value, newDisplayData.metadata),
        )
    }

    companion object {
        const val DEFAULT_METADATA_CHUNK_SIZE = 8
        const val METADATA_EMIT_DEBOUNCE_MS = 300L
        private const val SEARCH_DEBOUNCE_MS = 250L
        private const val TMDB_KEY_SETTLE_MS = 1_000L

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                LibraryViewModel(
                    videoRepository = container.videoRepository,
                    watchStateRepository = container.watchStateRepository,
                    tmdbRepository = container.tmdbRepository,
                    settingsRepository = container.settingsRepository,
                )
            }
        }
    }
}
