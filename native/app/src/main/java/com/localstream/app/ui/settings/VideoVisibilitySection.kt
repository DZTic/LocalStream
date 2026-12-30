package com.localstream.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localstream.app.R
import com.localstream.app.domain.Formatters
import com.localstream.app.ui.theme.AppIcons
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc800
import com.localstream.app.ui.theme.Zinc900

@Composable
fun VideoVisibilitySection(viewModel: VideoVisibilityViewModel, modifier: Modifier = Modifier) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var isSheetVisible by remember { mutableStateOf(false) }

    Card(colors = CardDefaults.cardColors(containerColor = Zinc900), modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.VisibilityOff, contentDescription = null, tint = Red600)
                Text(
                    text = stringResource(R.string.settings_visibility_title),
                    color = White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Text(
                text = stringResource(R.string.settings_visibility_description),
                color = White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = { isSheetVisible = true },
                colors = ButtonDefaults.buttonColors(containerColor = Zinc800),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(stringResource(R.string.settings_visibility_manage), color = White)
            }
        }
    }

    if (isSheetVisible) {
        VideoVisibilitySheet(
            uiState = uiState,
            onSetVisible = viewModel::setVisible,
            onDismiss = { isSheetVisible = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoVisibilitySheet(
    uiState: VideoVisibilityUiState,
    onSetVisible: (ManagedVideo, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var showHidden by remember { mutableStateOf(false) }
    val videos = if (showHidden) uiState.hidden else uiState.shown

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Zinc900,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VisibilityChip(
                    label = stringResource(R.string.settings_visibility_shown, uiState.shown.size),
                    isSelected = !showHidden,
                    onClick = { showHidden = false },
                )
                VisibilityChip(
                    label = stringResource(R.string.settings_visibility_hidden, uiState.hidden.size),
                    isSelected = showHidden,
                    onClick = { showHidden = true },
                )
            }
            if (videos.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_visibility_empty),
                    color = White.copy(alpha = 0.7f),
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
            LazyColumn(modifier = Modifier.heightIn(max = 520.dp).padding(vertical = 12.dp)) {
                items(videos, key = { it.path }) { video ->
                    ManagedVideoRow(
                        video = video,
                        isShown = !showHidden,
                        onToggle = { onSetVisible(video, showHidden) },
                    )
                }
            }
        }
    }
}

@Composable
private fun VisibilityChip(label: String, isSelected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = Red600,
            selectedLabelColor = White,
            containerColor = Zinc800,
            labelColor = White,
        ),
    )
}

@Composable
private fun ManagedVideoRow(video: ManagedVideo, isShown: Boolean, onToggle: () -> Unit) {
    val duration = if (video.durationSec > 0L) {
        Formatters.formatDuration(video.durationSec)
    } else {
        stringResource(R.string.duration_unknown)
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                text = video.name,
                color = White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$duration • ${video.folder}",
                color = White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onToggle) {
            Text(
                text = stringResource(
                    if (isShown) R.string.settings_visibility_hide else R.string.settings_visibility_show,
                ),
                color = White,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
