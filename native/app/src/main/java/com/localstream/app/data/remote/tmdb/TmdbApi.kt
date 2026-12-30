package com.localstream.app.data.remote.tmdb

import com.localstream.app.data.remote.tmdb.dto.TmdbCollectionDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbMovieDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResponse
import com.localstream.app.data.remote.tmdb.dto.TmdbSeasonDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbTvDetailsDto
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

interface TmdbApi {

    @GET("search/multi")
    suspend fun searchMulti(
        @Query("api_key") apiKey: String = "",
        @Query("query") query: String,
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): TmdbSearchResponse

    @Suppress("LongParameterList")
    @GET("search/movie")
    suspend fun searchMovie(
        @Query("api_key") apiKey: String = "",
        @Query("query") query: String,
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Query("primary_release_year") primaryReleaseYear: Int? = null,
        @Query("year") year: Int? = null,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): TmdbSearchResponse

    @GET("movie/{id}")
    suspend fun getMovieDetails(
        @Path("id") movieId: Long,
        @Query("api_key") apiKey: String = "",
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): TmdbMovieDetailsDto

    @GET("tv/{id}")
    suspend fun getTvDetails(
        @Path("id") tvId: Long,
        @Query("api_key") apiKey: String = "",
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): TmdbTvDetailsDto

    @GET("collection/{id}")
    suspend fun getCollection(
        @Path("id") collectionId: Long,
        @Query("api_key") apiKey: String = "",
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): TmdbCollectionDetailsDto

    @GET("tv/{tv_id}/season/{season_number}")
    suspend fun getSeason(
        @Path("tv_id") tvId: Long,
        @Path("season_number") seasonNumber: Int,
        @Query("api_key") apiKey: String = "",
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): TmdbSeasonDetailsDto

    @GET("authentication")
    suspend fun validateApiKey(
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): Response<ResponseBody>

    @GET("movie/popular")
    suspend fun getPopular(
        @Query("api_key") apiKey: String = "",
        @Query("language") language: String = DEFAULT_LANGUAGE,
        @Header(TmdbAuthInterceptor.HEADER_OVERRIDE_KEY) overrideKey: String? = null,
    ): Response<TmdbSearchResponse>

    companion object {
        const val BASE_URL = "https://api.themoviedb.org/3/"
        const val DEFAULT_LANGUAGE = "fr-FR"
    }
}
