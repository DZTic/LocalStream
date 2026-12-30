package com.localstream.app.ui.components

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.localstream.app.R
import com.localstream.app.ui.resolve
import com.localstream.app.ui.theme.Red400
import com.localstream.app.ui.theme.White
import com.localstream.app.ui.theme.Zinc800
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** Propose « Annuler » pendant quelques secondes après chaque suppression. */
@Composable
fun UndoSnackbarHost(actions: Flow<UndoableAction>, modifier: Modifier = Modifier) {
    val hostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(actions, context) {
        actions.collectLatest { action ->
            val result = hostState.showSnackbar(
                message = action.message.resolve(context),
                actionLabel = context.getString(R.string.action_cancel),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) action.undo()
        }
    }
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        Snackbar(snackbarData = data, containerColor = Zinc800, contentColor = White, actionColor = Red400)
    }
}
