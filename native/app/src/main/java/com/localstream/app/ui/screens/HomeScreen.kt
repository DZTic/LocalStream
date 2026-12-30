package com.localstream.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.localstream.app.R
import com.localstream.app.ui.theme.AppIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localstream.app.domain.model.MetadataError
import com.localstream.app.domain.model.VideoDisplayData
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.components.HeroSection
import com.localstream.app.ui.components.RefreshableBox
import com.localstream.app.ui.components.TopBar
import com.localstream.app.ui.components.VideoRow
import com.localstream.app.ui.home.HomeUiState
import com.localstream.app.ui.permission.PartialAccessBanner
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc400
import com.localstream.app.ui.theme.Zinc900

/** Seuil de scroll (px) au-delà duquel la TopBar devient opaque. */
private const val TOPBAR_SOLID_OFFSET_PX = 80

/**
 * Écran d'accueil (Phase 7, réf. `HomeScreen.tsx`) : hero rotatif puis rows
 * "Continuer la lecture", "Nouveautés", "Recommandations", "Séries", "Films",
 * "De A à Z".
 */
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onPlay: (VideoItem) -> Unit,
    onOpenDetails: (VideoItem) -> Unit,
    onResetProgress: (String) -> Unit,
    onDismissTmdbBanner: () -> Unit,
    onConfigureTmdb: () -> Unit,
    onRefresh: () -> Unit,
    onRetryMetadata: () -> Unit,
    onDismissMetadataError: () -> Unit,
    onLogoClick: () -> Unit,
    onSearchClick: () -> Unit,
    onSettingsClick: () -> Unit,
    isAccessPartial: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val continueWatchingListState = rememberLazyListState()
    val recentAdditionsListState = rememberLazyListState()
    val recommendationsListState = rememberLazyListState()
    val seriesListState = rememberLazyListState()
    val moviesListState = rememberLazyListState()
    val alphabeticalListState = rememberLazyListState()

    val rowStates = androidx.compose.runtime.remember(
        continueWatchingListState, recentAdditionsListState, recommendationsListState,
        seriesListState, moviesListState, alphabeticalListState,
    ) {
        listOf(
            continueWatchingListState, recentAdditionsListState, recommendationsListState,
            seriesListState, moviesListState, alphabeticalListState,
        )
    }
    val isScrolling = androidx.compose.runtime.remember(listState, rowStates) {
        { listState.isScrollInProgress || rowStates.any { it.isScrollInProgress } }
    }

    val alphaProvider = androidx.compose.runtime.remember(listState, uiState.hasContent) {
        {
            if (!uiState.hasContent || listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (listState.firstVisibleItemScrollOffset / TOPBAR_SOLID_OFFSET_PX.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            uiState.isLoading -> LoadingContent(Modifier.align(Alignment.Center))
            !uiState.hasContent -> EmptyLibraryContent(isAccessPartial, onRefresh, Modifier.align(Alignment.Center))
            else -> RefreshableBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                // Sous la barre supérieure, qui recouvre la liste.
                indicatorModifier = Modifier.statusBarsPadding().padding(top = 56.dp),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    item(key = "hero", contentType = "hero") {
                        HeroSection(
                            candidates = uiState.heroCandidates,
                            metadata = uiState.metadata,
                            onPlay = onPlay,
                            onOpenDetails = onOpenDetails,
                            isScrolling = isScrolling,
                        )
                    }
                    if (isAccessPartial) {
                        item(key = "partial_access", contentType = "banner") { PartialAccessBanner() }
                    }
                    if (uiState.showTmdbBanner) {
                        item(key = "tmdb_banner", contentType = "banner") {
                            TmdbBanner(
                                onConfigure = onConfigureTmdb,
                                onDismiss = onDismissTmdbBanner,
                            )
                        }
                    }
                    uiState.metadataError?.let { error ->
                        item(key = "metadata_error", contentType = "banner") {
                            MetadataErrorBanner(
                                error = error,
                                onAction = if (error == MetadataError.INVALID_KEY) onConfigureTmdb else onRetryMetadata,
                                onDismiss = onDismissMetadataError,
                            )
                        }
                    }
                    if (uiState.continueWatching.isNotEmpty()) {
                        item(key = "row_continue_watching", contentType = "row_continue_watching") {
                            HomeRow(
                                title = stringResource(R.string.home_continue),
                                items = uiState.continueWatching,
                                displayData = uiState.displayData,
                                showResetProgress = true,
                                onOpenDetails = onOpenDetails,
                                onResetProgress = onResetProgress,
                                listState = continueWatchingListState,
                            )
                        }
                    }
                    item(key = "row_recent", contentType = "row_recent") {
                        HomeRow(
                            title = stringResource(R.string.home_recent),
                            items = uiState.recentAdditions,
                            displayData = uiState.displayData,
                            showResetProgress = false,
                            onOpenDetails = onOpenDetails,
                            onResetProgress = onResetProgress,
                            listState = recentAdditionsListState,
                        )
                    }
                    item(key = "row_recommendations", contentType = "row_recommendations") {
                        HomeRow(
                            title = stringResource(R.string.home_recommended),
                            items = uiState.recommendations,
                            displayData = uiState.displayData,
                            showResetProgress = false,
                            onOpenDetails = onOpenDetails,
                            onResetProgress = onResetProgress,
                            listState = recommendationsListState,
                        )
                    }
                    item(key = "row_series", contentType = "row_series") {
                        HomeRow(
                            title = stringResource(R.string.home_series),
                            items = uiState.series,
                            displayData = uiState.displayData,
                            showResetProgress = false,
                            onOpenDetails = onOpenDetails,
                            onResetProgress = onResetProgress,
                            listState = seriesListState,
                        )
                    }
                    item(key = "row_movies", contentType = "row_movies") {
                        HomeRow(
                            title = stringResource(R.string.home_movies),
                            items = uiState.movies,
                            displayData = uiState.displayData,
                            showResetProgress = false,
                            onOpenDetails = onOpenDetails,
                            onResetProgress = onResetProgress,
                            listState = moviesListState,
                        )
                    }
                    item(key = "row_alphabetical", contentType = "row_alphabetical") {
                        HomeRow(
                            title = stringResource(R.string.home_alphabetical),
                            items = uiState.alphabetical,
                            displayData = uiState.displayData,
                            showResetProgress = false,
                            onOpenDetails = onOpenDetails,
                            onResetProgress = onResetProgress,
                            listState = alphabeticalListState,
                        )
                    }
                }
            }
        }

        TopBar(
            solid = !uiState.hasContent,
            backgroundAlphaProvider = alphaProvider,
            showSearch = uiState.hasContent,
            isFetchingMetadata = uiState.isFetchingMetadata,
            onLogoClick = onLogoClick,
            onSearchClick = onSearchClick,
            onSettingsClick = onSettingsClick,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun HomeRow(
    title: String,
    items: List<VideoItem>,
    displayData: VideoDisplayData,
    showResetProgress: Boolean,
    onOpenDetails: (VideoItem) -> Unit,
    onResetProgress: (String) -> Unit,
    modifier: Modifier = Modifier,
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
) {
    VideoRow(
        title = title,
        items = items,
        displayData = displayData,
        showResetProgress = showResetProgress,
        onOpenDetails = onOpenDetails,
        onResetProgress = onResetProgress,
        modifier = modifier,
        listState = listState,
    )
}

@Composable
private fun LoadingContent(modifier: Modifier = Modifier) {
    CircularProgressIndicator(color = Red600, modifier = modifier)
}

/** Bibliothèque vide après scan (équivalent de l'écran d'accueil sans vidéos du web). */
@Composable
private fun EmptyLibraryContent(isAccessPartial: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.home_welcome),
            color = White,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.home_empty),
            color = Zinc400,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        if (isAccessPartial) PartialAccessBanner()
        Button(
            onClick = onRefresh,
            colors = ButtonDefaults.buttonColors(containerColor = Red600, contentColor = White),
        ) {
            Text(text = stringResource(R.string.action_rescan), fontWeight = FontWeight.Bold)
        }
    }
}

