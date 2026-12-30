package com.localstream.app.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localstream.app.R
import com.localstream.app.ui.theme.AppIcons
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc800
import com.localstream.app.ui.theme.Zinc900

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod", "LongParameterList")
@Composable
fun TracksSelectionSheet(
    audioTracks: List<AudioTrackUiState>,
    subtitleTracks: List<SubtitleTrackUiState>,
    subtitleOffsetMs: Long = 0L,
    isAudioBoostEnabled: Boolean = false,
    subtitleScale: Float = 1f,
    onSelectSubtitleScale: (Float) -> Unit = {},
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String?) -> Unit,
    onAdjustSubtitleOffset: (Long) -> Unit = {},
    onResetSubtitleOffset: () -> Unit = {},
    onToggleAudioBoost: (Boolean) -> Unit = {},
    onPickSubtitleFile: () -> Unit,
    onOpenOnlineSubtitles: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Zinc900,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(stringResource(R.string.player_audio_title), color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.player_boost), color = White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.player_boost_hint), color = Color.Gray, fontSize = 12.sp)
                }
                Switch(
                    checked = isAudioBoostEnabled,
                    onCheckedChange = onToggleAudioBoost,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = White,
                        checkedTrackColor = Red600,
                        uncheckedThumbColor = Color.Gray,
                        uncheckedTrackColor = Zinc800,
                    ),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (audioTracks.isEmpty()) {
                Text(stringResource(R.string.player_no_audio), color = Color.Gray, fontSize = 14.sp)
            } else {
                audioTracks.forEach { track ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = track.isSupported) { onSelectAudio(track.id) }
                            .padding(vertical = 6.dp),
                    ) {
                        RadioButton(
                            selected = track.isSelected,
                            enabled = track.isSupported,
                            onClick = { onSelectAudio(track.id) },
                            colors = RadioButtonDefaults.colors(selectedColor = Red600),
                        )
                        Text(track.label, color = if (track.isSupported) White else Color.Gray, fontSize = 14.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Text(stringResource(R.string.subtitles), color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectSubtitle(null) }
                    .padding(vertical = 6.dp),
            ) {
                RadioButton(
                    selected = subtitleTracks.none { it.isSelected },
                    onClick = { onSelectSubtitle(null) },
                    colors = RadioButtonDefaults.colors(selectedColor = Red600),
                )
                Text(stringResource(R.string.player_subtitles_off), color = White, fontSize = 14.sp)
            }

            subtitleTracks.forEach { track ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectSubtitle(track.id) }
                        .padding(vertical = 6.dp),
                ) {
                    RadioButton(
                        selected = track.isSelected,
                        onClick = { onSelectSubtitle(track.id) },
                        colors = RadioButtonDefaults.colors(selectedColor = Red600),
                    )
                    Text(
                        text = if (track.isExternal) stringResource(R.string.track_external, track.label) else track.label,
                        color = White,
                        fontSize = 14.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (subtitleTracks.any { it.isSelected }) {
                SubtitleOffsetControls(subtitleOffsetMs, onAdjustSubtitleOffset, onResetSubtitleOffset)
                Spacer(modifier = Modifier.height(12.dp))
                SubtitleScaleControls(subtitleScale, onSelectSubtitleScale)
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(
                    onClick = onPickSubtitleFile,
                    colors = ButtonDefaults.buttonColors(containerColor = Zinc800),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.player_local_file), color = White, fontSize = 12.sp)
                }

                Button(
                    onClick = onOpenOnlineSubtitles,
                    colors = ButtonDefaults.buttonColors(containerColor = Red600),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(AppIcons.CloudDownload, contentDescription = null, tint = White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_opensubtitles_title), color = White, fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

private val SUBTITLE_SCALES = listOf(
    R.string.size_small to 0.8f,
    R.string.size_normal to 1f,
    R.string.size_large to 1.3f,
    R.string.size_very_large to 1.6f,
)

@Composable
private fun SubtitleScaleControls(scale: Float, onSelectScale: (Float) -> Unit) {
    Text(stringResource(R.string.player_subtitle_size), color = White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        SUBTITLE_SCALES.forEach { (labelId, value) ->
            FilterChip(
                selected = scale == value,
                onClick = { onSelectScale(value) },
                label = { Text(stringResource(labelId)) },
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

@Composable
private fun SubtitleOffsetControls(
    subtitleOffsetMs: Long,
    onAdjustSubtitleOffset: (Long) -> Unit,
    onResetSubtitleOffset: () -> Unit,
) {
    Column {
        Text(stringResource(R.string.player_subtitle_sync), color = White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedButton(
                onClick = { onAdjustSubtitleOffset(-500L) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = White, containerColor = Zinc800),
                modifier = Modifier.weight(1f),
            ) {
                Text("-0.5s", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { onAdjustSubtitleOffset(-100L) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = White, containerColor = Zinc800),
                modifier = Modifier.weight(1f),
            ) {
                Text("-0.1s", fontSize = 12.sp)
            }
            Text(
                text = "${if (subtitleOffsetMs >= 0) "+$subtitleOffsetMs" else "$subtitleOffsetMs"}ms",
                color = Red400,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable(
                        enabled = subtitleOffsetMs != 0L,
                        onClickLabel = stringResource(R.string.player_reset_zero),
                        onClick = onResetSubtitleOffset,
                    )
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 4.dp),
            )
            OutlinedButton(
                onClick = { onAdjustSubtitleOffset(100L) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = White, containerColor = Zinc800),
                modifier = Modifier.weight(1f),
            ) {
                Text("+0.1s", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { onAdjustSubtitleOffset(500L) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = White, containerColor = Zinc800),
                modifier = Modifier.weight(1f),
            ) {
                Text("+0.5s", fontSize = 12.sp)
            }
        }
    }
}
