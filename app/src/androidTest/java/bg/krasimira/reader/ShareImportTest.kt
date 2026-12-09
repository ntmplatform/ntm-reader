package bg.krasimira.reader

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ShareImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.app
    private val shared = File(requireNotNull(context.getExternalFilesDir(null)), "shared").apply { mkdirs() }

    private suspend fun await(timeout: Long = 60000, condition: suspend () -> Boolean) = withTimeout(timeout) {
        while (!condition()) delay(250)
    }

    @Test
    fun seenFilesTableExistsAfterMigration() = runBlocking {
        assertEquals(2, app.database.openHelper.readableDatabase.version)
        val uri = "content://test/tree/x/document/${UUID.randomUUID()}"
        app.database.seen().save(listOf(SeenFile(uri, "content://test/tree/x", "a.epub", 10, 1)))
        assertTrue(app.database.seen().offered().first().any { it.uri == uri })
        app.database.seen().decide(uri, "SKIPPED")
        assertFalse(app.database.seen().offered().first().any { it.uri == uri })
        app.database.seen().forget("content://test/tree/x")
    }

    @Test
    fun importsByContentNotByNameAndRejectsHtml() = runBlocking {
        val token = UUID.randomUUID().toString()
        val noExtension = File(shared, "Споделено-$token").apply { writeText("Това е споделена книга без разширение. $token") }
        val fb2 = File(shared, "download-$token").apply {
            ZipOutputStream(outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("book.fb2"))
                zip.write(("<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><description><title-info><book-title>Архив $token" +
                    "</book-title></title-info></description><body><section><title><p>Глава 1</p></title><p>Текст.</p></section></body></FictionBook>").toByteArray())
            }
        }
        val fake = File(shared, "Книга-$token.epub").apply { writeText("<!DOCTYPE html><html><body>Вход</body></html>") }
        val ids = mutableListOf<String>()
        try {
            val text = app.incoming.import(Uri.fromFile(noExtension))
            ids += text.book.id
            assertFalse(text.duplicate)
            assertEquals("TXT", text.book.format)
            assertTrue(File(text.book.localPath).name.endsWith(".txt"))
            assertTrue(app.incoming.import(Uri.fromFile(noExtension)).duplicate)
            val zipped = app.incoming.import(Uri.fromFile(fb2))
            ids += zipped.book.id
            assertEquals("FB2", zipped.book.format)
            await { app.library.dao.get(zipped.book.id)?.extraction == "READY" && app.library.dao.get(text.book.id)?.extraction == "READY" }
            assertEquals("Архив $token", app.library.dao.get(zipped.book.id)?.title)
            val before = app.library.books.first().size
            val rejected = runCatching { app.incoming.import(Uri.fromFile(fake)) }.exceptionOrNull()
            assertTrue(rejected?.message.orEmpty().contains("уеб страница"))
            assertEquals(before, app.library.books.first().size)
            assertTrue(fake.exists() && noExtension.exists())
        } finally {
            ids.forEach { app.library.delete(it) }
            noExtension.delete(); fb2.delete(); fake.delete()
        }
    }

    @Test
    fun shareSheetCopiesFileIntoLibrary() = runBlocking {
        val token = UUID.randomUUID().toString()
        val file = File(shared, "Сподели-$token.txt").apply { writeText("Книга, изпратена със „Сподели“. $token") }
        val intent = Intent(context, ImportActivity::class.java).setAction(Intent.ACTION_SEND).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
        try {
            ActivityScenario.launch<ImportActivity>(intent).use {
                await { app.library.books.first().any { it.original == "Сподели-$token.txt" } }
            }
        } finally {
            app.library.books.first().filter { it.original == "Сподели-$token.txt" }.forEach { app.library.delete(it.id) }
            file.delete()
        }
    }
}
