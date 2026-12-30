package com.localstream.app.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import com.localstream.app.R
import com.localstream.app.ui.asString
import com.localstream.app.ui.components.localizedTitle
import com.localstream.app.ui.theme.AppIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.localstream.app.LocalStreamApplication
import com.localstream.app.data.local.SubtitleImporter
import com.localstream.app.domain.model.AttachedSubtitle
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.Formatters
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.components.PlaylistBottomSheet
import com.localstream.app.ui.details.DetailsUiState
import com.localstream.app.ui.details.DetailsViewModel
import com.localstream.app.ui.details.MatchCorrectionSheet
import com.localstream.app.ui.details.MatchCorrectionViewModel
import com.localstream.app.ui.details.EpisodeUiState
import com.localstream.app.ui.subtitles.SubtitlePickerSheet
import com.localstream.app.ui.subtitles.SubtitlePickerViewModel
import com.localstream.app.ui.theme.Black
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc300
import com.localstream.app.ui.theme.Zinc400
import com.localstream.app.ui.theme.Zinc700
import com.localstream.app.ui.theme.Zinc800
import com.localstream.app.ui.theme.Zinc900

private val WatchedGreen = Color(0xFF16A34A)


@Suppress("FunctionNaming", "LongMethod")
@Composable
fun DetailsScreen(
    id: String,
    onBack: () -> Unit = {},
    onPlayVideo: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val container = (context.applicationContext as LocalStreamApplication).container

    val detailsViewModel: DetailsViewModel = viewModel(
        key = id,
        factory = DetailsViewModel.factory(id, container),
    )
    val subtitlePickerViewModel: SubtitlePickerViewModel = viewModel(
        factory = SubtitlePickerViewModel.factory(container),
    )

    val uiState by detailsViewModel.uiState.collectAsStateWithLifecycle()
    val subtitleUiState by subtitlePickerViewModel.uiState.collectAsStateWithLifecycle()

    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showSubtitleSheet by remember { mutableStateOf(false) }

    val videoGroup = uiState.videoGroup
    val meta = uiState.metadata
    val cleanTitle by remember(videoGroup?.name, videoGroup?.seriesName, id) {
        derivedStateOf {
            TitleCleaner.getCleanTitle(videoGroup?.seriesName ?: videoGroup?.name ?: id)
        }
    }

    if (showPlaylistSheet && videoGroup != null) {
        PlaylistBottomSheet(
            userPlaylists = uiState.userPlaylists,
            currentVideoName = videoGroup.name,
            onTogglePlaylist = detailsViewModel::togglePlaylistMembership,
            onCreatePlaylist = detailsViewModel::createPlaylist,
            onDismiss = { showPlaylistSheet = false },
        )
    }

    val subtitleTarget = uiState.activeEpisodeName ?: videoGroup?.name ?: id
    val showSubtitleResult: (Boolean) -> Unit = { isAdded ->
        val message = if (isAdded) R.string.details_subtitle_added else R.string.error_subtitle_file
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
    val subtitleFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            showSubtitleSheet = false
            detailsViewModel.importSubtitle(subtitleTarget, uri.toString(), showSubtitleResult)
        }
    }

    if (showSubtitleSheet) {
        SubtitlePickerSheet(
            uiState = subtitleUiState,
            initialQuery = cleanTitle,
            onQueryChange = subtitlePickerViewModel::onQueryChange,
            onSearch = subtitlePickerViewModel::searchOpenSubtitles,
            onDownload = subtitlePickerViewModel::downloadSubtitle,
            onPickLocal = { subtitleFilePicker.launch(SubtitleImporter.PICKER_MIME_TYPES) },
            onSubtitleSelected = { subtitle, file ->
                val attached = AttachedSubtitle(subtitle.filename, Uri.fromFile(file).toString(), subtitle.language)
                detailsViewModel.attachSubtitle(subtitleTarget, attached)
                showSubtitleResult(true)
            },
            targetLabel = uiState.activeEpisodeLabel,
            onDismiss = { showSubtitleSheet = false },
        )
    }

    var videoToCorrect by remember { mutableStateOf<VideoItem?>(null) }
    val matchCorrectionViewModel: MatchCorrectionViewModel = viewModel(
        factory = MatchCorrectionViewModel.factory(container.tmdbRepository),
    )
    videoToCorrect?.let { video ->
        val correctionState by matchCorrectionViewModel.uiState.collectAsStateWithLifecycle()
        MatchCorrectionSheet(
            fileName = video.fileName,
            uiState = correctionState,
            onQueryChange = matchCorrectionViewModel::onQueryChange,
            onSearch = matchCorrectionViewModel::search,
            onChoose = { match ->
                matchCorrectionViewModel.choose(video, match) {
                    videoToCorrect = null
                    Toast.makeText(context, R.string.details_match_saved, Toast.LENGTH_SHORT).show()
                    // Un film corrigé peut quitter la saga affichée.
                    if (video.name != videoGroup?.name) onBack()
                }
            },
            onDismiss = { videoToCorrect = null },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Black),
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                DetailsBackdropHeader(
                    meta = meta,
                    cleanTitle = cleanTitle,
                    onBack = onBack,
                )
            }

            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    DetailsTitleAndBadges(
                        videoGroup = videoGroup,
                        meta = meta,
                        cleanTitle = cleanTitle,
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    DetailsActionButtons(
                        uiState = uiState,
                        videoGroup = videoGroup,
                        id = id,
                        onPlayVideo = onPlayVideo,
                        onToggleWatched = detailsViewModel::toggleGroupWatched,
                        onShowPlaylistSheet = { showPlaylistSheet = true },
                        onRefreshTmdb = detailsViewModel::refreshTmdbMetadata,
                        onCorrectMatch = uiState.correctableVideo?.let { video ->
                            {
                                matchCorrectionViewModel.start(TitleCleaner.getCleanTitle(video.name))
                                videoToCorrect = video
                            }
                        },
                        onShowSubtitleSheet = { showSubtitleSheet = true },
                    )

                    DetailsRefreshStatus(uiState = uiState)

                    Spacer(modifier = Modifier.height(16.dp))

                    DetailsSynopsisSection(overview = meta?.overview)

                    DetailsTechMetadataChips(videoGroup = videoGroup)

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }

            if (uiState.episodes.isNotEmpty()) {
                item {
                    DetailsEpisodesHeader(
                        availableSeasons = uiState.availableSeasons,
                        selectedSeason = uiState.selectedSeason,
                        onSelectSeason = detailsViewModel::selectSeason,
                    )
                }

                itemsIndexed(
                    items = uiState.episodes,
                    key = { _, ep -> ep.video.name },
                    contentType = { _, _ -> "episode_row" },
                ) { index, ep ->
                    EpisodeItemRow(
                        ep = ep,
                        seasonNum = uiState.selectedSeason,
                        epIndex = index,
                        onPlay = { onPlayVideo(ep.video.name) },
                        onToggleWatched = { detailsViewModel.toggleEpisodeWatched(ep.video.name) },
                        onToggleExpanded = { detailsViewModel.toggleEpisodeExpanded(ep.video.name) },
                        onResetProgress = { detailsViewModel.resetProgress(ep.video.name) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailsBackdropHeader(
    meta: TmdbMetadata?,
    cleanTitle: String,
    onBack: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp),
    ) {
        val imageUrl = meta?.backdropUrl() ?: meta?.posterUrl()
        if (imageUrl != null) {
            val context = LocalContext.current
            val imageRequest = remember(imageUrl) {
                ImageRequest.Builder(context)
                    .data(imageUrl)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = cleanTitle,
                placeholder = ColorPainter(Zinc700),
                error = ColorPainter(Zinc800),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(modifier = Modifier.fillMaxSize().background(Zinc800))
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Black),
                    ),
                ),
        )

        IconButton(
            onClick = onBack,
            modifier = Modifier
                .statusBarsPadding()
                .padding(12.dp)
                .align(Alignment.TopStart),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = White)
        }
    }
}

