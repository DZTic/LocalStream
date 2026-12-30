package com.localstream.app.ui.components

/** Suppression déjà faite, que l'utilisateur peut encore annuler. */
class UndoableAction(val message: String, val undo: () -> Unit)
