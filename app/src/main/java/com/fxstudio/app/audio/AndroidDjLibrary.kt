package com.fxstudio.app.audio

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjLibrarySource
import com.fxstudio.app.state.DjTrackEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * DJ library through the Storage Access Framework only: files and folders the user picks in the
 * system picker (no media/storage permission). Access is kept with persistable URI permissions.
 */
class AndroidDjLibrary(private val context: Context) : DjLibrarySource {
    private val resolver get() = context.contentResolver

    override fun takePermission(uri: String, tree: Boolean): Boolean = runCatching {
        resolver.takePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    }.getOrDefault(false)

    override fun releasePermission(uri: String) {
        runCatching { resolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    override suspend fun describe(uri: String, folder: String?): DjTrackEntry? = withContext(Dispatchers.IO) {
        val u = Uri.parse(uri)
        var name: String? = null
        runCatching {
            resolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) }
        }
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, u)
            if (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null &&
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) == null) return@withContext null
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
                ?: DjLibrary.titleFromName(name ?: "Faixa")
            DjTrackEntry(
                id = DjLibrary.idFor(uri), uri = uri, title = title,
                artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty(),
                album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim().orEmpty(),
                durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                folder = folder,
            )
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    override suspend fun listTree(tree: String, limit: Int): List<String> = withContext(Dispatchers.IO) {
        val treeUri = Uri.parse(tree)
        val out = ArrayList<String>()
        val queue = ArrayDeque<String>().apply { add(DocumentsContract.getTreeDocumentId(treeUri)) }
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        var dirs = 0
        while (queue.isNotEmpty() && out.size < limit && dirs < 2000) {
            ensureActive()
            val doc = queue.removeFirst()
            dirs++
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, doc)
            runCatching {
                resolver.query(children, cols, null, null, null)?.use { c ->
                    while (c.moveToNext() && out.size < limit) {
                        val id = c.getString(0) ?: continue
                        val mime = c.getString(1)
                        val name = c.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { if (!name.startsWith(".")) queue.add(id) }
                        else if (DjLibrary.isAudio(name, mime)) out += DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                    }
                }
            }
        }
        out
    }
}
