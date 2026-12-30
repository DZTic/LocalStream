package com.localstream.app.data.repository

import com.localstream.app.data.db.dao.TmdbMetadataDao
import com.localstream.app.data.db.entity.TmdbMetadataEntity
import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.dto.TmdbBelongsToCollectionDto
import com.localstream.app.data.remote.tmdb.dto.TmdbEpisodeDto
import com.localstream.app.data.remote.tmdb.dto.TmdbMovieDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResponse
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResultDto
import com.localstream.app.data.remote.tmdb.dto.TmdbSeasonDetailsDto
import com.localstream.app.di.NoOpTmdbApi
import com.localstream.app.di.NoOpTmdbMetadataDao
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** Durée de vie du cache TMDB, saisons ajoutées après coup et correction manuelle. */
@OptIn(ExperimentalCoroutinesApi::class)
class TmdbCacheUpdateTest {

    private val dao = MemoryDao()
    private val api = FakeApi()
    private val settings = object : SettingsRepository() {
        override suspend fun getTmdbApiKey() = "key"
    }
    private val film = VideoItem(name = "Film.mkv")

    private fun TestScope.repository(concurrency: Int = 4, language: String = "fr-FR") = TmdbRepository(
        tmdbApi = api,
        tmdbMetadataDao = dao,
        settingsRepository = settings,
        maxConcurrentRequests = concurrency,
        episodeScope = backgroundScope,
        languageProvider = { language },
    )

    private fun daysAgo(days: Int) = System.currentTimeMillis() - days * 24L * 3600 * 1000

    private fun cache(key: String, json: String, days: Int) {
        dao.entities[key] = TmdbMetadataEntity(key, json, daysAgo(days))
    }

    @Test
    fun `an old entry is shown, then refreshed`() = runTest {
        cache("Film.mkv", """{"queryKey":"Film.mkv","title":"Ancien"}""", days = 31)
        cache("Autre.mkv", """{"queryKey":"Autre.mkv","title":"Autre"}""", days = 5)
        val repository = repository()

        assertEquals("Ancien", repository.getAllCachedMetadata().getValue("Film.mkv").title)
        assertEquals(listOf(film), repository.findExpired(listOf(film, VideoItem(name = "Autre.mkv"))))
        assertEquals("Nouveau", repository.fetchMetadataForVideo(film, forceRefresh = true).getOrThrow().title)
        assertEquals(emptyList<VideoItem>(), repository.findExpired(listOf(film)))

        // Un titre que TMDB ne retrouve plus garde ce qui était affiché.
        api.results = emptyList()
        assertTrue(repository.fetchMetadataForVideo(film, forceRefresh = true).isFailure)
        assertEquals("Nouveau", repository.getCachedMetadata("Film.mkv")?.title)
    }

    @Test
    fun `another language translates known titles without searching them again`() = runTest {
        cache("Film.mkv", """{"queryKey":"Film.mkv","title":"Titre","tmdbId":7,"mediaType":"movie","collectionId":5,"collectionName":"La Saga"}""", days = 1)
        cache("Autre.mkv", TmdbRepository.NOT_FOUND_JSON, days = 1)
        assertEquals(emptyList<VideoItem>(), repository().findExpired(listOf(film)))

        val repository = repository(language = "en-US")
        repository.prewarmCache()
        assertEquals(listOf(film), repository.findExpired(listOf(film, VideoItem(name = "Autre.mkv"))))
        val translated = repository.fetchMetadataForVideo(film, forceRefresh = true).getOrThrow()

        assertEquals("Titre en-US", translated.title)
        // La saga garde son nom : il sert d'identifiant dans les listes et l'historique.
        assertEquals("La Saga", translated.collectionName)
        assertEquals(0, api.searches)
        assertEquals(emptyList<VideoItem>(), repository.findExpired(listOf(film)))
    }

    @Test
    fun `an unknown title is asked again after a few days`() = runTest {
        cache("Film.mkv", TmdbRepository.NOT_FOUND_JSON, days = 1)
        assertTrue(repository().fetchMetadataForVideo(film).isFailure)
        assertEquals(0, api.searches)

        cache("Film.mkv", TmdbRepository.NOT_FOUND_JSON, days = 4)
        val repository = repository()
        repository.prewarmCache()
        assertEquals("Nouveau", repository.fetchMetadataForVideo(film).getOrThrow().title)
    }

