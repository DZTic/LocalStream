package com.localstream.app.ui.permission

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localstream.app.R
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc900

/**
 * Prévient que l'app ne voit que les vidéos choisies (Android 14+). Le retour du sélecteur
 * déclenche `ON_RESUME`, qui relance le scan si la sélection a changé.
 */
@Composable
fun PartialAccessBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
            .background(Zinc900, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, top = 12.dp, end = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.partial_access_title),
            color = White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
        Row {
            TextButton(onClick = { launcher.launch(StoragePermissions.required) }) {
                Text(text = stringResource(R.string.partial_access_edit), color = Red400, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = { openAppSettings(context) }) {
                Text(text = stringResource(R.string.partial_access_allow_all), color = Red400, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Réglages système de l'app : seul endroit où passer d'un accès partiel à un accès complet. */
fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )
}
