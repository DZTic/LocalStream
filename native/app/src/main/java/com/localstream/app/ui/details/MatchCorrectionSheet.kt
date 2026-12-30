package com.localstream.app.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.localstream.app.R
import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.ui.asString
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc400
import com.localstream.app.ui.theme.Zinc800
import com.localstream.app.ui.theme.Zinc900

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchCorrectionSheet(
    fileName: String,
    uiState: MatchCorrectionUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onChoose: (TmdbMetadata) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Zinc900,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.match_title),
                color = White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(text = fileName, color = Zinc400, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                label = { Text(stringResource(R.string.match_exact_title)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                trailingIcon = {
                    IconButton(onClick = onSearch) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.action_search), tint = White)
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = White,
                    unfocusedTextColor = White,
                    focusedBorderColor = Red600,
                    unfocusedBorderColor = Zinc400,
                    focusedLabelColor = White,
                    unfocusedLabelColor = Zinc400,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (uiState.isLoading) LinearProgressIndicator(color = Red600, modifier = Modifier.fillMaxWidth())
            uiState.error?.let { Text(text = it.asString(), color = Red400) }
            if (uiState.results?.isEmpty() == true) {
                Text(text = stringResource(R.string.match_none), color = Zinc400)
            }
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(uiState.results.orEmpty(), key = { "${it.mediaType}_${it.tmdbId}" }) { match ->
                    MatchRow(match, isEnabled = !uiState.isLoading, onClick = { onChoose(match) })
                }
            }
        }
    }
}

@Composable
private fun MatchRow(match: TmdbMetadata, isEnabled: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isEnabled, onClickLabel = stringResource(R.string.action_choose), onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        AsyncImage(
            model = match.posterUrl(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 48.dp, height = 72.dp)
                .background(Zinc800),
        )
        Column {
            Text(text = match.title.orEmpty(), color = White, fontWeight = FontWeight.Bold)
            val type = if (match.mediaType == "tv") stringResource(R.string.type_series) else stringResource(R.string.type_movie)
            val year = match.releaseDate.orEmpty().take(4)
            Text(
                text = listOf(type, year).filter { it.isNotEmpty() }.joinToString(" • "),
                color = Zinc400,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
