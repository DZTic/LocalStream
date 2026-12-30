package com.localstream.app.data.scanner

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import com.localstream.app.domain.Formatters
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.VideoGrouper
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.SubtitleEntry
import com.localstream.app.domain.model.VideoItem
import java.io.File

/**
 * Implémentation du scanner basée sur le [MediaStore] Android avec repli sur le système de fichiers.
 */
class MediaStoreScanner(
    private val context: Context? = null,
    private val customDirectories: List<File> = emptyList()
) : MediaScanner {

    override fun scanVideoFiles(): List<VideoItem> {
        return scanVideoFilesPaged(pageSize = DEFAULT_PAGE_SIZE)
    }

    override fun scanVideoFiles(onBatchScanned: (List<VideoItem>) -> Unit): List<VideoItem> =
        scanVideoFilesPaged(onBatchScanned = onBatchScanned)

    fun scanVideoFilesPaged(
        pageSize: Int = DEFAULT_PAGE_SIZE,
        onBatchScanned: ((List<VideoItem>) -> Unit)? = null,
    ): List<VideoItem> {
        require(pageSize > 0)
        val resolver = context?.contentResolver ?: return scanVideoFilesFromFileSystem(pageSize, onBatchScanned)
        val videos = mutableListOf<VideoItem>()

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
        )

        var offset = 0
        var hasMore = true

        while (hasMore) {
            val (batch, rowCount) = fetchVideoBatch(resolver, projection, pageSize, offset)
            if (batch.isNotEmpty()) {
                videos.addAll(batch)
                onBatchScanned?.invoke(batch)
            }
            if (rowCount < pageSize || rowCount == 0) {
                hasMore = false
            } else {
                offset += pageSize
            }
        }

        return if (videos.isNotEmpty()) videos else scanVideoFilesFromFileSystem(pageSize, onBatchScanned)
    }

    override fun listVideoSizes(): Map<String, Long>? {
        val cursor = context?.contentResolver?.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media.DATA, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE),
            VIDEO_SELECTION,
            null,
            null,
        ) ?: return null
        return cursor.use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val path = c.getString(0).orEmpty()
                    val name = c.getString(1) ?: File(path).name
                    if (VideoNameParser.VIDEO_EXT_REGEX.containsMatchIn(name)) put(path, c.getLong(2))
                }
            }
        }
    }

    private fun fetchVideoBatch(
        resolver: android.content.ContentResolver,
        projection: Array<String>,
        pageSize: Int,
        offset: Int,
    ): Pair<List<VideoItem>, Int> {
        val batch = mutableListOf<VideoItem>()
        var rowsInBatch = 0

        val cursor = queryVideoPage(resolver, projection, pageSize, offset)

        cursor?.use { c ->
            val indices = VideoCursorIndices(
                id = c.getColumnIndex(MediaStore.Video.Media._ID),
                data = c.getColumnIndex(MediaStore.Video.Media.DATA),
                name = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME),
                size = c.getColumnIndex(MediaStore.Video.Media.SIZE),
                dur = c.getColumnIndex(MediaStore.Video.Media.DURATION),
                date = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED),
                mime = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE),
                width = c.getColumnIndex(MediaStore.Video.Media.WIDTH),
                height = c.getColumnIndex(MediaStore.Video.Media.HEIGHT),
            )
            while (c.moveToNext()) {
                rowsInBatch++
                parseVideoFromCursor(c, indices)?.let { batch.add(withParsedName(it)) }
            }
        }

        return Pair(batch, rowsInBatch)
    }

    /**
     * Requête paginée (tri + LIMIT/OFFSET) sur MediaStore.
     *
     * Depuis Android 10/11, `MediaProvider` valide strictement la grammaire SQL du
     * paramètre `sortOrder` et rejette tout token comme `LIMIT`/`OFFSET` injecté
     * manuellement dans la chaîne (`IllegalArgumentException: Invalid token LIMIT`).
     * À partir de l'API 30, on utilise donc l'API `Bundle` (`QUERY_ARG_LIMIT` /
     * `QUERY_ARG_OFFSET`), seule méthode officiellement supportée pour paginer une
     * requête MediaStore. En dessous de l'API 30, la pagination native n'est pas
     * fiable : on trie sans LIMIT et on charge tout en un seul appel (l'appelant
     * détecte la fin via `rowCount < pageSize`, donc `hasMore` repasse à `false`
     * après ce premier lot).
     */
    private fun queryVideoPage(
        resolver: android.content.ContentResolver,
        projection: Array<String>,
        pageSize: Int,
        offset: Int,
    ): Cursor? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val queryArgs = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, VIDEO_SELECTION)
                putStringArray(
                    ContentResolver.QUERY_ARG_SORT_COLUMNS,
                    arrayOf(MediaStore.Video.Media.DATE_MODIFIED),
                )
                putInt(
                    ContentResolver.QUERY_ARG_SORT_DIRECTION,
                    ContentResolver.QUERY_SORT_DIRECTION_DESCENDING,
                )
                putInt(ContentResolver.QUERY_ARG_LIMIT, pageSize)
                putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
            }
            resolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, queryArgs, null)
        } else {
            if (offset > 0) return null
            val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            resolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, VIDEO_SELECTION, null, sortOrder)
        }
    }

    private fun parseVideoFromCursor(c: Cursor, idx: VideoCursorIndices): VideoItem? {
        val id = c.longOrZero(idx.id)
        val path = if (idx.data >= 0) c.getString(idx.data) ?: "" else ""
        val name = if (idx.name >= 0) c.getString(idx.name) ?: File(path).name else File(path).name
        val size = c.longOrZero(idx.size)
        val durationMs = c.longOrZero(idx.dur)
        val lastModifiedSec = c.longOrZero(idx.date)
        val mimeType = if (idx.mime >= 0) c.getString(idx.mime) ?: "video/mp4" else "video/mp4"

        if (name.isEmpty() || !VideoNameParser.VIDEO_EXT_REGEX.containsMatchIn(name)) return null

        return VideoItem(
            url = "content://media/external/video/media/$id",
            name = name,
            type = mimeType,
            size = size,
            path = path,
            lastModified = if (lastModifiedSec > 0) lastModifiedSec * 1000L else System.currentTimeMillis(),
            duration = durationMs / 1000L,
            mediaStoreId = id.takeIf { it > 0L },
            resolution = Formatters.getResolution(
                width = c.longOrZero(idx.width).toInt(),
                height = c.longOrZero(idx.height).toInt(),
            ),
        )
    }

    /**
     * Analyse regex du nom (série, titre, résolution, année). Ignorée pour les vidéos perso
     * (caméra, messageries…) : VideoGrouper les écarte, sauf whitelist où il complète ces champs.
     */
    private fun withParsedName(video: VideoItem): VideoItem {
        if (Formatters.isInPersonalFolder(video.path)) return video
        val seriesInfo = VideoNameParser.parseSeriesInfo(video.name, video.path)
        return video.copy(
            name = VideoNameParser.videoId(video.name, video.path),
            seriesName = seriesInfo.seriesName,
            season = seriesInfo.season,
            episode = seriesInfo.episode,
            cleanTitle = TitleCleaner.getCleanTitle(video.name),
            resolution = video.resolution.ifEmpty { Formatters.getResolution(video.name) },
            year = TitleCleaner.extractYear(video.name),
        )
    }

    override fun findSubtitles(video: VideoItem): List<SubtitleEntry> {
        val folder = VideoNameParser.parentFolder(video.path)
        if (folder.isEmpty()) return emptyList()
        // MediaStore donne accès aux fichiers des autres apps ; le dossier, à ceux qu'il n'a pas indexés.
        return (querySubtitles(video, folder) + listSubtitleFiles(folder))
            .filter { it.folder == folder && VideoNameParser.subtitleSuffix(it.name, video.fileName) != null }
            .distinctBy { it.name }
            .sortedBy { it.name }
    }

    private fun querySubtitles(video: VideoItem, folder: String): List<SubtitleEntry> {
        val cursor = context?.contentResolver?.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DATA),
            "${MediaStore.Files.FileColumns.DATA} LIKE ? AND ${MediaStore.Files.FileColumns.SIZE} > 0",
            // Nom d'origine, pas en minuscules : LIKE ne rapproche pas « É » et « é ».
            arrayOf("$folder/${video.fileName.substringBeforeLast('.')}%"),
            null,
        ) ?: return emptyList()
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val path = c.getString(1).orEmpty()
                    val uri = "content://media/external/file/${c.getLong(0)}"
                    add(SubtitleEntry(name = File(path).name, folder = VideoNameParser.parentFolder(path), uri = uri))
                }
            }
        }
    }

    private fun listSubtitleFiles(folder: String): List<SubtitleEntry> =
        File(folder).listFiles().orEmpty()
            .filter { it.isFile }
            .map { SubtitleEntry(name = it.name, folder = folder, uri = it.toURI().toString()) }

    override fun scanAndGroup(
        whitelistedVideos: Set<String>,
        movieCollections: Map<String, MovieCollection>,
        releaseDates: Map<String, String>,
        rawVideos: List<VideoItem>?,
    ): List<VideoItem> {
        return VideoGrouper.groupVideos(
            videos = rawVideos ?: scanVideoFiles(),
            movieCollections = movieCollections,
            releaseDates = releaseDates,
            whitelistedVideos = whitelistedVideos
        )
    }

    private fun scanVideoFilesFromFileSystem(
        pageSize: Int,
        onBatchScanned: ((List<VideoItem>) -> Unit)?,
    ): List<VideoItem> {
        val dirsToScan = customDirectories.ifEmpty { defaultDirsToScan() }
        return dirsToScan.asSequence().filter { it.isDirectory }.flatMap { dir ->
            dir.walkTopDown().maxDepth(MAX_SCAN_DEPTH)
                .filter { it.isFile && it.extension.lowercase() in VideoNameParser.VIDEO_EXTENSIONS }
                .map { file ->
                    val seriesInfo = VideoNameParser.parseSeriesInfo(file.name, file.absolutePath)
                    val extractedYear = TitleCleaner.extractYear(file.name)
                    val cleanTitle = TitleCleaner.getCleanTitle(file.name)
                    val resolution = Formatters.getResolution(file.name)
                    VideoItem(
                        url = "file://${file.absolutePath}",
                        name = VideoNameParser.videoId(file.name, file.absolutePath),
                        type = "video/${file.extension}",
                        size = file.length(),
                        path = file.absolutePath,
                        lastModified = file.lastModified(),
                        seriesName = seriesInfo.seriesName,
                        season = seriesInfo.season,
                        episode = seriesInfo.episode,
                        cleanTitle = cleanTitle,
                        resolution = resolution,
                        year = extractedYear
                    )
                }
        }.chunked(pageSize).onEach { onBatchScanned?.invoke(it) }.flatten().toList()
    }

    private fun defaultDirsToScan(): List<File> {
        val userHome = System.getProperty("user.home") ?: return emptyList()
        return listOf("Movies", "Download", "Downloads", "Documents").map {
            File(userHome, it)
        }
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 100
        private const val MAX_SCAN_DEPTH = 5
        private const val MIN_VIDEO_DURATION_MS = 1000L
        private const val VIDEO_SELECTION =
            "${MediaStore.Video.Media.SIZE} > 0 AND (${MediaStore.Video.Media.DURATION} IS NULL OR ${MediaStore.Video.Media.DURATION} > $MIN_VIDEO_DURATION_MS)"
    }
}

private fun Cursor.longOrZero(index: Int): Long = if (index >= 0) getLong(index) else 0L

private data class VideoCursorIndices(
    val id: Int,
    val data: Int,
    val name: Int,
    val size: Int,
    val dur: Int,
    val date: Int,
    val mime: Int,
    val width: Int,
    val height: Int,
)
