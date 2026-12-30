package com.localstream.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import com.localstream.app.R
import com.localstream.app.ui.theme.AppIcons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.localstream.app.LocalStreamApplication
import com.localstream.app.domain.VideoUiSelectors
import com.localstream.app.domain.model.PlaylistInfo
import com.localstream.app.domain.model.VideoDisplayData
import com.localstream.app.ui.components.TopBar
import com.localstream.app.ui.components.UndoSnackbarHost
import com.localstream.app.ui.components.VideoCard
import com.localstream.app.ui.playlists.PlaylistEntry
import com.localstream.app.ui.playlists.PlaylistsViewModel
import com.localstream.app.ui.theme.Black
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc400
import com.localstream.app.ui.theme.Zinc800
import com.localstream.app.ui.theme.Zinc900

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun PlaylistsScreen(
    onLogoClick: () -> Unit = {},
    onSearchClick: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onOpenDetails: (String) -> Unit = {},
    onPlayAll: (List<String>) -> Unit = {},
) {
    val context = LocalContext.current
    val container = (context.applicationContext as LocalStreamApplication).container
    val viewModel: PlaylistsViewModel = viewModel(factory = PlaylistsViewModel.factory(container))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = Zinc900,
            title = { Text(stringResource(R.string.playlist_new_dialog), color = White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text(stringResource(R.string.playlist_name), color = White.copy(alpha = 0.5f)) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = White,
                        unfocusedTextColor = White,
                        focusedBorderColor = Red600,
                        unfocusedBorderColor = White.copy(alpha = 0.3f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newPlaylistName.isNotBlank()) {
                            viewModel.createPlaylist(newPlaylistName)
                            newPlaylistName = ""
                            showCreateDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Red600),
                ) {
                    Text(stringResource(R.string.action_create), color = White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text(stringResource(R.string.action_cancel), color = White)
                }
            },
        )
    }

    BackHandler(enabled = uiState.selectedPlaylist != null) { viewModel.selectPlaylist(null) }

    Box(modifier = Modifier.fillMaxSize().background(Black)) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(
                solid = true,
                showSearch = true,
                isFetchingMetadata = false,
                onLogoClick = onLogoClick,
                onSearchClick = onSearchClick,
                onSettingsClick = onSettingsClick,
            )
            val selected = uiState.selectedPlaylist
            if (selected != null) {
                PlaylistHeader(
                    playlist = selected,
                    unavailableCount = uiState.entries.count { !it.isAvailable },
                    canPlay = uiState.entries.any { it.isAvailable },
                    onBack = { viewModel.selectPlaylist(null) },
                    onPlayAll = { onPlayAll(uiState.playQueue) },
                    onDelete = { viewModel.deletePlaylist(selected) },
                )
                PlaylistContent(
                    entries = uiState.entries,
                    displayData = uiState.displayData,
                    onOpenDetails = onOpenDetails,
                    onMove = { name, toIndex -> viewModel.moveInPlaylist(selected.id, name, toIndex) },
                    onRemove = { name -> viewModel.removeFromPlaylist(selected.id, name) },
                )
            } else {
                PlaylistsOverview(
                    playlists = uiState.playlists,
                    onCreate = { showCreateDialog = true },
                    onSelect = { viewModel.selectPlaylist(it.id) },
                )
            }
        }
        UndoSnackbarHost(viewModel.undoableActions, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun PlaylistHeader(
    playlist: PlaylistInfo,
    unavailableCount: Int,
    canPlay: Boolean,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = White)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                color = White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = listOfNotNull(
                    titleCount(playlist.videoNames.size),
                    pluralStringResource(R.plurals.titles_not_found, unavailableCount, unavailableCount)
                        .takeIf { unavailableCount > 0 },
                ).joinToString(", "),
                color = White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = onPlayAll,
            enabled = canPlay,
            colors = ButtonDefaults.buttonColors(
                containerColor = White,
                contentColor = Black,
                disabledContainerColor = Zinc800,
                disabledContentColor = Zinc400,
            ),
            shape = RoundedCornerShape(4.dp),
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Text(stringResource(R.string.playlist_play_all), fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.playlist_delete), tint = Red400)
        }
    }
}