@Composable
private fun DetailsTitleAndBadges(
    videoGroup: VideoItem?,
    meta: TmdbMetadata?,
    cleanTitle: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val badgeText = when {
            videoGroup?.isTvSeries == true -> stringResource(R.string.details_type_series)
            videoGroup?.isSeriesGroup == true -> stringResource(R.string.details_type_saga)
            else -> stringResource(R.string.details_type_movie)
        }
        Text(
            text = badgeText,
            color = Red400,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
        )
        meta?.releaseDate?.take(4)?.let { year ->
            Text(text = "• $year", color = Zinc300, style = MaterialTheme.typography.labelMedium)
        }
    }

    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = localizedTitle(cleanTitle),
        color = White,
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Black,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList")
@Composable
private fun DetailsActionButtons(
    uiState: DetailsUiState,
    videoGroup: VideoItem?,
    id: String,
    onPlayVideo: (String) -> Unit,
    onToggleWatched: () -> Unit,
    onShowPlaylistSheet: () -> Unit,
    onRefreshTmdb: () -> Unit,
    onCorrectMatch: (() -> Unit)?,
    onShowSubtitleSheet: () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val playVideoTarget = uiState.activeEpisodeName ?: videoGroup?.name ?: id
        PlayButton(playLabel(uiState, videoGroup), uiState.isPlayable, onClick = { onPlayVideo(playVideoTarget) })

        Button(
            onClick = onToggleWatched,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (uiState.isWatched) Red600 else Zinc800,
                contentColor = White,
            ),
            shape = RoundedCornerShape(4.dp),
        ) {
            Icon(Icons.Filled.Check, contentDescription = null)
            Text(
                text = stringResource(
                    if (uiState.isWatched) R.string.details_watched_button else R.string.details_mark_watched_button,
                ),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        Button(
            onClick = onShowPlaylistSheet,
            colors = ButtonDefaults.buttonColors(containerColor = Zinc800, contentColor = White),
            shape = RoundedCornerShape(4.dp),
        ) {
            Icon(AppIcons.PlaylistAdd, contentDescription = null)
            Text(text = stringResource(R.string.details_my_list), modifier = Modifier.padding(start = 4.dp))
        }

        IconButton(
            onClick = onRefreshTmdb,
            enabled = !uiState.isLoadingTmdb,
        ) {
            Icon(
                Icons.Filled.Refresh,
                contentDescription = stringResource(R.string.details_reload),
                tint = if (uiState.isLoadingTmdb) Zinc400 else White,
            )
        }

        onCorrectMatch?.let { correct ->
            IconButton(onClick = correct) {
                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.details_fix_match), tint = White)
            }
        }

        if (uiState.isPlayable) {
            IconButton(onClick = onShowSubtitleSheet) {
                Icon(AppIcons.ClosedCaption, contentDescription = stringResource(R.string.subtitles), tint = White)
            }
        }
    }
}

