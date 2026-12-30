package com.localstream.app.data.repository

import com.localstream.app.data.ServiceError
import com.localstream.app.data.ServiceException
import com.localstream.app.data.db.dao.TmdbMetadataDao
import com.localstream.app.data.db.entity.TmdbMetadataEntity
import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResultDto
import com.localstream.app.domain.PlaybackResolver
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.model.TmdbEpisode
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoItem
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import retrofit2.HttpException

import com.localstream.app.data.remote.tmdb.TmdbAuthInterceptor

class TmdbAuthException : ServiceException(ServiceError.TMDB_KEY_INVALID)

@Suppress(
    "TooManyFunctions",
    "LargeClass",
    "LongMethod",
    "CyclomaticComplexMethod",
    "TooGenericExceptionCaught",
    "SwallowedException",
    "ReturnCount",
    "NestedBlockDepth",
    "LongParameterList",
)
open class TmdbRepository(
    private val tmdbApi: TmdbApi,
    private val tmdbMetadataDao: TmdbMetadataDao,
    private val settingsRepository: SettingsRepository,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    maxConcurrentRequests: Int = DEFAULT_CONCURRENCY,
    private val episodeScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val languageProvider: suspend () -> String = { TmdbApi.DEFAULT_LANGUAGE },
) {

    private val semaphore = Semaphore(maxConcurrentRequests)
    private val activeRequests = AtomicInteger(0)
    private val peakConcurrentRequests = AtomicInteger(0)

    // Cache mémoire thread-safe persistant jusqu'à la fermeture du processus applicatif
    private val metadataMemoryCache = ConcurrentHashMap<String, TmdbMetadata>()
    private val episodeMemoryCache = ConcurrentHashMap<String, TmdbEpisode>()

    /** Date d'obtention, pour savoir quoi rafraîchir. */
    private val fetchedAtByKey = ConcurrentHashMap<String, Long>()
    private val notFoundAtByKey = ConcurrentHashMap<String, Long>()
    @Volatile
    private var isCachePrewarmed = false
    private val prewarmMutex = Mutex()
    private val _metadataFlow = MutableStateFlow<Map<String, TmdbMetadata>>(emptyMap())
    private val episodeJobs = SupervisorJob(episodeScope.coroutineContext[kotlinx.coroutines.Job])
    private val pendingSeries: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val _episodeCacheVersion = MutableStateFlow(0L)
    val episodeCacheVersion = _episodeCacheVersion.asStateFlow()

    private val _matchCorrections = MutableSharedFlow<TmdbMetadata>(extraBufferCapacity = 8)

    /** Correspondances que l'utilisateur vient de corriger. */
    val matchCorrections: SharedFlow<TmdbMetadata> = _matchCorrections.asSharedFlow()

    val currentActiveRequests: Int get() = activeRequests.get()
    val maxObservedConcurrentRequests: Int get() = peakConcurrentRequests.get()

    fun resetMetrics() {
        activeRequests.set(0)
        peakConcurrentRequests.set(0)
    }

    /**
     * Préchauffe uniquement les métadonnées principales et leurs marqueurs d’absence.
     * Les épisodes restent dans Room jusqu’à leur consultation individuelle ou par série.
     */
    suspend fun prewarmCache() {
        if (isCachePrewarmed) return
        prewarmMutex.withLock {
            if (isCachePrewarmed) return
            val entities = try {
                tmdbMetadataDao.getMainMetadata()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return
            }
            for (entity in entities) {
                populateEntityInMemory(entity)
            }
            isCachePrewarmed = true
            _metadataFlow.value = metadataMemoryCache.toMap()
        }
    }

    private fun populateEntityInMemory(entity: TmdbMetadataEntity) {
        if (entity.json == NOT_FOUND_JSON) {
            notFoundAtByKey[entity.queryKey] = entity.fetchedAt
            return
        }
        try {
            val meta = json.decodeFromString<TmdbMetadata>(entity.json)
            metadataMemoryCache[entity.queryKey] = meta
            fetchedAtByKey[entity.queryKey] = entity.fetchedAt
        } catch (_: Exception) {
        }
    }

    private fun putMetadataInCache(key: String, metadata: TmdbMetadata, fetchedAt: Long) {
        notFoundAtByKey.remove(key)
        fetchedAtByKey[key] = fetchedAt
        metadataMemoryCache[key] = metadata
        _metadataFlow.value = metadataMemoryCache.toMap()
    }

    /**
     * Retourne l'ensemble des métadonnées TMDB actuellement en cache mémoire (ou préchauffées).
     */
    suspend fun getAllCachedMetadata(): Map<String, TmdbMetadata> {
        prewarmCache()
        return metadataMemoryCache.toMap()
    }

    val observeAllMetadata: Flow<Map<String, TmdbMetadata>> = flow {
        if (!isCachePrewarmed) {
            prewarmCache()
        }
        emitAll(_metadataFlow)
    }

    open suspend fun testApiKey(apiKeyOverride: String? = null): Result<Boolean> {
        val rawCandidate = apiKeyOverride ?: settingsRepository.getTmdbApiKey()
        val apiKey = TmdbAuthInterceptor.cleanKey(rawCandidate)
        if (apiKey.isBlank()) {
            return Result.failure(ServiceException(ServiceError.TMDB_KEY_MISSING))
        }
        return try {
            val response = tmdbApi.validateApiKey(overrideKey = apiKey)
            if (response.isSuccessful) {
                Result.success(true)
            } else if (response.code() == HTTP_UNAUTHORIZED) {
                Result.failure(TmdbAuthException())
            } else {
                Result.failure(HttpException(response))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getCachedMetadata(queryKey: String): TmdbMetadata? {
        metadataMemoryCache[queryKey]?.let { return it }
        if (notFoundAtByKey.containsKey(queryKey)) return null
        val entity = tmdbMetadataDao.getMetadata(queryKey) ?: return null
        if (entity.json == NOT_FOUND_JSON) {
            notFoundAtByKey[queryKey] = entity.fetchedAt
            return null
        }
        return try {
            val meta = json.decodeFromString<TmdbMetadata>(entity.json)
            putMetadataInCache(queryKey, meta, entity.fetchedAt)
            meta
        } catch (e: Exception) {
            null
        }
    }

    suspend fun getCachedEpisode(lookupName: String, season: Int, episode: Int): TmdbEpisode? {
        val epKey = "${lookupName}_s${season}_e${episode}"
        episodeMemoryCache[epKey]?.let { return it }
        if (notFoundAtByKey.containsKey(epKey)) return null
        val entity = tmdbMetadataDao.getMetadata(epKey) ?: return null
        if (entity.json == NOT_FOUND_JSON) {
            notFoundAtByKey[epKey] = entity.fetchedAt
            return null
        }
        return try {
            val ep = json.decodeFromString<TmdbEpisode>(entity.json)
            episodeMemoryCache[epKey] = ep
            ep
        } catch (e: Exception) {
            null
        }
    }

    open suspend fun getCachedEpisodes(lookupName: String, episodes: List<VideoItem>): Map<String, TmdbEpisode> {
        val result = mutableMapOf<String, TmdbEpisode>()
        val missingKeysWithEp = mutableListOf<Pair<String, VideoItem>>()

        episodes.forEachIndexed { index, ep ->
            val s = ep.season ?: 1
            val e = ep.episode ?: (index + 1)
            val epKey = "${lookupName}_s${s}_e${e}"
            val cached = episodeMemoryCache[epKey]
            if (cached != null) {
                result[ep.name] = cached
            } else if (!notFoundAtByKey.containsKey(epKey)) {
                missingKeysWithEp.add(epKey to ep)
            }
        }

        if (missingKeysWithEp.isNotEmpty()) {
            val missingKeys = missingKeysWithEp.map { it.first }
            val entities = tmdbMetadataDao.getMetadataList(missingKeys)
            val entityMap = entities.associateBy { it.queryKey }

            for ((epKey, ep) in missingKeysWithEp) {
                val entity = entityMap[epKey]
                if (entity?.json == NOT_FOUND_JSON) {
                    notFoundAtByKey[epKey] = entity.fetchedAt
                } else if (entity != null) {
                    try {
                        val episode = json.decodeFromString<TmdbEpisode>(entity.json)
                        episodeMemoryCache[epKey] = episode
                        result[ep.name] = episode
                    } catch (_: Exception) {
                    }
                }
            }
        }

        return result
    }

    suspend fun fetchMetadataForVideo(
        video: VideoItem,
        forceRefresh: Boolean = false,
    ): Result<TmdbMetadata> {
        // Une adresse peut contenir un jeton d'accès : elle ne doit pas partir vers TMDB.
        if (PlaybackResolver.isStreamUrl(video.name)) {
            return Result.failure(NoSuchElementException("TMDB: stream URL"))
        }
        val lookupName = lookupName(video)

        val cleanTitle = if (video.isSeriesGroup && !video.seriesName.isNullOrEmpty()) {
            video.seriesName
        } else {
            TitleCleaner.getCleanTitle(video.name)
        }

        if (!forceRefresh) {
            metadataMemoryCache[lookupName]?.let { return Result.success(it) }
            if (isRecentlyNotFound(lookupName)) {
                return Result.failure(NoSuchElementException("TMDB: no result for $cleanTitle"))
            }
        }

        val cachedEntity = tmdbMetadataDao.getMetadata(lookupName)
        val now = System.currentTimeMillis()

        if (!forceRefresh && cachedEntity != null) {
            if (cachedEntity.json == NOT_FOUND_JSON) {
                notFoundAtByKey[lookupName] = cachedEntity.fetchedAt
                if (isRecentlyNotFound(lookupName)) {
                    return Result.failure(NoSuchElementException("TMDB: no result for $cleanTitle"))
                }
            } else if (now - cachedEntity.fetchedAt < TTL_MS) {
                try {
                    val meta = json.decodeFromString<TmdbMetadata>(cachedEntity.json)
                    putMetadataInCache(lookupName, meta, cachedEntity.fetchedAt)
                    return Result.success(meta)
                } catch (e: Exception) {
                    // Ignorer et re-fetch si JSON invalide
                }
            }
        }

        val apiKey = settingsRepository.getTmdbApiKey()
        if (apiKey.isBlank()) {
            return Result.failure(ServiceException(ServiceError.TMDB_KEY_MISSING))
        }

        val language = languageProvider()

        // Cas spécial : groupe saga de films (isSeriesGroup == true && isTvSeries == false)
        if (video.isSeriesGroup && !video.isTvSeries && !video.episodes.isNullOrEmpty()) {
            val firstEpWithCollection = video.episodes.mapNotNull { ep ->
                val meta = getCachedMetadata(ep.name)
                meta?.collectionId
            }.firstOrNull()

            if (firstEpWithCollection != null) {
                try {
                    val colDetails = executeWithRetryAndThrottling {
                        tmdbApi.getCollection(firstEpWithCollection, apiKey, language)
                    }
                    val sagaMetadata = TmdbMetadata(
                        queryKey = lookupName,
                        tmdbId = colDetails.id,
                        title = colDetails.name,
                        overview = colDetails.overview,
                        posterPath = colDetails.posterPath ?: video.episodes.firstOrNull()?.let { ep -> getCachedMetadata(ep.name)?.posterPath },
                        backdropPath = colDetails.backdropPath ?: video.episodes.firstOrNull()?.let { ep -> getCachedMetadata(ep.name)?.backdropPath },
                        genreIds = emptyList(),
                        releaseDate = null,
                        mediaType = "collection",
                        collectionId = colDetails.id,
                        collectionName = colDetails.name,
                    )
                    storeMetadata(sagaMetadata, language)
                    return Result.success(sagaMetadata)
                } catch (_: Exception) {
                }
            }
        }

        return try {
            // Un titre choisi à la main, ou seulement à traduire, n'est pas recherché à nouveau.
            val identified = getCachedMetadata(lookupName)?.takeIf { it.canReload && (it.isManual || it.language != language) }
            val metadata = if (identified != null) {
                withDetails(apiKey, identified, language)
            } else {
                fetchFromRemote(apiKey, lookupName, cleanTitle, video, language)
            }
            storeMetadata(metadata, language)
            if (video.isTvSeries && metadata.tmdbId != null) {
                scheduleEpisodes(apiKey, lookupName, metadata.tmdbId, video, language)
            }
            Result.success(metadata.copy(language = language))
        } catch (e: NoSuchElementException) {
            // Un résultat déjà connu vaut mieux que rien, même si TMDB ne le retrouve plus.
            val known = getCachedMetadata(lookupName)
            if (known != null) storeMetadata(known, known.language) else storeNotFound(lookupName, isEpisode = false)
            Result.failure(e)
        } catch (e: Exception) {
            // En cas d'erreur réseau / HTTP, repli sur le cache expiré si présent
            if (!forceRefresh && cachedEntity != null && cachedEntity.json != NOT_FOUND_JSON) {
                try {
                    val meta = json.decodeFromString<TmdbMetadata>(cachedEntity.json)
                    putMetadataInCache(lookupName, meta, cachedEntity.fetchedAt)
                    return Result.success(meta)
                } catch (_: Exception) {
                }
            }
            Result.failure(e)
        }
    }

    private suspend fun fetchFromRemote(
        apiKey: String,
        lookupName: String,
        cleanTitle: String,
        video: VideoItem,
        language: String,
    ): TmdbMetadata {
        val targetYear = video.year ?: TitleCleaner.extractYear(video.name)

        val searchResponse = executeWithRetryAndThrottling {
            tmdbApi.searchMulti(apiKey, cleanTitle, language)
        }

        val results = searchResponse.results
        if (results.isEmpty()) {
            throw NoSuchElementException("TMDB: no result for $cleanTitle")
        }

        val bestResult = selectBestMatch(results, cleanTitle, video.isTvSeries, targetYear)
            ?: throw NoSuchElementException("TMDB: no valid result for $cleanTitle")

        val metadata = bestResult.toMetadata(lookupName, fallbackTitle = cleanTitle, isTvSeries = video.isTvSeries)
        val isMovieResult = bestResult.mediaType == "movie" || (!video.isTvSeries && !video.isSeriesGroup)
        if (!isMovieResult) return metadata
        return try {
            withDetails(apiKey, metadata.copy(mediaType = "movie"), language).copy(mediaType = metadata.mediaType)
        } catch (_: HttpException) {
            metadata
        } catch (_: IOException) {
            metadata
        }
    }

    private val TmdbMetadata.canReload: Boolean
        get() = tmdbId != null && (mediaType == "movie" || mediaType == "tv")

    /** Complète ou traduit un titre déjà identifié avec sa fiche TMDB. */
    private suspend fun withDetails(apiKey: String, metadata: TmdbMetadata, language: String): TmdbMetadata {
        val id = metadata.tmdbId ?: return metadata
        return when (metadata.mediaType) {
            "movie" -> withMovieDetails(id, apiKey, metadata, language)
            "tv" -> withTvDetails(id, apiKey, metadata, language)
            else -> metadata
        }
    }

    private suspend fun withMovieDetails(
        id: Long,
        apiKey: String,
        metadata: TmdbMetadata,
        language: String,
    ): TmdbMetadata {
        val details = executeWithRetryAndThrottling { tmdbApi.getMovieDetails(id, apiKey, language) }
        return metadata.copy(
            title = details.title ?: metadata.title,
            overview = details.overview ?: metadata.overview,
            posterPath = details.posterPath ?: metadata.posterPath,
            backdropPath = details.backdropPath ?: metadata.backdropPath,
            releaseDate = details.releaseDate ?: metadata.releaseDate,
            collectionId = details.belongsToCollection?.id,
            collectionName = details.belongsToCollection?.let { knownCollectionName(it.id) ?: it.name },
        )
    }

    private suspend fun withTvDetails(
        id: Long,
        apiKey: String,
        metadata: TmdbMetadata,
        language: String,
    ): TmdbMetadata {
        val details = executeWithRetryAndThrottling { tmdbApi.getTvDetails(id, apiKey, language) }
        return metadata.copy(
            title = details.name ?: metadata.title,
            overview = details.overview ?: metadata.overview,
            posterPath = details.posterPath ?: metadata.posterPath,
            backdropPath = details.backdropPath ?: metadata.backdropPath,
            releaseDate = details.firstAirDate ?: metadata.releaseDate,
        )
    }

    /** Le nom d'une saga l'identifie dans les listes et l'historique : il ne change pas avec la langue. */
    private fun knownCollectionName(collectionId: Long): String? =
        metadataMemoryCache.values.find { it.collectionId == collectionId && it.mediaType != "collection" }?.collectionName

    private fun TmdbSearchResultDto.toMetadata(key: String, fallbackTitle: String, isTvSeries: Boolean) = TmdbMetadata(
        queryKey = key,
        tmdbId = id,
        title = title ?: name ?: fallbackTitle,
        overview = overview,
        posterPath = posterPath,
        backdropPath = backdropPath,
        genreIds = genreIds ?: emptyList(),
        releaseDate = releaseDate ?: firstAirDate,
        mediaType = mediaType ?: if (isTvSeries) "tv" else "movie",
    )

    private fun lookupName(video: VideoItem): String =
        video.seriesName?.takeIf { video.isSeriesGroup && it.isNotEmpty() } ?: video.name

    private fun isRecentlyNotFound(key: String): Boolean =
        notFoundAtByKey[key]?.let { System.currentTimeMillis() - it < NOT_FOUND_TTL_MS } == true

    private suspend fun storeMetadata(translated: TmdbMetadata, language: String) {
        val metadata = translated.copy(language = language)
        val now = System.currentTimeMillis()
        tmdbMetadataDao.insertMetadata(
            TmdbMetadataEntity(queryKey = metadata.queryKey, json = json.encodeToString(metadata), fetchedAt = now),
        )
        putMetadataInCache(metadata.queryKey, metadata, now)
    }

    /** Évite de redemander à chaque ouverture ce que TMDB ne connaît pas (encore). */
    private suspend fun storeNotFound(key: String, isEpisode: Boolean) {
        val now = System.currentTimeMillis()
        notFoundAtByKey[key] = now
        episodeMemoryCache.remove(key)
        tmdbMetadataDao.insertMetadata(TmdbMetadataEntity(key, NOT_FOUND_JSON, now, isEpisode))
    }

    // -------- Mise à jour du cache --------

    /** Vidéos dont les métadonnées en cache ont plus de 30 jours ou sont dans une autre langue que celle choisie. */
    suspend fun findExpired(videos: List<VideoItem>): List<VideoItem> {
        prewarmCache()
        val now = System.currentTimeMillis()
        val language = languageProvider()
        return videos.filter { video ->
            val key = lookupName(video)
            val fetchedAt = fetchedAtByKey[key]
            fetchedAt != null && (now - fetchedAt >= TTL_MS || metadataMemoryCache[key]?.language != language)
        }
    }

    /** Récupère en arrière-plan les saisons ajoutées sur l'appareil depuis la première recherche. */
    suspend fun fetchMissingEpisodes(series: VideoItem) {
        val lookupName = lookupName(series)
        val tvId = metadataMemoryCache[lookupName]?.takeIf { it.mediaType == "tv" }?.tmdbId ?: return
        val seasonByKey = episodeSeasons(lookupName, series)
        val oldestMarker = System.currentTimeMillis() - NOT_FOUND_TTL_MS
        val knownKeys = seasonByKey.keys.chunked(MAX_QUERY_KEYS)
            .flatMap { tmdbMetadataDao.getMetadataList(it) }
            .filter { it.json != NOT_FOUND_JSON || it.fetchedAt > oldestMarker }
            .mapTo(HashSet()) { it.queryKey }
        val missingSeasons = seasonByKey.filterKeys { it !in knownKeys }.values.toSet()
        val apiKey = settingsRepository.getTmdbApiKey()
        if (missingSeasons.isNotEmpty() && apiKey.isNotBlank()) {
            scheduleEpisodes(apiKey, lookupName, tvId, series, languageProvider(), missingSeasons)
        }
    }

    /** Clé en cache de chaque épisode présent sur l'appareil, avec sa saison. */
    private fun episodeSeasons(lookupName: String, series: VideoItem): Map<String, Int> =
        series.episodes.orEmpty().withIndex().associate { (index, episode) ->
            val season = episode.season ?: 1
            "${lookupName}_s${season}_e${episode.episode ?: (index + 1)}" to season
        }

    // -------- Correction manuelle --------

    /** Films et séries proposés par TMDB pour [query]. */
    suspend fun searchMatches(query: String): Result<List<TmdbMetadata>> {
        val apiKey = settingsRepository.getTmdbApiKey()
        if (apiKey.isBlank()) return Result.failure(ServiceException(ServiceError.TMDB_KEY_MISSING))
        return try {
            val response = executeWithRetryAndThrottling { tmdbApi.searchMulti(apiKey, query, languageProvider()) }
            Result.success(
                response.results
                    .filter { it.mediaType == "movie" || it.mediaType == "tv" }
                    .map { it.toMetadata(key = "", fallbackTitle = query, isTvSeries = false) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Associe durablement [video] au résultat [match] choisi par l'utilisateur. */
    suspend fun correctMatch(video: VideoItem, match: TmdbMetadata): Result<TmdbMetadata> {
        val lookupName = lookupName(video)
        val apiKey = settingsRepository.getTmdbApiKey()
        return try {
            val language = languageProvider()
            val metadata = withDetails(apiKey, match.copy(queryKey = lookupName, isManual = true), language)
            storeMetadata(metadata, language)
            episodeSeasons(lookupName, video).keys.forEach { key ->
                episodeMemoryCache.remove(key)
                notFoundAtByKey.remove(key)
                tmdbMetadataDao.deleteMetadata(key)
            }
            _episodeCacheVersion.update { it + 1 }
            _matchCorrections.emit(metadata.copy(language = language))
            fetchMissingEpisodes(video)
            Result.success(metadata)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Suppress("LongParameterList")
    private fun scheduleEpisodes(
        apiKey: String,
        lookupName: String,
        tvId: Long,
        video: VideoItem,
        language: String,
        seasons: Set<Int> = episodeSeasons(lookupName, video).values.toSet().ifEmpty { setOf(1) },
    ) {
        if (!pendingSeries.add(lookupName)) return
        episodeScope.launch(episodeJobs) {
            try {
                for (season in seasons) fetchSeason(apiKey, lookupName, tvId, season, episodeSeasons(lookupName, video), language)
            } finally {
                pendingSeries.remove(lookupName)
            }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun fetchSeason(
        apiKey: String,
        lookupName: String,
        tvId: Long,
        seasonNum: Int,
        localEpisodes: Map<String, Int>,
        language: String,
    ) {
        val episodeDtos = try {
            executeWithRetryAndThrottling { tmdbApi.getSeason(tvId, seasonNum, apiKey, language) }.episodes
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            // Saison inconnue de TMDB : inutile de la redemander à chaque ouverture.
            if (e.code() == HTTP_NOT_FOUND) emptyList() else return
        } catch (_: Exception) {
            return
        }
        val now = System.currentTimeMillis()
        val cachedEpisodes = episodeDtos.map { epDto ->
            TmdbEpisode(
                epKey = "${lookupName}_s${epDto.seasonNumber}_e${epDto.episodeNumber}",
                name = epDto.name.orEmpty(),
                overview = epDto.overview.orEmpty(),
                stillPath = epDto.stillPath,
                seasonNumber = epDto.seasonNumber,
                episodeNumber = epDto.episodeNumber,
            )
        }
        val entities = cachedEpisodes.map { episode ->
            TmdbMetadataEntity(
                queryKey = episode.epKey,
                json = json.encodeToString(episode),
                fetchedAt = now,
                isEpisode = true,
            )
        }
        if (entities.isNotEmpty()) tmdbMetadataDao.insertMetadataList(entities)
        cachedEpisodes.forEach { episode ->
            episodeMemoryCache[episode.epKey] = episode
            notFoundAtByKey.remove(episode.epKey)
        }
        val fetchedKeys = cachedEpisodes.mapTo(HashSet()) { it.epKey }
        localEpisodes.filter { (key, season) -> season == seasonNum && key !in fetchedKeys }
            .keys.forEach { storeNotFound(it, isEpisode = true) }
        _episodeCacheVersion.update { it + 1 }
    }

    private fun selectBestMatch(
        results: List<TmdbSearchResultDto>,
        cleanTitle: String,
        isTvSeries: Boolean,
        targetYear: Int? = null,
    ): TmdbSearchResultDto? {
        if (results.isEmpty()) return null
        return results.maxByOrNull { dto ->
            scoreCandidate(dto, cleanTitle, isTvSeries, targetYear)
        }
    }

    @Suppress("MagicNumber")
    private fun scoreCandidate(
        dto: TmdbSearchResultDto,
        cleanTitle: String,
        isTvSeries: Boolean,
        targetYear: Int?,
    ): Int {
        var score = 0
        val cleanLower = cleanTitle.lowercase().trim()
        val candidateTitleRaw = (dto.title ?: dto.name ?: "").lowercase().trim()
        val candidateTitleNormalized = candidateTitleRaw.removePrefix("the ").trim()
        val cleanNormalized = cleanLower.removePrefix("the ").trim()

        val isExactTitle = candidateTitleRaw == cleanLower
        val isNormalizedTitleMatch = candidateTitleNormalized == cleanNormalized

        if (isExactTitle) {
            score += 100
        } else if (isNormalizedTitleMatch) {
            score += 80
        } else if (candidateTitleRaw.contains(cleanLower) || cleanLower.contains(candidateTitleRaw)) {
            score += 40
        }

        val mediaType = dto.mediaType
        if (isTvSeries) {
            if (mediaType == "tv") score += 50
            else if (mediaType == "movie") score -= 30
        } else {
            if (mediaType == "movie") score += 50
            else if (mediaType == "tv") score -= 30
        }

        val candidateYear = extractYearFromDateString(dto.releaseDate ?: dto.firstAirDate)
        if (targetYear != null && candidateYear != null) {
            if (candidateYear == targetYear) {
                score += 150
            } else {
                val yearDiff = kotlin.math.abs(candidateYear - targetYear)
                if (yearDiff == 1) {
                    score += 20
                } else {
                    score -= 80
                }
            }
        }

        if (!dto.posterPath.isNullOrBlank()) {
            score += 10
        }

        return score
    }

    private fun extractYearFromDateString(dateStr: String?): Int? {
        if (dateStr.isNullOrBlank() || dateStr.length < 4) return null
        return dateStr.take(4).toIntOrNull()
    }

    suspend fun fetchAllMetadata(
        videos: List<VideoItem>,
        forceRefresh: Boolean = false,
    ): List<TmdbMetadata> = coroutineScope {
        videos.map { video ->
            async {
                fetchMetadataForVideo(video, forceRefresh).getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    suspend fun clearCache() {
        val jobs = episodeJobs.children.toList()
        episodeJobs.cancelChildren()
        jobs.forEach { it.join() }
        pendingSeries.clear()
        metadataMemoryCache.clear()
        episodeMemoryCache.clear()
        notFoundAtByKey.clear()
        fetchedAtByKey.clear()
        isCachePrewarmed = false
        _metadataFlow.value = emptyMap()
        tmdbMetadataDao.clearAll()
        _episodeCacheVersion.update { it + 1 }
    }

    /** Une requête à la fois par place ; la place est rendue pendant l'attente d'une nouvelle tentative. */
    private suspend fun <T> executeWithRetryAndThrottling(block: suspend () -> T): T {
        var backoffMs = INITIAL_RETRY_DELAY_MS
        repeat(DEFAULT_MAX_RETRIES) {
            try {
                return throttled(block)
            } catch (e: HttpException) {
                if (e.code() != HTTP_TOO_MANY_REQUESTS) throw e.toTmdbError()
                delay(e.retryAfterMs() ?: backoffMs)
                backoffMs *= RETRY_BACKOFF_FACTOR
            }
        }
        return try {
            throttled(block)
        } catch (e: HttpException) {
            throw e.toTmdbError()
        }
    }

    private suspend fun <T> throttled(block: suspend () -> T): T = semaphore.withPermit {
        val active = activeRequests.incrementAndGet()
        peakConcurrentRequests.updateAndGet { peak -> maxOf(peak, active) }
        try {
            block()
        } finally {
            activeRequests.decrementAndGet()
        }
    }

    private fun HttpException.toTmdbError(): Exception =
        if (code() == HTTP_UNAUTHORIZED) TmdbAuthException() else this

    /** Délai demandé par TMDB, plafonné pour ne pas bloquer l'enrichissement. */
    private fun HttpException.retryAfterMs(): Long? =
        response()?.headers()?.get("Retry-After")?.toLongOrNull()
            ?.let { seconds -> (seconds * 1000L).coerceIn(0L, MAX_RETRY_AFTER_MS) }

    companion object {
        const val DEFAULT_CONCURRENCY = 4
        const val TTL_MS = 30L * 24 * 3600 * 1000 // 30 jours
        const val NOT_FOUND_TTL_MS = 3L * 24 * 3600 * 1000 // 3 jours
        const val NOT_FOUND_JSON = "{}"
        const val HTTP_NOT_FOUND = 404
        private const val MAX_RETRY_AFTER_MS = 30_000L

        /** SQLite limite le nombre de paramètres d'une requête. */
        private const val MAX_QUERY_KEYS = 500
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val DEFAULT_MAX_RETRIES = 3
        const val INITIAL_RETRY_DELAY_MS = 1_000L
        const val RETRY_BACKOFF_FACTOR = 2
    }
}
