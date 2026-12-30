package com.localstream.app.ui.settings

import com.localstream.app.R
import com.localstream.app.data.local.SubtitleCache
import com.localstream.app.data.remote.opensubtitles.OpenSubtitlesApi
import com.localstream.app.data.remote.opensubtitles.dto.OsDownloadRequest
import com.localstream.app.data.remote.opensubtitles.dto.OsDownloadResponse
import com.localstream.app.data.remote.opensubtitles.dto.OsLoginRequest
import com.localstream.app.data.remote.opensubtitles.dto.OsLoginResponse
import com.localstream.app.data.remote.opensubtitles.dto.OsSearchResponse
import com.localstream.app.data.repository.OpenSubtitlesRepository
import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbAuthException
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.di.AppContainer
import com.localstream.app.di.NoOpOpenSubtitlesApi
import com.localstream.app.di.NoOpTmdbApi
import com.localstream.app.di.NoOpTmdbMetadataDao
import com.localstream.app.ui.uiText
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `credentials remain loading until the stored key is available`() = runTest(testDispatcher) {
        val key = CompletableDeferred<String>()
        val settingsRepo = object : SettingsRepository() {
            override suspend fun getTmdbApiKey(): String = key.await()
        }
        val viewModel = SettingsViewModel(AppContainer(overrideSettingsRepository = settingsRepo))
        val collectJob = launch { viewModel.uiState.collect() }
        runCurrent()
        assertEquals(true, viewModel.uiState.value.isLoadingCredentials)
        key.complete("stored-key")
        runCurrent()
        assertEquals(false, viewModel.uiState.value.isLoadingCredentials)
        assertEquals("stored-key", viewModel.uiState.value.tmdbApiKey)
        collectJob.cancel()
    }

    @Test
    fun `setAutoPlayNext met à jour le réglage de lecture automatique`() = runTest(testDispatcher) {
        val settingsRepo = object : SettingsRepository() {
            private val state = MutableStateFlow(true)
            override val autoPlayNext: Flow<Boolean> = state
            override suspend fun saveAutoPlayNext(enabled: Boolean) { state.value = enabled }
        }
        val viewModel = SettingsViewModel(AppContainer(overrideSettingsRepository = settingsRepo))
        val collectJob = launch { viewModel.uiState.collect() }
        advanceUntilIdle()
        assertEquals(true, viewModel.uiState.value.isAutoPlayNextEnabled)

        viewModel.setAutoPlayNext(false)
        advanceUntilIdle()

        assertEquals(false, viewModel.uiState.value.isAutoPlayNextEnabled)
        collectJob.cancel()
    }

    @Test
    fun `saveTmdbApiKey mémorise la clé API`() = runTest(testDispatcher) {
        val settingsRepo = SettingsRepository(dataStore = null)
        val osRepo = OpenSubtitlesRepository(NoOpOpenSubtitlesApi(), settingsRepo, SubtitleCache(File("/tmp")))
        val dummyContainer = DummyContainer(settingsRepo, osRepo)
        val viewModel = SettingsViewModel(dummyContainer)

        viewModel.saveTmdbApiKey("  my_secret_tmdb_key  ")
        advanceUntilIdle()

        assertEquals("my_secret_tmdb_key", settingsRepo.getTmdbApiKey())
    }

    @Test
    fun `testTmdbApiKey met à jour l'état de succès et d'échec`() = runTest(testDispatcher) {
        val settingsRepo = SettingsRepository(dataStore = null)
        val osRepo = OpenSubtitlesRepository(NoOpOpenSubtitlesApi(), settingsRepo, SubtitleCache(File("/tmp")))
        val fakeTmdbRepo = FakeTestTmdbRepo(settingsRepo)
        val dummyContainer = DummyContainer(settingsRepo, osRepo, fakeTmdbRepo)
        val viewModel = SettingsViewModel(dummyContainer)

        val collectJob = launch { viewModel.uiState.collect() }

        fakeTmdbRepo.shouldSucceed = true
        viewModel.testTmdbApiKey("valid_key")
        advanceUntilIdle()

        assertEquals(uiText(R.string.settings_tmdb_key_valid), viewModel.uiState.value.tmdbTestResult)
        assertEquals(true, viewModel.uiState.value.tmdbTestSuccess)

        fakeTmdbRepo.shouldSucceed = false
        viewModel.testTmdbApiKey("invalid_key")
        advanceUntilIdle()

        assertEquals(uiText(R.string.settings_tmdb_key_invalid), viewModel.uiState.value.tmdbTestResult)
        assertEquals(false, viewModel.uiState.value.tmdbTestSuccess)

        collectJob.cancel()
    }

    private class DummyContainer(
        overrideSettingsRepo: SettingsRepository,
        overrideOsRepo: OpenSubtitlesRepository,
        overrideTmdbRepo: TmdbRepository? = null,
    ) : AppContainer(
        context = null,
        overrideSettingsRepository = overrideSettingsRepo,
        overrideOpenSubtitlesRepository = overrideOsRepo,
        overrideTmdbRepository = overrideTmdbRepo,
    )

    private class FakeTestTmdbRepo(settingsRepo: SettingsRepository) : TmdbRepository(
        tmdbApi = NoOpTmdbApi(),
        tmdbMetadataDao = NoOpTmdbMetadataDao(),
        settingsRepository = settingsRepo,
    ) {
        var shouldSucceed = true

        override suspend fun testApiKey(apiKeyOverride: String?): Result<Boolean> {
            return if (shouldSucceed) Result.success(true) else Result.failure(TmdbAuthException())
        }
    }
}
