package com.localstream.app.data.local

import com.localstream.app.domain.SubtitleEncoding
import com.localstream.app.domain.VideoNameParser
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Copie un sous-titre de l'appareil dans le cache, converti en UTF-8, seul encodage lu par ExoPlayer. */
class SubtitleImporter(
    private val cache: SubtitleCache,
    private val openStream: (String) -> InputStream?,
) {

    /** Renvoie l'adresse `file://` de la copie, ou null si le fichier est vide ou illisible. */
    fun importFile(uri: String, fileName: String): String? {
        val bytes = read(uri)
        if (bytes == null || bytes.isEmpty()) return null
        val extension = if (VideoNameParser.SUBTITLE_EXT_REGEX.containsMatchIn(fileName)) {
            fileName.substringAfterLast('.').lowercase()
        } else {
            "srt"
        }
        // Nom stable : rouvrir la même vidéo remplace la copie au lieu d'en ajouter une.
        val id = "local_${UUID.nameUUIDFromBytes(uri.toByteArray())}"
        return "file://${cache.store(id, SubtitleEncoding.toUtf8(bytes), extension).absolutePath}"
    }

    private fun read(uri: String): ByteArray? = try {
        openStream(uri)?.use { it.readBytes() }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