@Composable
private fun playLabel(uiState: DetailsUiState, videoGroup: VideoItem?): String {
    val position = Formatters.formatDuration(uiState.watchPositionMs / 1000L)
    val isStarted = uiState.watchPositionMs > 0L
    if (videoGroup?.isSeriesGroup == true || videoGroup?.isTvSeries == true) {
        val episode = uiState.activeEpisodeLabel ?: stringResource(
            R.string.details_episode_short,
            uiState.activeEpisodeNumber ?: 1,
        )
        return if (isStarted) {
            stringResource(R.string.details_resume_episode, episode, position)
        } else {
            stringResource(R.string.details_play_episode, episode)
        }
    }
    return if (isStarted) stringResource(R.string.details_resume_at, position) else stringResource(R.string.details_play)
}

@Composable
private fun PlayButton(label: String, isPlayable: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = isPlayable,
        colors = ButtonDefaults.buttonColors(
            containerColor = White,
            contentColor = Color.Black,
            disabledContainerColor = Zinc800,
            disabledContentColor = Zinc300,
        ),
        shape = RoundedCornerShape(4.dp),
    ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null)
        Text(
            text = if (isPlayable) label else stringResource(R.string.details_file_missing),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun DetailsRefreshStatus(uiState: DetailsUiState) {
    if (uiState.isLoadingTmdb) {
        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = Red600,
        )
    }

    if (uiState.refreshSuccess) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.details_updated),
            color = Color(0xFF4CAF50),
            style = MaterialTheme.typography.bodySmall,
        )
    }

    uiState.tmdbError?.let { error ->
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = error.asString(),
            color = Red400,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun DetailsSynopsisSection(overview: String?) {
    var isSynopsisExpanded by remember { mutableStateOf(false) }
    overview?.takeIf { it.isNotBlank() }?.let { text ->
        Column(modifier = Modifier.clickable { isSynopsisExpanded = !isSynopsisExpanded }) {
            Text(
                text = text,
                color = Zinc300,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (isSynopsisExpanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isSynopsisExpanded) stringResource(R.string.details_collapse) else stringResource(R.string.details_expand),
                color = Red400,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsTechMetadataChips(videoGroup: VideoItem?) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        videoGroup?.let { item ->
            val res = item.resolution.ifEmpty { Formatters.getResolution(item.fileName) }
            if (res.isNotBlank()) {
                Text(
                    text = res,
                    color = White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .background(Red600, RoundedCornerShape(2.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            val ext = item.name.substringAfterLast('.', "").uppercase()
            if (ext.isNotBlank() && ext != item.name.uppercase()) {
                Text(
                    text = ext,
                    color = White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .background(Zinc800, RoundedCornerShape(2.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (item.size > 0L) {
                Text(
                    text = Formatters.formatSize(item.size),
                    color = Zinc300,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .background(Zinc800, RoundedCornerShape(2.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun DetailsEpisodesHeader(
    availableSeasons: List<Int>,
    selectedSeason: Int,
    onSelectSeason: (Int) -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = stringResource(R.string.details_episodes),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (availableSeasons.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                items(availableSeasons) { seasonNum ->
                    FilterChip(
                        selected = selectedSeason == seasonNum,
                        onClick = { onSelectSeason(seasonNum) },
                        label = { Text(stringResource(R.string.details_season, seasonNum)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Red600,
                            selectedLabelColor = White,
                            containerColor = Zinc800,
                            labelColor = White,
                        ),
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@Composable
private fun EpisodeItemRow(
    ep: EpisodeUiState,
    seasonNum: Int,
    epIndex: Int,
    onPlay: () -> Unit,
    onToggleWatched: () -> Unit,
    onToggleExpanded: () -> Unit,
    onResetProgress: () -> Unit,
) {
    val epNum = ep.video.episode ?: ep.tmdbEpisode?.episodeNumber ?: (epIndex + 1)
    val epSeason = ep.video.season ?: seasonNum
    val epLabel = "S$epSeason:E$epNum"
    val epTitle = remember(ep.tmdbEpisode?.name, ep.video.cleanTitle, ep.video.name) {
        ep.tmdbEpisode?.name?.takeIf { it.isNotBlank() }
            ?: ep.video.cleanTitle?.takeIf { it.isNotBlank() }
            ?: TitleCleaner.getCleanTitle(ep.video.name)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Zinc900),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onToggleExpanded),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 100.dp, height = 56.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Zinc800)
                        .clickable(onClick = onPlay),
                ) {
                    val image = ep.tmdbEpisode?.stillUrl() ?: ep.fallbackImageUrl
                    if (image != null) {
                        val context = LocalContext.current
                        val imageRequest = remember(image) {
                            ImageRequest.Builder(context)
                                .data(image)
                                .allowHardware(true)
                                .crossfade(false)
                                .build()
                        }
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = ep.video.name,
                            placeholder = ColorPainter(Zinc700),
                            error = ColorPainter(Zinc800),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.action_play),
                        tint = White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .size(24.dp)
                            .align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(2.dp),
                    )
                    if (ep.progressPercent > 0f) {
                        LinearProgressIndicator(
                            progress = { ep.progressPercent },
                            color = Red600,
                            trackColor = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .align(Alignment.BottomCenter),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "$epLabel • $epTitle",
                        color = White,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when {
                            ep.isWatched -> {
                                Text(
                                    text = stringResource(R.string.status_watched),
                                    color = WatchedGreen,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            ep.progressPercent > 0f -> {
                                Text(
                                    text = stringResource(R.string.details_in_progress, (ep.progressPercent * 100).toInt()),
                                    color = Red400,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            else -> {
                                Text(
                                    text = stringResource(R.string.details_not_started),
                                    color = Zinc400,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        if (ep.durationMs > 0L) {
                            Text(
                                text = "• ${Formatters.formatDuration(ep.durationMs / 1000L)}",
                                color = Zinc300,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                IconButton(onClick = onToggleWatched) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = if (ep.isWatched) stringResource(R.string.details_mark_unwatched) else stringResource(R.string.details_mark_watched),
                        tint = if (ep.isWatched) WatchedGreen else Zinc300.copy(alpha = 0.4f),
                    )
                }

                IconButton(onClick = onToggleExpanded) {
                    Icon(
                        if (ep.isExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = stringResource(R.string.details_episode_info),
                        tint = White,
                    )
                }
            }

            AnimatedVisibility(visible = ep.isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    val overviewText = ep.tmdbEpisode?.overview?.takeIf { it.isNotBlank() } ?: stringResource(R.string.details_no_overview)
                    Text(text = overviewText, color = Zinc300, style = MaterialTheme.typography.bodySmall)
                    Spacer(modifier = Modifier.height(8.dp))

                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(containerColor = Red600),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.padding(bottom = 6.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.action_play), tint = White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_play), color = White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = stringResource(R.string.details_file, ep.video.fileName),
                        color = Zinc300.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        text = stringResource(R.string.details_size, Formatters.formatSize(ep.video.size)),
                        color = Zinc300.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (ep.progressPercent > 0f) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = onResetProgress,
                            colors = ButtonDefaults.buttonColors(containerColor = Zinc800),
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(stringResource(R.string.details_reset_progress), color = Red400, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
