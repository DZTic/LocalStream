package com.localstream.app.data.local

import com.localstream.app.domain.SubtitleEncoding
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.AttachedSubtitle
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Copie un sous-titre de l'appareil dans le cache, converti en UTF-8, seul encodage lu par ExoPlayer. */
class SubtitleImporter(
    private val cache: SubtitleCache,
    private val displayName: (String) -> String? = { null },
    private val openStream: (String) -> InputStream?,
) {

    /** Fichier choisi par l'utilisateur. Null s'il est illisible, vide ou trop gros pour être un sous-titre. */
    fun importPicked(uri: String): AttachedSubtitle? {
        val name = displayName(uri) ?: uri.substringAfterLast('/')
        return importFile(uri, name)?.let { AttachedSubtitle(label = name, uri = it) }
    }

    /** Renvoie l'adresse `file://` de la copie, ou null si le fichier est vide, illisible ou trop gros. */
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
        openStream(uri)?.use(::readLimited)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    /** S'arrête à [MAX_FILE_BYTES] : une vidéo choisie par erreur n'est pas chargée en mémoire. */
    private fun readLimited(stream: InputStream): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = stream.read(buffer)
        while (count >= 0 && output.size() <= MAX_FILE_BYTES) {
            output.write(buffer, 0, count)
            count = stream.read(buffer)
        }
        return output.takeIf { it.size() <= MAX_FILE_BYTES }?.toByteArray()
    }

    companion object {
        const val MAX_FILE_BYTES = 10 * 1024 * 1024

        /** Types proposés par le sélecteur : les sous-titres sont souvent déclarés en texte ou sans type. */
        val PICKER_MIME_TYPES = arrayOf("application/x-subrip", "text/*", "application/octet-stream")
    }
}
