package com.localstream.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localstream.app.R
import com.localstream.app.domain.ContentLanguage
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc900
import java.util.Locale

/** Langue des affiches et résumés, et celle des sous-titres cherchés en ligne. */
@Composable
fun LanguageSection(viewModel: SettingsViewModel) {
    val metadataLanguage by viewModel.metadataLanguage.collectAsStateWithLifecycle()
    val subtitleLanguage by viewModel.subtitleLanguage.collectAsStateWithLifecycle()

    Card(colors = CardDefaults.cardColors(containerColor = Zinc900), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_language_title),
                color = White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            LanguagePicker(
                label = stringResource(R.string.settings_language_metadata),
                choice = metadataLanguage,
                onSelect = viewModel::setMetadataLanguage,
            )
            LanguagePicker(
                label = stringResource(R.string.settings_language_subtitles),
                choice = subtitleLanguage,
                onSelect = viewModel::setSubtitleLanguage,
            )
            Text(
                text = stringResource(R.string.settings_language_hint),
                color = White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun LanguagePicker(label: String, choice: String, onSelect: (String) -> Unit) {
    var isExpanded by remember { mutableStateOf(false) }
    Text(text = label, color = White, style = MaterialTheme.typography.bodyMedium)
    Box {
        OutlinedButton(onClick = { isExpanded = true }, shape = RoundedCornerShape(4.dp)) {
            Text(text = languageName(choice), color = White, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = White)
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            (listOf(ContentLanguage.SYSTEM) + ContentLanguage.OPTIONS).forEach { option ->
                DropdownMenuItem(
                    text = { Text(languageName(option)) },
                    onClick = {
                        isExpanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun languageName(choice: String): String {
    LocalConfiguration.current
    if (choice != ContentLanguage.SYSTEM) return ContentLanguage.displayName(choice)
    val systemLanguage = ContentLanguage.displayName(ContentLanguage.resolve(choice, Locale.getDefault()))
    return stringResource(R.string.settings_language_system, systemLanguage)
}
