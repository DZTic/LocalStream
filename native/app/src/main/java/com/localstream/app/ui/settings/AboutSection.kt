package com.localstream.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.localstream.app.BuildConfig
import com.localstream.app.R
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc400
import com.localstream.app.ui.theme.Zinc900

/** Texte long ouvert depuis « À propos ». */
private enum class AboutPage(val title: Int, val text: Int) {
    PRIVACY(R.string.about_privacy_title, R.string.about_privacy_text),
    LICENSES(R.string.about_licenses_title, R.string.about_licenses_text),
}

/** Version, crédits exigés par TMDB et OpenSubtitles, confidentialité et licences. */
@Composable
fun AboutSection(modifier: Modifier = Modifier) {
    var openPage by remember { mutableStateOf<AboutPage?>(null) }

    Card(colors = CardDefaults.cardColors(containerColor = Zinc900), modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = Red600)
                Text(
                    text = stringResource(R.string.about_title),
                    color = White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Text(text = stringResource(R.string.about_version, BuildConfig.VERSION_NAME), color = Zinc400)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_tmdb), contentDescription = "TMDB")
                Text(
                    text = stringResource(R.string.about_tmdb_notice),
                    color = White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            Text(
                text = stringResource(R.string.about_opensubtitles_notice),
                color = White,
                style = MaterialTheme.typography.bodyMedium,
            )
            AboutPage.entries.forEach { page ->
                TextButton(onClick = { openPage = page }) {
                    Text(text = stringResource(page.title), color = Red400, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    openPage?.let { page ->
        AlertDialog(
            onDismissRequest = { openPage = null },
            containerColor = Zinc900,
            title = { Text(stringResource(page.title), color = White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = stringResource(page.text),
                    color = White,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { openPage = null }) { Text(stringResource(R.string.action_close), color = White) }
            },
        )
    }
}
