package com.localstream.app.ui.components

import com.localstream.app.ui.UiText

/** Suppression déjà faite, que l'utilisateur peut encore annuler. */
class UndoableAction(val message: UiText, val undo: () -> Unit)
