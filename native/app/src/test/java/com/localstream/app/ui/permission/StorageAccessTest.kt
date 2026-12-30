package com.localstream.app.ui.permission

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageAccessTest {

    private fun access(sdk: Int, vararg granted: String) = StoragePermissions.resolveAccess(sdk) { it in granted }

    @Test
    fun `selected videos only is a partial access on Android 14`() {
        val selected = Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        assertEquals(StorageAccess.PARTIAL, access(34, selected))
        assertEquals(StorageAccess.FULL, access(34, selected, Manifest.permission.READ_MEDIA_VIDEO))
        assertEquals(StorageAccess.DENIED, access(34))
        assertEquals(StorageAccess.DENIED, access(33, selected))
    }

    @Test
    fun `older versions rely on the storage permission`() {
        assertEquals(StorageAccess.FULL, access(30, Manifest.permission.READ_EXTERNAL_STORAGE))
        assertEquals(StorageAccess.DENIED, access(30))
    }
}
