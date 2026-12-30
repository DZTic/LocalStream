package com.localstream.app.ui.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.localstream.app.R
import com.localstream.app.data.remote.tmdb.TmdbAuthInterceptor
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.ContentLanguage
import com.localstream.app.ui.UiText
import com.localstream.app.ui.toUiText
import com.localstream.app.ui.uiText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ExternalPlayerInfo(
    val packageName: String,
    val appName: String,
)

data class SettingsUiState(
    val isLoadingCredentials: Boolean = true,
    val tmdbApiKey: String = "",
    val isTestingTmdbKey: Boolean = false,
    val tmdbTestResult: UiText? = null,
    val tmdbTestSuccess: Boolean? = null,
    val osApiKey: String = "",
    val osUsername: String = "",
    val osPassword: String = "",
    val osLoginStatus: UiText = uiText(R.string.settings_status_not_connected),
    val isOsConnected: Boolean = false,
    val isLoggingInOs: Boolean = false,
    val playerMode: String = "internal",
    val selectedExternalPlayer: String = "",
    val installedPlayers: List<ExternalPlayerInfo> = emptyList(),
    val isAutoPlayNextEnabled: Boolean = true,
)

@Suppress("TooManyFunctions", "UNCHECKED_CAST")
class SettingsViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val isTestingTmdbFlow = MutableStateFlow(false)
    private val tmdbTestResultFlow = MutableStateFlow<UiText?>(null)
    private val tmdbTestSuccessFlow = MutableStateFlow<Boolean?>(null)
    private val isLoggingInOsFlow = MutableStateFlow(false)
    private val osLoginStatusFlow = MutableStateFlow(uiText(R.string.settings_status_not_connected))
    private val installedPlayersFlow = MutableStateFlow<List<ExternalPlayerInfo>>(emptyList())

    val uiState: StateFlow<SettingsUiState> = combine(
        listOf<Flow<*>>(
            container.settingsRepository.observePlayerMode,
            container.settingsRepository.observeExternalPlayer,
            isTestingTmdbFlow,
            tmdbTestResultFlow,
            tmdbTestSuccessFlow,
            isLoggingInOsFlow,
            osLoginStatusFlow,
            installedPlayersFlow,
            container.settingsRepository.autoPlayNext,
        )
    ) { args: Array<Any?> ->
        val mode = args[0] as String
        val extPlayer = args[1] as String
        val testingTmdb = args[2] as Boolean
        val tmdbRes = args[3] as UiText?
        val tmdbSuccess = args[4] as Boolean?
        val loggingOs = args[5] as Boolean
        val osStatus = args[6] as UiText
        val installed = args[7] as List<ExternalPlayerInfo>
        val autoPlayNext = args[8] as Boolean

        val tmdbKey = container.settingsRepository.getTmdbApiKey()
        val osKey = container.settingsRepository.getOpenSubtitlesApiKey()
        val osUser = container.settingsRepository.getOpenSubtitlesUsername()
        val osPass = container.settingsRepository.getOpenSubtitlesPassword()
        val osToken = container.settingsRepository.getOpenSubtitlesToken()

        val currentOsStatus = if (osToken.isNotBlank()) uiText(R.string.settings_status_connected) else osStatus

        SettingsUiState(
            isLoadingCredentials = false,
            tmdbApiKey = tmdbKey,
            isTestingTmdbKey = testingTmdb,
            tmdbTestResult = tmdbRes,
            tmdbTestSuccess = tmdbSuccess,
            osApiKey = osKey,
            osUsername = osUser,
            osPassword = osPass,
            osLoginStatus = currentOsStatus,
            isOsConnected = osToken.isNotBlank(),
            isLoggingInOs = loggingOs,
            playerMode = mode,
            selectedExternalPlayer = extPlayer,
            installedPlayers = installed,
            isAutoPlayNextEnabled = autoPlayNext,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(),
    )

    val metadataLanguage: StateFlow<String> = container.settingsRepository.metadataLanguage
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ContentLanguage.SYSTEM)

    val subtitleLanguage: StateFlow<String> = container.settingsRepository.subtitleLanguage
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ContentLanguage.SYSTEM)

    fun setMetadataLanguage(tag: String) {
        viewModelScope.launch { container.settingsRepository.saveMetadataLanguage(tag) }
    }

    fun setSubtitleLanguage(tag: String) {
        viewModelScope.launch { container.settingsRepository.saveSubtitleLanguage(tag) }
    }

    fun saveTmdbApiKey(key: String) {
        viewModelScope.launch {
            val cleaned = TmdbAuthInterceptor.cleanKey(key)
            container.settingsRepository.saveTmdbApiKey(cleaned)
        }
    }

    fun testTmdbApiKey(apiKeyOverride: String? = null) {
        viewModelScope.launch {
            isTestingTmdbFlow.value = true
            tmdbTestResultFlow.value = null
            tmdbTestSuccessFlow.value = null
            try {
                val result = container.tmdbRepository.testApiKey(apiKeyOverride)
                if (result.isSuccess && result.getOrDefault(false)) {
                    tmdbTestResultFlow.value = uiText(R.string.settings_tmdb_key_valid)
                    tmdbTestSuccessFlow.value = true
                } else {
                    tmdbTestResultFlow.value =
                        result.exceptionOrNull().toUiText(R.string.settings_tmdb_key_invalid)
                    tmdbTestSuccessFlow.value = false
                }
            } finally {
                isTestingTmdbFlow.value = false
            }
        }
    }

    fun saveOsCredentials(apiKey: String, user: String, pass: String) {
        viewModelScope.launch {
            container.settingsRepository.saveOpenSubtitlesApiKey(apiKey.trim())
            container.settingsRepository.saveOpenSubtitlesUsername(user.trim())
            container.settingsRepository.saveOpenSubtitlesPassword(pass.trim())
        }
    }

    fun loginOpenSubtitles() {
        viewModelScope.launch {
            isLoggingInOsFlow.value = true
            osLoginStatusFlow.value = uiText(R.string.settings_status_connecting)
            val result = container.openSubtitlesRepository.login()
            if (result.isSuccess) {
                osLoginStatusFlow.value = uiText(R.string.settings_status_connected)
            } else {
                osLoginStatusFlow.value = result.exceptionOrNull().toUiText(R.string.settings_login_failed)
            }
            isLoggingInOsFlow.value = false
        }
    }

    fun setPlayerMode(mode: String) {
        viewModelScope.launch {
            container.settingsRepository.setPlayerMode(mode)
        }
    }

    fun setAutoPlayNext(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.saveAutoPlayNext(enabled)
        }
    }

    fun setSelectedExternalPlayer(packageName: String) {
        viewModelScope.launch {
            container.settingsRepository.setSelectedExternalPlayer(packageName)
        }
    }

    fun scanInstalledPlayers(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://media/external/video/media/1"), "video/*")
        }
        val pm = context.packageManager
        val activities = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val players = activities.map { resolve ->
            ExternalPlayerInfo(
                packageName = resolve.activityInfo.packageName,
                appName = resolve.loadLabel(pm).toString(),
            )
        }.distinctBy { it.packageName }
        installedPlayersFlow.value = players
    }

    fun openSystemAppSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        context.startActivity(intent)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SettingsViewModel(container) as T
                }
            }
    }
}
