package dev.trinitymoin.cosplay

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class DownloadStorage(private val context: Context, private val tree: Uri? = null) : DestinationFolder {
    private val resolver get() = context.contentResolver

    override suspend fun write(name: String, mime: String, content: suspend (OutputStream) -> Unit): DownloadedFile {
        return when {
            tree != null -> document(tree, name, mime, content)
            Build.VERSION.SDK_INT >= 29 -> shared(name, mime, content)
            else -> throw SecurityException("Choose a folder")
        }
    }

    // Android publishes the completed item and resolves filename collisions.
    // Pending rows are never visible as finished files in another app.
    @RequiresApi(29)
    private suspend fun shared(name: String, mime: String, content: suspend (OutputStream) -> Unit): DownloadedFile {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Cosplay")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Downloads unavailable")
        var published = false
        try {
            resolver.output(uri).use { content(it) }
            currentCoroutineContext().ensureActive()
            val complete = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, complete, null, null) != 1) throw IOException("Could not publish")
            published = true
            return result(uri, name)
        } finally {
            if (!published) try { resolver.delete(uri, null, null) } catch (_: Exception) { /* Already removed or inaccessible. */ }
        }
    }

    // A document provider need not support pending writes or renames. Finish
    // the network transfer privately before creating a user-visible document.
    private suspend fun document(tree: Uri, name: String, mime: String,
                                 content: suspend (OutputStream) -> Unit): DownloadedFile {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val temp = File.createTempFile("collection", ".part", context.cacheDir)
        try {
            temp.outputStream().buffered(65536).use { content(it) }
            currentCoroutineContext().ensureActive()
            val uri = DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw SecurityException()
            var complete = false
            try {
                resolver.output(uri).use { out ->
                    temp.inputStream().use { it.transferOriginal(out, temp.length()) }
                }
                currentCoroutineContext().ensureActive()
                complete = true
                return result(uri, name)
            } finally {
                if (!complete) try { DocumentsContract.deleteDocument(resolver, uri) } catch (_: Exception) { /* Provider unavailable. */ }
            }
        } finally {
            temp.delete()
        }
    }

    private fun result(uri: Uri, name: String): DownloadedFile {
        val actual = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return DownloadedFile(uri.toString(), actual ?: name)
    }
}

private fun ContentResolver.output(uri: Uri) = openOutputStream(uri, "w")?.buffered(65536)
    ?: throw IOException("Folder unavailable")
