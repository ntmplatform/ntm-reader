package bg.krasimira.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.delay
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
class ReaderSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.app

    private suspend fun await(timeout: Long = 90000, condition: suspend () -> Boolean) = withTimeout(timeout) {
        while (!condition()) delay(250)
    }

    @Test
    fun roomImportDedupeAndDeletePreserveOriginal() = runBlocking {
        val token = UUID.randomUUID().toString()
        val userOriginal = File(app.cacheDir, "Оригинал-$token.txt")
        userOriginal.writeText("Това е тестова оригинална книга. $token")
        try {
            val result = app.library.fromUri(android.net.Uri.fromFile(userOriginal)) { _, _ -> }
            val duplicate = userOriginal.inputStream().use {
                app.library.import("Друг файл.txt", userOriginal.length(), it, LibraryRepository.Metadata())
            }
            assertTrue(duplicate.duplicate)
            assertEquals(result.book.id, duplicate.book.id)
            assertNotEquals(userOriginal.canonicalPath, File(result.book.localPath).canonicalPath)
            await { app.library.dao.get(result.book.id)?.extraction == "READY" }
            val cache = app.library.audioDir(result.book.id).apply { mkdirs() }
            File(cache, "sample.wav").writeText("test")
            app.library.delete(result.book.id)
            assertNull(app.library.dao.get(result.book.id))
            assertFalse(File(result.book.localPath).exists())
            assertFalse(cache.exists())
            assertTrue(userOriginal.readText().contains(token))
        } finally { userOriginal.delete() }
    }

    @Test
    fun resumesBothBooksAfterTenSecondsOfRealOfflineSpeech() = runBlocking { withGlasBgDefault { resumesBothBooks() } }

    private suspend fun resumesBothBooks() {
        val first = fixture("Първа книга", "На прозореца имаше малка саксия с цветя. Вятърът носеше аромат на прясно изпечен хляб.")
        val second = fixture("Втора книга", "Птиците пееха, а реката течеше покрай къщите. Елена каза, че ще се върне вечерта.")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await { app.library.dao.get(first)?.extraction == "READY" && app.library.dao.get(second)?.extraction == "READY" }
                scenario.onActivity { PlaybackService.command(it, "open", first) }
                await { app.playback.value.bookId == first && app.playback.value.playing }
                await { app.playback.value.position >= 10000 }
                assertEquals("Глас БГ трябва да чете без резервен глас", "", app.playback.value.issue)
                assertEquals("bgmtts", app.library.dao.get(first)?.engine)
                scenario.onActivity { PlaybackService.command(it, "open", second) }
                await { app.playback.value.bookId == second && app.playback.value.playing }
                val a = requireNotNull(app.library.dao.get(first))
                assertTrue(a.charOffset > 0)
                await { app.playback.value.position >= 4000 }
                scenario.onActivity { PlaybackService.command(it, "open", first) }
                await { app.playback.value.bookId == first && app.playback.value.playing }
                val b = requireNotNull(app.library.dao.get(second))
                assertTrue(b.charOffset > 0)
                assertTrue(app.playback.value.position >= 7000)
                scenario.onActivity { PlaybackService.command(it, "open", second) }
                await { app.playback.value.bookId == second && app.playback.value.playing }
                assertTrue(app.playback.value.position >= 1500)
                scenario.onActivity { PlaybackService.command(it, "stop") }
                await { !app.playback.value.active }
            }
        } finally {
            app.library.delete(first)
            app.library.delete(second)
        }
    }

    @Test
    fun extractsTextPdfAndRecognizesBulgarianCbz() = runBlocking {
        val root = File(app.cacheDir, "fixture-${UUID.randomUUID()}").apply { mkdirs() }
        val testAssets = instrumentation.context.assets
        val dataDir = File(app.filesDir, "ocr/tessdata").apply { mkdirs() }
        try {
            for (name in listOf("bul.traineddata", "eng.traineddata")) {
                val target = File(dataDir, name)
                if (!target.isFile) testAssets.open("ocr/$name").use { input -> target.outputStream().use { input.copyTo(it) } }
            }
            val extraction = AndroidExtraction(app)
            val pdf = File(root, "text.pdf")
            PDFBoxResourceLoader.init(app)
            PDDocument().use { document ->
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { out ->
                    out.beginText()
                    out.setFont(PDType1Font.HELVETICA, 18f)
                    out.newLineAtOffset(75f, 700f)
                    out.showText("Text layer to read aloud.")
                    out.endText()
                }
                document.save(pdf)
            }
            assertEquals("Text layer to read aloud.", extraction.extract(pdf, File(root, "pdf-check")) { _, _ -> }.text)
            val cbz = File(root, "страница.cbz")
            ZipOutputStream(cbz.outputStream()).use { archive ->
                archive.putNextEntry(ZipEntry("page001.png"))
                val bitmap = Bitmap.createBitmap(1400, 360, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 78f; typeface = Typeface.DEFAULT }
                    canvas.drawText("Това е българска книга.", 70f, 160f, ink)
                    canvas.drawText("Четем текста на глас.", 70f, 280f, ink)
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, archive)
                } finally { bitmap.recycle() }
                archive.closeEntry()
            }
            val result = extraction.extract(cbz, File(root, "cbz-check")) { _, _ -> }
            assertTrue(result.text, result.text.contains("българска книга", ignoreCase = true))
            assertTrue(File(root, "cbz-check/0.txt").exists())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun djvuReadsHiddenTextAndRendersPage() {
        val file = File.createTempFile("djvu-", ".djvu", app.cacheDir)
        try {
            instrumentation.context.assets.open("reference.djvu").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            DjvuNative.document(file).use { book ->
                assertTrue(book.pageCount > 0)
                assertTrue(book.text(0).length > 20)
                val image = book.image(0)
                try {
                    assertTrue(image.width > 100 && image.height > 100)
                    val sample = (0 until image.height step 12).flatMap { y ->
                        (0 until image.width step 12).map { x -> image.getPixel(x, y) }
                    }
                    assertTrue(sample.distinct().size > 1)
                } finally { image.recycle() }
            }
        } finally { file.delete() }
    }

    @Test
    fun readsDrmFreeMobiAndAzw3AndRejectsLockedBook() = runBlocking {
        val root = File(app.cacheDir, "mobi-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val extractor = AndroidExtraction(app)
            for (name in listOf("book.mobi", "book.azw3", "protected.mobi")) {
                val file = File(root, name)
                instrumentation.context.assets.open("mobi/$name").use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                if (name == "protected.mobi") {
                    val error = runCatching { extractor.extract(file, File(root, "checkpoint")) { _, _ -> } }
                        .exceptionOrNull()
                    assertTrue(error?.message.orEmpty().contains("защитен с DRM"))
                } else {
                    val book = extractor.extract(file, File(root, "checkpoint")) { _, _ -> }
                    assertTrue(name, book.text.length > 50)
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test
    fun changingDefaultVoiceSwitchesThePlayingBookAtOnce() = runBlocking { withGlasBgDefault { switchesDefaultVoice() } }

    private suspend fun switchesDefaultVoice() {
        val id = fixture("Смяна на глас ${UUID.randomUUID()}", "Слънцето залязваше зад хълма, а птиците се прибираха по гнездата си.")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await { app.library.dao.get(id)?.extraction == "READY" }
                scenario.onActivity { PlaybackService.command(it, "open", id) }
                await { app.playback.value.bookId == id && app.playback.value.playing }
                assertEquals("woman", app.library.dao.get(id)?.voice)
                var model: ReaderViewModel? = null
                scenario.onActivity { model = androidx.lifecycle.ViewModelProvider(it)[ReaderViewModel::class.java] }
                instrumentation.runOnMainSync { requireNotNull(model).setDefaultVoice("bgmtts", "man") }
                await { app.library.dao.get(id)?.voice == "man" }
                await { app.playback.value.bookId == id && app.playback.value.playing && !app.playback.value.pending }
                assertEquals("", app.playback.value.issue)
                assertEquals("man", app.settings.all()["voice"])
                scenario.onActivity { PlaybackService.command(it, "stop") }
                await { !app.playback.value.active }
            }
        } finally {
            app.library.delete(id)
        }
    }

    /** Runs [body] with Глас БГ — женски as the default voice and restores the user's choice afterwards. */
    private suspend fun <T> withGlasBgDefault(body: suspend () -> T): T {
        val saved = app.settings.all()
        app.settings.set("engine", "bgmtts")
        app.settings.set("voice", "woman")
        try { return body() } finally {
            app.settings.set("engine", saved["engine"] ?: "bgmtts")
            app.settings.set("voice", saved["voice"] ?: "woman")
        }
    }

    private suspend fun fixture(title: String, paragraph: String): String {
        val text = List(12) { "$paragraph Времето беше тихо и спокойно." }.joinToString("\n\n")
        return text.byteInputStream().use { app.library.import("$title.txt", -1, it, LibraryRepository.Metadata()).book.id }
    }
}
