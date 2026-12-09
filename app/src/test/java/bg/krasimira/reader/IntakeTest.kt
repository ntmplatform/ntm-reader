package bg.krasimira.reader

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntakeTest {
    private val zip = "PK\u0003\u0004".toByteArray(Charsets.ISO_8859_1) + ByteArray(60)
    private val epub = "PK\u0003\u0004".toByteArray(Charsets.ISO_8859_1) + ByteArray(26) + "mimetypeapplication/epub+zip".toByteArray()
    private val mobi = ByteArray(60) + "BOOKMOBI".toByteArray()
    private fun text(value: String) = value.toByteArray()
    private val noZip: () -> List<String> = { fail("Архивът не трябва да се отваря"); emptyList() }

    @Test
    fun parsesSendSendMultipleAndView() {
        assertEquals(Incoming.Files(listOf("content://a/1")),
            Incoming.parse("android.intent.action.SEND", listOf("content://a/1"), null, "Вижте https://example.com"))
        assertEquals(Incoming.Files(listOf("content://a/1", "content://a/2")),
            Incoming.parse("android.intent.action.SEND_MULTIPLE", listOf("content://a/1", "content://a/2", "content://a/1"), null, null))
        assertEquals(Incoming.Files(listOf("content://downloads/7")),
            Incoming.parse("android.intent.action.VIEW", emptyList(), "content://downloads/7", null))
        assertEquals(Incoming.Files(listOf("file:///storage/emulated/0/Download/k.epub")),
            Incoming.parse("android.intent.action.VIEW", emptyList(), "file:///storage/emulated/0/Download/k.epub", null))
        assertTrue(Incoming.parse("android.intent.action.VIEW", emptyList(), "file:///data/data/bg.krasimira.reader/files/x", null)
            is Incoming.Unsupported)
        assertTrue(Incoming.parse("android.intent.action.VIEW", emptyList(), "file:///storage/../data/x", null) is Incoming.Unsupported)
        assertTrue(Incoming.parse("android.intent.action.EDIT", emptyList(), "content://a/1", null) is Incoming.Unsupported)
    }

    @Test
    fun urlOnlyTextIsNotDownloadedExceptChitankaOffer() {
        val plain = Incoming.parse("android.intent.action.SEND", emptyList(), null, "https://www.facebook.com/groups/1/files")
        assertEquals(Incoming.Link("https://www.facebook.com/groups/1/files", null), plain)
        val chitanka = Incoming.parse("android.intent.action.SEND", emptyList(), null, "Книга\nhttps://chitanka.info/book/1234-zaglavie")
        assertEquals(1234, (chitanka as Incoming.Link).chitankaBook)
        assertEquals("https://chitanka.info/book/1234.fb2.zip", Incoming.chitankaFile(1234, "FB2"))
        assertEquals("https://chitanka.info/book/1234.epub", Incoming.chitankaFile(1234, "EPUB"))
        assertNull((Incoming.parse("android.intent.action.SEND", emptyList(), null, "https://chitanka.info/text/55") as Incoming.Link).chitankaBook)
        assertTrue(Incoming.parse("android.intent.action.SEND", emptyList(), null, "Само текст без файл") is Incoming.Unsupported)
    }

    @Test
    fun rejectsMoreThanTenFiles() {
        val eleven = (1..11).map { "content://a/$it" }
        assertEquals(Incoming.TooMany(11), Incoming.parse("android.intent.action.SEND_MULTIPLE", eleven, null, null))
        assertTrue(Incoming.parse("android.intent.action.SEND_MULTIPLE", eleven.take(10), null, null) is Incoming.Files)
    }

    @Test
    fun decidesFormatByNameAndMagicBytes() {
        assertEquals("epub", BookFiles.decide("Книга.epub", epub, noZip))
        assertEquals("epub", BookFiles.decide("document", epub, noZip))
        assertEquals("pdf", BookFiles.decide("file.bin", "%PDF-1.7".toByteArray(), noZip))
        assertEquals("pdf", BookFiles.decide("книга.epub", "%PDF-1.7".toByteArray(), noZip))
        assertEquals("djvu", BookFiles.decide("scan", "AT&TFORM".toByteArray(), noZip))
        assertEquals("cbr", BookFiles.decide("comic", "Rar!\u001a".toByteArray(), noZip))
        assertEquals("cbz", BookFiles.decide("comic.cbr", zip, noZip))
        assertEquals("azw3", BookFiles.decide("k.azw3", mobi, noZip))
        assertEquals("mobi", BookFiles.decide("k", mobi, noZip))
        assertEquals("txt", BookFiles.decide("бележки", text("Обикновен текст на български."), noZip))
        assertEquals("fb2", BookFiles.decide("x.dat", text("<?xml version=\"1.0\"?><FictionBook>"), noZip))
        assertEquals("fb2.zip", BookFiles.decide("Книга.zip", zip) { listOf("book.fb2") })
        assertEquals("txt.zip", BookFiles.decide("download", zip) { listOf("a/book.txt") })
        assertEquals("docx", BookFiles.decide("doc", zip) { listOf("[Content_Types].xml", "word/document.xml") })
        assertEquals("cbz", BookFiles.decide("pages", zip) { listOf("01.jpg", "02.png", "ComicInfo.xml") })
        assertEquals("fb2.zip", BookFiles.decide("Книга.fb2.zip", zip, noZip))
        assertThrows(IllegalArgumentException::class.java) { BookFiles.decide("архив.zip", zip) { listOf("readme.exe") } }
    }

    @Test
    fun rejectsHtmlPretendingToBeABookAndKfx() {
        val page = text("<!DOCTYPE html><html><body>Вход във Facebook</body></html>")
        assertThrows(IllegalArgumentException::class.java) { BookFiles.decide("Книга.epub", page, noZip) }
        assertThrows(IllegalArgumentException::class.java) { BookFiles.decide("download", page, noZip) }
        assertEquals("html", BookFiles.decide("статия.html", page, noZip))
        val kfx = assertThrows(IllegalArgumentException::class.java) { BookFiles.decide("k.kfx", "CONT".toByteArray() + ByteArray(8), noZip) }
        assertEquals(BookFiles.KFX_MESSAGE, kfx.message)
        assertThrows(IllegalArgumentException::class.java) { BookFiles.decide("x.epub", text("обикновен текст"), noZip) }
        assertThrows(IllegalArgumentException::class.java) { BookFiles.decide("x.bin", byteArrayOf(0, 1, 2, 3, 0), noZip) }
    }

    @Test
    fun sanitizesSharedNames() {
        assertEquals("passwd.txt", BookFiles.safeName("../../etc/passwd", "txt"))
        assertEquals("Книга.epub", BookFiles.safeName("Книга.pdf", "epub"))
        assertEquals("Моя книга.fb2.zip", BookFiles.safeName("C:\\Users\\x\\Моя книга.fb2.zip", "fb2.zip"))
        assertEquals("a_b_c.txt", BookFiles.safeName("a:b*c", "txt"))
        assertEquals("Книга.txt", BookFiles.safeName("..", "txt"))
        assertEquals("Книга.pdf", BookFiles.safeName(null, "pdf"))
        assertEquals("Книга-extracted.txt", BookFiles.safeName("extracted.txt", "txt"))
        assertTrue(BookFiles.safeName("x".repeat(500), "epub").length <= 125)
        assertFalse(BookFiles.safeName("a\u0000b\nc", "txt").any { it.isISOControl() })
    }

    @Test
    fun filtersPartialDownloads() {
        assertFalse(BookFiles.watchable("Книга.epub.crdownload", 1000))
        assertFalse(BookFiles.watchable("Книга.pdf.part", 1000))
        assertFalse(BookFiles.watchable("Книга.tmp", 1000))
        assertFalse(BookFiles.watchable("Книга.epub", 0))
        assertFalse(BookFiles.watchable(".pending-123-Книга.epub", 1000))
        assertFalse(BookFiles.watchable("снимка.jpg", 1000))
        assertTrue(BookFiles.watchable("Книга.fb2.zip", 1000))
        assertTrue(BookFiles.watchable("Книга.DJV", 1000))
    }

    @Test
    fun seenFilesNewSkippedChangedAndGrowing() = runBlocking {
        val tree = "content://t/tree/primary%3ADownload"
        fun doc(name: String, size: Long, modified: Long = 1) = FolderDoc("$tree/document/$name", tree, name, size, modified)
        val seen = mapOf(
            "$tree/document/skipped.epub" to SeenFile("$tree/document/skipped.epub", tree, "skipped.epub", 100, 1, state = "SKIPPED"),
            "$tree/document/changed.epub" to SeenFile("$tree/document/changed.epub", tree, "changed.epub", 100, 1, state = "SKIPPED"),
            "$tree/document/imported.pdf" to SeenFile("$tree/document/imported.pdf", tree, "imported.pdf", 50, 1, "abc", "IMPORTED"),
        )
        var calls = 0
        var settled = 0
        val result = FolderWatch.scan(listOf(tree), { true }, {
            calls++
            listOf(doc("new.epub", 10), doc("skipped.epub", 100), doc("changed.epub", 120, 2), doc("imported.pdf", 50),
                doc("growing.pdf", if (calls == 1) 10 else 20), doc("x.crdownload", 30), doc("photo.jpg", 5))
        }, seen) { settled++ }
        assertEquals(1, settled)
        assertEquals(listOf("new.epub", "changed.epub"), result.fresh.map { it.name })
        assertTrue("$tree/document/skipped.epub" in result.present)
        assertFalse("$tree/document/x.crdownload" in result.present)
        assertTrue(result.broken.isEmpty())

        val quiet = FolderWatch.scan(listOf(tree), { true }, { listOf(doc("skipped.epub", 100)) }, seen) { fail("Няма нужда от изчакване") }
        assertTrue(quiet.fresh.isEmpty())
    }

    @Test
    fun revokedOrMissingTreeIsReported() = runBlocking {
        val revoked = "content://t/tree/revoked"
        val gone = "content://t/tree/gone"
        val ok = "content://t/tree/ok"
        val result = FolderWatch.scan(listOf(revoked, gone, ok), { it != revoked }, { tree ->
            if (tree == gone) throw FolderUnavailable(tree)
            listOf(FolderDoc("$tree/document/a.txt", tree, "a.txt", 5, 1))
        }, emptyMap()) { }
        assertEquals(listOf(revoked, gone), result.broken)
        assertEquals(listOf("a.txt"), result.fresh.map { it.name })
        val security = FolderWatch.scan(listOf(ok), { true }, { throw SecurityException("revoked") }, emptyMap()) { }
        assertEquals(listOf(ok), security.broken)
    }
}
