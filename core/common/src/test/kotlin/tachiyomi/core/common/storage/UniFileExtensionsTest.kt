package tachiyomi.core.common.storage

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.hippo.unifile.UniFile
import io.kotest.matchers.collections.shouldContainExactly
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class UniFileExtensionsTest {

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `lists the names, types and dates of a document tree in one query`() {
        val treeUri = mockk<Uri> { every { authority } returns "com.android.externalstorage.documents" }
        val childrenUri = mockk<Uri>()
        mockkStatic(DocumentsContract::class)
        every { DocumentsContract.isTreeUri(treeUri) } returns true
        every { DocumentsContract.getDocumentId(treeUri) } returns "root"
        every { DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, "root") } returns childrenUri
        every { DocumentsContract.buildDocumentUriUsingTree(treeUri, any()) } returns mockk()

        val rows = listOf(
            listOf("root/Chapter 1", "Chapter 1", Document.MIME_TYPE_DIR, 1L),
            listOf("root/Chapter 2.cbz", "Chapter 2.cbz", "application/vnd.comicbook+zip", 2L),
        )
        var row = -1
        val cursor = mockk<Cursor>(relaxed = true) {
            every { moveToNext() } answers { ++row < rows.size }
            every { getString(any()) } answers { rows[row][firstArg()] as String }
            every { getLong(any()) } answers { rows[row][firstArg()] as Long }
        }
        val contentResolver = mockk<ContentResolver> {
            every { query(childrenUri, any(), null, null, null) } returns cursor
        }
        val context = mockk<Context> { every { this@mockk.contentResolver } returns contentResolver }
        val directory = mockk<UniFile> { every { uri } returns treeUri }

        val files = directory.listFilesWithType(context).orEmpty()

        files.map { Triple(it.name, it.isDirectory, it.lastModified) } shouldContainExactly listOf(
            Triple("Chapter 1", true, 1L),
            Triple("Chapter 2.cbz", false, 2L),
        )
        verify(exactly = 1) { contentResolver.query(any(), any(), any(), any(), any()) }
        verify(exactly = 0) { directory.listFiles() }
    }
}