/** Affiches et résumés non récupérés : dit pourquoi et propose de corriger. */
@Composable
private fun MetadataErrorBanner(
    error: MetadataError,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isInvalidKey = error == MetadataError.INVALID_KEY
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
            .background(Zinc900, RoundedCornerShape(16.dp))
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isInvalidKey) stringResource(R.string.home_key_refused) else stringResource(R.string.home_tmdb_unreachable),
            color = White,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAction) {
            Text(text = if (isInvalidKey) stringResource(R.string.home_check_key) else stringResource(R.string.action_retry), color = Red400, fontWeight = FontWeight.Bold)
        }
        IconButton(onClick = onDismiss) {
            Icon(imageVector = Icons.Filled.Close, contentDescription = stringResource(R.string.home_dismiss_message), tint = Zinc400)
        }
    }
}

/** Bannière d'onboarding TMDB (réf. `HomeScreen.tsx`) : guide vers les réglages. */
@Composable
private fun TmdbBanner(
    onConfigure: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
            .background(Zinc900, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = AppIcons.Image,
            contentDescription = null,
            tint = Red600,
            modifier = Modifier.padding(top = 2.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = stringResource(R.string.home_tmdb_title),
                color = White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            Text(
                text = stringResource(R.string.home_tmdb_text),
                color = Zinc400,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Button(
                onClick = onConfigure,
                colors = ButtonDefaults.buttonColors(containerColor = Red600, contentColor = White),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(text = stringResource(R.string.home_tmdb_setup), fontWeight = FontWeight.Black, fontSize = 12.sp)
            }
        }
        IconButton(onClick = onDismiss) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.home_tmdb_dismiss),
                tint = Zinc400,
            )
        }
    }
}
