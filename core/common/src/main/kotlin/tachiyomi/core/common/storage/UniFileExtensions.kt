package tachiyomi.core.common.storage

import android.content.Context
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.hippo.unifile.UniFile
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

val UniFile.extension: String?
    get() = name?.substringAfterLast('.')

val UniFile.nameWithoutExtension: String?
    get() = name?.substringBeforeLast('.')

val UniFile.displayablePath: String
    get() = filePath ?: uri.toString()

/**
 * A child of a directory, with the name and type its listing gave.
 */
class ListedFile(val name: String, val isDirectory: Boolean, getFile: () -> UniFile?) {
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
        return listFiles()?.mapNotNull { file -> file.name?.let { ListedFile(it, file.isDirectory) { file } } }
    }

    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
    val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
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
                add(ListedFile(name, it.getString(2) == Document.MIME_TYPE_DIR) { UniFile.fromUri(context, childUri) })
            }
        }
    }
}
