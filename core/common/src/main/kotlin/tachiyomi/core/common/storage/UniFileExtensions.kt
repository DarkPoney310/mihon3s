package tachiyomi.core.common.storage

import android.content.Context
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.hippo.unifile.UniFile
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

val UniFile.extension: String?
    get() = name?.substringAfterLast('.')

val UniFile.nameWithoutExtension: String?
    get() = name?.substringBeforeLast('.')

val UniFile.displayablePath: String
    get() = filePath ?: uri.toString()

/**
 * A child of a directory, as its listing gave it.
 *
 * @property lastModified when it last changed, which for a directory is when a child was added, renamed or removed, or
 * null if that isn't known.
 */
class ListedFile(val name: String, val isDirectory: Boolean, val lastModified: Long?, getFile: () -> UniFile?) {
    /** Made when first used, as making it from a storage access framework uri asks the package manager. */
    val file: UniFile? by lazy(LazyThreadSafetyMode.NONE, getFile)
}

/**
 * Lists the children of this directory with their names and types, or returns null if it can't be listed.
 *
 * [UniFile.listFiles] gets the names but not the types, so in a storage access framework directory every
 * [UniFile.isDirectory] after it is a query of its own. This gets both in one query.
 */
fun UniFile.listFilesWithType(context: Context): List<ListedFile>? {
    if (!DocumentsContract.isTreeUri(uri)) {
        return listFiles()?.mapNotNull { file -> file.name?.let { ListedFile(it, file.isDirectory, null) { file } } }
    }

    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
    val projection = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_LAST_MODIFIED,
    )
    // Other providers, such as cloud ones, are free to keep the date of a directory whose children changed
    val hasReliableDates = uri.authority == EXTERNAL_STORAGE_AUTHORITY
    // UniFile.listFiles gives no listing rather than throwing, as when the access to the folder was taken back
    val cursor = try {
        context.contentResolver.query(childrenUri, projection, null, null, null)
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Failed to list $uri" }
        null
    }
    return cursor?.use {
        buildList {
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                val childUri = DocumentsContract.buildDocumentUriUsingTree(uri, it.getString(0))
                val isDirectory = it.getString(2) == Document.MIME_TYPE_DIR
                val lastModified = if (hasReliableDates && !it.isNull(3)) it.getLong(3) else null
                add(ListedFile(name, isDirectory, lastModified) { UniFile.fromUri(context, childUri) })
            }
        }
    }
}