@Composable
private fun PlaylistContent(
    entries: List<PlaylistEntry>,
    displayData: VideoDisplayData,
    onOpenDetails: (String) -> Unit,
    onMove: (name: String, toIndex: Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (entries.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.playlist_empty), color = White.copy(alpha = 0.6f))
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 110.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(16.dp),
    ) {
        itemsIndexed(
            items = entries,
            key = { _, entry -> entry.name },
            contentType = { _, _ -> "video_card" },
        ) { index, entry ->
            VideoCard(
                video = entry.video,
                posterUrl = VideoUiSelectors.posterUrl(entry.video, displayData),
                isWatched = VideoUiSelectors.isWatched(entry.video, displayData),
                progress = VideoUiSelectors.progressOf(entry.video, displayData),
                episodeLabel = VideoUiSelectors.activeEpisodeLabel(entry.video, displayData),
                showResetProgress = false,
                onClick = { onOpenDetails(entry.name) },
                onResetProgress = {},
                modifier = Modifier.graphicsLayer { alpha = if (entry.isAvailable) 1f else 0.5f },
                cornerAction = {
                    PlaylistEntryMenu(
                        title = VideoUiSelectors.displayTitle(entry.video),
                        canMoveBefore = index > 0,
                        canMoveAfter = index < entries.lastIndex,
                        onMoveTo = { offset -> onMove(entry.name, index + offset) },
                        onRemove = { onRemove(entry.name) },
                    )
                },
            )
        }
    }
}

@Composable
private fun PlaylistEntryMenu(
    title: String,
    canMoveBefore: Boolean,
    canMoveAfter: Boolean,
    onMoveTo: (offset: Int) -> Unit,
    onRemove: () -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }
    IconButton(onClick = { isExpanded = true }) {
        Icon(
            Icons.Filled.MoreVert,
            contentDescription = stringResource(R.string.playlist_options, title),
            tint = White,
            modifier = Modifier
                .background(Black.copy(alpha = 0.6f), CircleShape)
                .padding(4.dp),
        )
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }, containerColor = Zinc800) {
            @Composable
            fun MenuItem(label: String, action: () -> Unit) = DropdownMenuItem(
                text = { Text(label, color = White) },
                onClick = {
                    isExpanded = false
                    action()
                },
            )
            if (canMoveBefore) MenuItem(stringResource(R.string.playlist_move_before)) { onMoveTo(-1) }
            if (canMoveAfter) MenuItem(stringResource(R.string.playlist_move_after)) { onMoveTo(1) }
            MenuItem(stringResource(R.string.playlist_remove), onRemove)
        }
    }
}

@Composable
private fun titleCount(count: Int): String = pluralStringResource(R.plurals.title_count, count, count)

@Composable
private fun PlaylistsOverview(
    playlists: List<PlaylistInfo>,
    onCreate: () -> Unit,
    onSelect: (PlaylistInfo) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = stringResource(R.string.playlists_title),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Button(
            onClick = onCreate,
            colors = ButtonDefaults.buttonColors(containerColor = Red600),
            shape = RoundedCornerShape(4.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Text(stringResource(R.string.playlist_new_button), modifier = Modifier.padding(start = 4.dp))
        }
    }

    if (playlists.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.playlists_empty), color = White.copy(alpha = 0.6f))
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 150.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            items(
                items = playlists,
                key = { it.id },
                contentType = { "playlist_card" },
            ) { playlist ->
                PlaylistCard(
                    playlist = playlist,
                    onClick = { onSelect(playlist) },
                )
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun PlaylistCard(
    playlist: PlaylistInfo,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Zinc900),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .background(Zinc800, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.PlaylistPlay,
                    contentDescription = null,
                    tint = Red600,
                    modifier = Modifier.height(40.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = playlist.name,
                color = White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = titleCount(playlist.videoNames.size),
                color = White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