    @Test
    fun `a season added later is fetched, a missing episode is not asked twice`() = runTest {
        cache("Show", """{"queryKey":"Show","tmdbId":5,"title":"Show","mediaType":"tv"}""", days = 1)
        cache("Show_s1_e1", """{"name":"Pilot","overview":"","seasonNumber":1,"episodeNumber":1}""", days = 1)
        val episodes = listOf(1 to 1, 2 to 1, 2 to 9).map { (season, episode) ->
            VideoItem(name = "Show.S0${season}E0$episode.mkv", season = season, episode = episode)
        }
        val show = VideoItem(name = "Show", isSeriesGroup = true, isTvSeries = true, episodes = episodes)
        val repository = repository()
        repository.prewarmCache()

        repository.fetchMissingEpisodes(show)
        settle()
        assertEquals(listOf(2), api.seasons)
        assertEquals(2, repository.getCachedEpisodes("Show", episodes).size)

        repository.fetchMissingEpisodes(show)
        settle()
        assertEquals(listOf(2), api.seasons)
    }

    @Test
    fun `a corrected match survives a refresh`() = runTest {
        val repository = repository()
        repository.fetchMetadataForVideo(film)
        api.results = listOf(
            TmdbSearchResultDto(id = 2, title = "Le bon", mediaType = "movie"),
            TmdbSearchResultDto(id = 3, name = "Une personne", mediaType = "person"),
        )
        val match = repository.searchMatches("Le bon").getOrThrow().single()
        repository.correctMatch(film, match).getOrThrow()
        assertEquals(2L, repository.getCachedMetadata("Film.mkv")?.tmdbId)

        api.results = listOf(TmdbSearchResultDto(id = 1, title = "Film", mediaType = "movie"))
        assertEquals(2L, repository.fetchMetadataForVideo(film, forceRefresh = true).getOrThrow().tmdbId)
        assertEquals(2L, repository().fetchMetadataForVideo(film).getOrThrow().tmdbId)
    }

    @Test
    fun `a rate limited request follows Retry-After and frees its slot`() = runTest {
        val repository = repository(concurrency = 1)
        api.rateLimited += "Film"
        val limited = async { repository.fetchMetadataForVideo(film) }
        runCurrent()
        val other = async { repository.fetchMetadataForVideo(VideoItem(name = "Autre.mkv")) }
        runCurrent()
        assertTrue(other.await().isSuccess)
        assertEquals(0L, currentTime)

        assertTrue(limited.await().isSuccess)
        assertEquals(7_000L, currentTime)
    }

    private fun TestScope.settle() {
        advanceUntilIdle()
        runCurrent()
    }

    private class MemoryDao : TmdbMetadataDao by NoOpTmdbMetadataDao() {
        val entities = mutableMapOf<String, TmdbMetadataEntity>()
        override suspend fun getMetadata(queryKey: String) = entities[queryKey]
        override suspend fun getMetadataList(keys: List<String>) = keys.mapNotNull { entities[it] }
        override suspend fun getMainMetadata() = entities.values.filter { !it.isEpisode }
        override suspend fun insertMetadata(entity: TmdbMetadataEntity) { entities[entity.queryKey] = entity }
        override suspend fun insertMetadataList(entities: List<TmdbMetadataEntity>) = entities.forEach { insertMetadata(it) }
        override suspend fun deleteMetadata(queryKey: String) { entities.remove(queryKey) }
    }

    private class FakeApi : TmdbApi by NoOpTmdbApi() {
        var results = listOf(TmdbSearchResultDto(id = 1, title = "Nouveau", mediaType = "movie"))
        val rateLimited = mutableSetOf<String>()
        val seasons = mutableListOf<Int>()
        var searches = 0

        override suspend fun searchMulti(
            apiKey: String,
            query: String,
            language: String,
            overrideKey: String?,
        ): TmdbSearchResponse {
            if (rateLimited.remove(query)) throw rateLimitError()
            searches++
            return TmdbSearchResponse(results)
        }

        override suspend fun getMovieDetails(
            movieId: Long,
            apiKey: String,
            language: String,
            overrideKey: String?,
        ) = if (movieId == TRANSLATED_ID) {
            TmdbMovieDetailsDto(
                id = movieId,
                title = "Titre $language",
                belongsToCollection = TmdbBelongsToCollectionDto(id = 5, name = "Saga $language"),
            )
        } else {
            TmdbMovieDetailsDto(movieId)
        }

        override suspend fun getSeason(
            tvId: Long,
            seasonNumber: Int,
            apiKey: String,
            language: String,
            overrideKey: String?,
        ): TmdbSeasonDetailsDto {
            seasons += seasonNumber
            return TmdbSeasonDetailsDto(
                episodes = listOf(TmdbEpisodeDto(id = 1, name = "Un", seasonNumber = seasonNumber, episodeNumber = 1)),
            )
        }

        private fun rateLimitError(): HttpException {
            val raw = okhttp3.Response.Builder()
                .request(Request.Builder().url("https://api.themoviedb.org/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .header("Retry-After", "7")
                .build()
            return HttpException(Response.error<Unit>("".toResponseBody(), raw))
        }
    }

    private companion object {
        const val TRANSLATED_ID = 7L
    }
}
