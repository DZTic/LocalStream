package com.localstream.app.ui.permission

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Permissions de lecture du stockage requises par le scan MediaStore (Phase 3) :
 * `READ_MEDIA_VIDEO` à partir d'Android 13 (API 33), `READ_EXTERNAL_STORAGE` avant.
 */
object StoragePermissions {

    val required: Array<String>
        get() = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            else ->
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    fun hasStoragePermission(context: Context): Boolean = access(context) != StorageAccess.DENIED

    fun access(context: Context): StorageAccess = resolveAccess(Build.VERSION.SDK_INT) { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    internal fun resolveAccess(sdk: Int, isGranted: (String) -> Boolean): StorageAccess {
        val fullAccess = if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return when {
            isGranted(fullAccess) -> StorageAccess.FULL
            sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> StorageAccess.PARTIAL
            else -> StorageAccess.DENIED
        }
    }
}

/** [PARTIAL] : Android 14+, seules les vidéos choisies par l'utilisateur sont visibles. */
enum class StorageAccess { FULL, PARTIAL, DENIED }
