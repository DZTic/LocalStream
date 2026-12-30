package com.localstream.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import com.localstream.app.R
import com.localstream.app.domain.model.EpisodeLabel
import com.localstream.app.ui.theme.AppIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.localstream.app.domain.Formatters
import com.localstream.app.domain.VideoUiSelectors
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.Red600
import com.localstream.app.ui.theme.Zinc400
import com.localstream.app.ui.theme.Zinc700
import com.localstream.app.ui.theme.Zinc800

private val WatchedGreen = Color(0xFF16A34A) // green-600 Tailwind
private val ProgressTrack = Color(0xFF52525B) // zinc-600 Tailwind
private val CardShape = RoundedCornerShape(6.dp)
private val BadgeShape = RoundedCornerShape(4.dp)

/**
 * Carte d'affiche vidéo (équivalent Compose de `VideoCard.tsx`) :
 * vignette 2/3, badge résolution, badge Série/Saga, coche verte "vu",
 * barre de progression rouge, bouton reset de progression optionnel.
 *
 * Les contenus vus sont atténués (opacité + désaturation), comme sur le web.
 */
@Suppress("LongParameterList", "LongMethod", "FunctionNaming")
@Composable
fun VideoCard(
    video: VideoItem,
    posterUrl: String?,
    isWatched: Boolean,
    progress: Double,
    showResetProgress: Boolean,
    onClick: () -> Unit,
    onResetProgress: () -> Unit,
    modifier: Modifier = Modifier,
    episodeLabel: EpisodeLabel? = null,
    /** Bouton propre à l'écran, dans le coin bas droit de l'affiche. */
    cornerAction: (@Composable () -> Unit)? = null,
) {
    val title = localizedTitle(
        video.cleanTitle ?: remember(video.name, video.seriesName, video.isSeriesGroup) {
            VideoUiSelectors.displayTitle(video)
        },
    )
    val resolution = if (video.resolution.isNotEmpty()) {
        video.resolution
    } else {
        remember(video.name) { Formatters.getResolution(video.name) }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(CardShape)
                .background(Zinc800)
                .clickable(onClick = onClick),
        ) {
            PosterImage(
                posterUrl = posterUrl,
                title = title,
                isWatched = isWatched,
            )

            // Badge type (Série / Saga) — coin haut gauche.
            if (video.isSeriesGroup) {
                val badgeText = if (video.isTvSeries) stringResource(R.string.type_series) else stringResource(R.string.type_saga)
                Badge(
                    text = badgeText,
                    background = Red600,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                )
            }

            // Coche "vu" — coin haut droit.
            if (isWatched) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(18.dp)
                        .background(WatchedGreen, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = stringResource(R.string.status_watched),
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }

            // Badge résolution — coin bas gauche.
            if (resolution.isNotEmpty()) {
                Badge(
                    text = resolution,
                    background = Color.Black.copy(alpha = 0.7f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                )
            }

            // Bouton reset progression — coin bas droit (row "Continuer la lecture").
            if (showResetProgress && progress > 0.0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onResetProgress)
                        .padding(10.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Replay,
                        contentDescription = stringResource(R.string.card_reset_progress),
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            cornerAction?.let { action ->
                Box(modifier = Modifier.align(Alignment.BottomEnd)) { action() }
            }

            ProgressBar(progress, modifier = Modifier.align(Alignment.BottomStart))
        }

        // Titre sous la vignette.
        Text(
            text = title,
            color = Zinc400,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
        )

        if (video.isSeriesGroup && episodeLabel != null) {
            Text(
                text = episodeLabel.asString(),
                color = if (episodeLabel.state == EpisodeLabel.State.IN_PROGRESS) Red400 else Zinc400,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
            )
        }
    }
}

/** Barre de progression rouge, en bas de la vignette d'une vidéo commencée. */
@Composable
private fun ProgressBar(progress: Double, modifier: Modifier = Modifier) {
    if (progress <= 0.0 || progress >= 100.0) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(ProgressTrack),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth((progress / 100.0).toFloat().coerceIn(0f, 1f))
                .height(4.dp)
                .background(Red600),
        )
    }
}

/** Affiche Coil, ou placeholder zinc-800 avec le titre nettoyé (comme le web). */
@Suppress("FunctionNaming")
@Composable
private fun PosterImage(
    posterUrl: String?,
    title: String,
    isWatched: Boolean,
) {
    if (posterUrl != null) {
        val context = LocalContext.current
        val imageRequest = remember(posterUrl) {
            ImageRequest.Builder(context)
                .data(posterUrl)
                .size(width = 300, height = 450)
                .precision(Precision.INEXACT)
                .memoryCacheKey(posterUrl)
                .diskCacheKey(posterUrl)
                .allowHardware(true)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = imageRequest,
            contentDescription = title,
            placeholder = ColorPainter(Zinc700),
            error = ColorPainter(Zinc800),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (isWatched) 0.5f else 1f },
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (isWatched) 0.5f else 1f }
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                color = Zinc400,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun Badge(
    text: String,
    background: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        color = Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .background(background, BadgeShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
