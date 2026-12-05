package kirakira.dokidoki.data.cloud

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Android resolver/PFD integration, confined to fresh test-owned files; no real user SAF grants. */
@RunWith(AndroidJUnit4::class)
class CloudOverwriteAndroidTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var fixture: File
    private lateinit var documents: File
    private lateinit var provider: TestDocuments
    private lateinit var resolver: ContentResolver
    private val tree = DocumentsContract.buildTreeDocumentUri("kirakira.cloud.test.documents", "root")

    @Before fun prepare() {
        check(context.packageName == "kirakira.dokidoki.cloudpreview") { "Never run against production" }
        fixture = Files.createTempDirectory(context.cacheDir.toPath(), "cloud-overwrite-test-").toFile()
        documents = File(fixture, "documents").apply { check(mkdir()) }
        provider = TestDocuments(documents)
        provider.attachInfo(context, ProviderInfo().apply {
            authority = "kirakira.cloud.test.documents"
            applicationInfo = context.applicationInfo
            exported = false
            grantUriPermissions = true
        })
        // No exported test provider or manifest changes. All Android stream calls route to this instance.
        resolver = ContentResolver.wrap(provider)
    }

    @After fun cleanOnlyThisFixture() {
        if (::fixture.isInitialized) {
            check(fixture.canonicalFile.parentFile == context.cacheDir.canonicalFile)
            check(fixture.name.startsWith("cloud-overwrite-test-"))
            check(fixture.deleteRecursively())
        }
    }

    private fun source(name: String, text: String): File = File(File(fixture, "sources").apply { mkdirs() }, name)
        .apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun fixtureExercisesRealAndroidStreamsIncludingTruncationBeforeAnOpenFailure() {
        val file = File(documents, "existing.yaml").apply { writeText("original") }
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, "root/existing.yaml")
        assertEquals("original", resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
        provider.failAfterTruncate = "existing.yaml"
        assertThrows(FileNotFoundException::class.java) { resolver.openOutputStream(uri, "wt")?.close() }
        assertEquals("", file.readText())
        assertEquals(listOf("existing.yaml"), provider.openedForWrite)
    }

    private class TestDocuments(private val root: File) : ContentProvider() {
        var failAfterTruncate: String? = null
        var afterOpen: (() -> Unit)? = null
        val openedForWrite = mutableListOf<String>()
        var deleteCalls = 0
        override fun onCreate() = true

        private fun resolve(id: String): File {
            val relative = if (id == "root") "" else id.removePrefix("root/")
            require(id == "root" || id.startsWith("root/"))
            if (relative.isNotEmpty()) SafePackage.safeRelativePath(relative)
            val file = File(root, relative).canonicalFile
            require(file == root.canonicalFile || file.toPath().startsWith(root.canonicalFile.toPath()))
            return file
        }
        private fun id(file: File): String = if (file == root) "root" else "root/" + file.relativeTo(root).invariantSeparatorsPath
        override fun getType(uri: Uri): String = if (resolve(DocumentsContract.getDocumentId(uri)).isDirectory)
            DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val parent = resolve(DocumentsContract.getDocumentId(uri))
            val files = if (uri.lastPathSegment == "children") parent.listFiles()?.sortedBy { it.name }.orEmpty() else listOf(parent)
            val columns = projection ?: arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            return MatrixCursor(columns).apply {
                for (file in files) addRow(columns.map { column -> when (column) {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID -> id(file)
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME -> file.name
                    DocumentsContract.Document.COLUMN_MIME_TYPE -> if (file.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
                    DocumentsContract.Document.COLUMN_SIZE -> file.length()
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                    else -> null
                } }.toTypedArray())
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = resolve(DocumentsContract.getDocumentId(uri))
            if (!file.isFile) throw FileNotFoundException("test document missing")
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
            if ('w' in mode) {
                val path = file.relativeTo(root).invariantSeparatorsPath
                openedForWrite += path
                if (path == failAfterTruncate) {
                    descriptor.close()
                    throw FileNotFoundException("injected failure after truncate, before returning stream")
                }
                afterOpen?.invoke()
            }
            return descriptor
        }

        @Suppress("DEPRECATION")
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            if (method != "android:createDocument") return super.call(method, arg, extras)
            val values = requireNotNull(extras)
            val parentUri = requireNotNull(values.getParcelable<Uri>("uri"))
            val parent = resolve(DocumentsContract.getDocumentId(parentUri))
            val name = requireNotNull(values.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
            SafePackage.safeRelativePath(name); require('/' !in name)
            val made = File(parent, name)
            check(!made.exists())
            if (values.getString(DocumentsContract.Document.COLUMN_MIME_TYPE) == DocumentsContract.Document.MIME_TYPE_DIR) check(made.mkdir())
            else check(made.createNewFile())
            return Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(parentUri, id(made))) }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleteCalls++
            throw AssertionError("No-backup overwrite must not silently delete or roll back")
        }
    }
}
