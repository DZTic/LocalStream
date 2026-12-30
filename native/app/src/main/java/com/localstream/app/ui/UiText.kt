package com.localstream.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/** Texte choisi hors de l'interface (ViewModel, lecteur), traduit seulement au moment de l'afficher. */
sealed interface UiText {

    /** Texte identique dans toutes les langues. */
    data class Raw(val value: String) : UiText

    data class Resource(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
}

fun uiText(@StringRes id: Int, vararg args: Any): UiText = UiText.Resource(id, args.toList())

@Suppress("SpreadOperator")
fun UiText.resolve(context: Context): String = when (this) {
    is UiText.Raw -> value
    is UiText.Resource -> {
        val resolved = args.map { if (it is UiText) it.resolve(context) else it }
        if (resolved.isEmpty()) context.getString(id) else context.getString(id, *resolved.toTypedArray())
    }
}

@Composable
fun UiText.asString(): String {
    // Relit le texte quand la langue change.
    LocalConfiguration.current
    return resolve(LocalContext.current)
}
