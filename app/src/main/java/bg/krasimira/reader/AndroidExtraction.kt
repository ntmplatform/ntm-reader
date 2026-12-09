package bg.krasimira.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.artifex.mupdf.fitz.Document
import com.github.junrar.Archive
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.ZipFile
import kotlin.math.ceil
import kotlin.math.sqrt

internal class OcrDataMissing : IllegalStateException("За този файл е нужен OCR. Изтеглете българските и английските езикови данни (около 6 MB) от „Настройки“.")

internal class AndroidExtraction(private val context: Context) {
    private val dataRoot = File(context.filesDir, "ocr")
    private val trained = File(dataRoot, "tessdata")
    private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

    fun ocrInstalled() = listOf("bul", "eng").all { File(trained, "$it.traineddata").length() > 100_000 }

    fun downloadOcr() {
        trained.mkdirs()
        for (language in listOf("bul", "eng")) {
            val file = File(trained, "$language.traineddata")
            if (file.length() > 100_000) continue
            val url = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/$language.traineddata"
            val temporary = File(trained, "$language.download")
            try {
                context.app.http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    check(response.isSuccessful) { "Езиковите данни за OCR са недостъпни." }
                    val body = requireNotNull(response.body)
                    temporary.outputStream().use { body.byteStream().copyTo(it) }
                    require(temporary.length() in 100_000..12_000_000) { "Невалидни езикови данни за OCR." }
                    check(temporary.renameTo(file)) { "Езиковите данни не могат да се запишат." }
                }
            } finally { temporary.delete() }
        }
    }

    suspend fun extract(file: File, checkpoint: File, progress: suspend (Int, Int) -> Unit): ExtractedBook =
        when (file.extension.lowercase()) {
            "pdf" -> pdf(file, checkpoint, progress)
            "cbz" -> ZipFile(file).use { zip ->
                val pages = zip.entries().asSequence().filter { !it.isDirectory && isImage(it.name) }
                    .sortedBy { naturalKey(it.name) }.take(10001).toList()
                imagePages(pages.size, checkpoint, progress) { i ->
                    require(pages[i].size in 1..64_000_000) { "Страницата е прекалено голяма." }
                    zip.getInputStream(pages[i]).use(::bitmap)
                }
            }
            "cbr" -> Archive(file).use { archive ->
                val pages = archive.fileHeaders.filter { !it.isDirectory && isImage(it.fileName) }
                    .sortedBy { naturalKey(it.fileName) }
                imagePages(pages.size, checkpoint, progress) { index ->
                    require(pages[index].fullUnpackSize in 1..64_000_000) { "Страницата е прекалено голяма." }
                    archive.getInputStream(pages[index]).use(::bitmap)
                }
            }
            "mobi", "azw3" -> mobipocket(file, progress)
            "djvu", "djv" -> djvu(file, checkpoint, progress)
            "zip" -> if (file.name.endsWith(".txt.zip", true)) zippedText(file) else BookExtraction.extract(file)
            else -> BookExtraction.extract(file)
        }

    private fun zippedText(file: File): ExtractedBook = ZipFile(file).use { archive ->
        val entry = archive.entries().asSequence().firstOrNull { !it.isDirectory && it.name.endsWith(".txt", true) }
            ?: error("Архивът не съдържа текстов файл.")
        require(entry.size in 1..64_000_000) { "Архивът съдържа прекалено голям текст." }
        val text = archive.getInputStream(entry).use { BulgarianText.decode(it.readBytes()).value }
        BookExtraction.fromPlain(text)
    }

    private suspend fun mobipocket(file: File, progress: suspend (Int, Int) -> Unit): ExtractedBook {
        val drmMessage = "Файлът е защитен с DRM и не може да бъде прочетен. Махнете защитата законно или използвайте EPUB/PDF версия."
        RandomAccessFile(file, "r").use { input ->
            require(input.length() >= 90) { "Книгата е повредена." }
            input.seek(78)
            val record0 = input.readInt().toLong() and 0xffffffffL
            require(record0 + 14 < input.length()) { "Книгата е повредена." }
            input.seek(record0 + 12)
            require(input.readUnsignedShort() == 0) { drmMessage }
        }
        if (file.extension.equals("azw3", true)) {
            runCatching { MobiNative.document(file) }.getOrNull()?.let { result ->
                progress(1, 1)
                return result
            }
        }
        val doc = runCatching { Document.openDocument(file.absolutePath) }.getOrElse {
            error("Книгата MOBI/AZW3 не може да се отвори. Използвайте DRM-free EPUB.")
        }
        try {
            require(!doc.needsPassword()) { drmMessage }
            doc.layout(600f, 900f, 14f)
            val total = doc.countPages()
            val pages = mutableListOf<String>()
            for (i in 0 until total) {
                currentCoroutineContext().ensureActive()
                val page = doc.loadPage(i)
                try {
                    val text = page.toStructuredText()
                    try { pages += text.asText() } finally { text.destroy() }
                } finally { page.destroy() }
                progress(i + 1, total)
            }
            return pagedBook(pages, doc.getMetaData("info:Title"), doc.getMetaData("info:Author"))
        } finally { doc.destroy() }
    }

    private suspend fun djvu(file: File, checkpoint: File, progress: suspend (Int, Int) -> Unit): ExtractedBook =
        DjvuNative.document(file).use { book ->
            val total = book.pageCount
            require(total in 1..10000) { "DJVU няма достъпни страници." }
            val values = (0 until total).map { index ->
                currentCoroutineContext().ensureActive()
                book.text(index).also { progress(index + 1, total) }
            }.toMutableList()
            if (values.any(String::isBlank)) ocrSession { tess ->
                for (index in values.indices.filter { values[it].isBlank() }) {
                    currentCoroutineContext().ensureActive()
                    values[index] = recognize(tess, checkpoint, index) { book.image(index) }
                    progress(index + 1, total)
                }
            }
            pagedBook(values)
        }

    private suspend fun pdf(file: File, checkpoint: File, progress: suspend (Int, Int) -> Unit): ExtractedBook {
        PDFBoxResourceLoader.init(context)
        return PDDocument.load(file).use { doc ->
            val total = doc.numberOfPages
            val stripper = PDFTextStripper()
            val values = (1..total).map { page ->
                currentCoroutineContext().ensureActive()
                stripper.startPage = page
                stripper.endPage = page
                stripper.getText(doc).trim().also { progress(page, total) }
            }.toMutableList()
            if (values.any(String::isBlank)) {
                if (!ocrInstalled()) throw OcrDataMissing()
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        ocrSession { tess ->
                            for (i in values.indices.filter { values[it].isBlank() }) {
                                currentCoroutineContext().ensureActive()
                                values[i] = recognize(tess, checkpoint, i) {
                                    renderer.openPage(i).use { page ->
                                        val scale = (300f / 72f).coerceAtMost(sqrt(16_000_000f / (page.width.toFloat() * page.height)))
                                        Bitmap.createBitmap(ceil(page.width * scale).toInt(), ceil(page.height * scale).toInt(),
                                            Bitmap.Config.ARGB_8888).also { bitmap ->
                                            bitmap.eraseColor(android.graphics.Color.WHITE)
                                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        }
                                    }
                                }
                                progress(i + 1, total)
                            }
                        }
                    }
                }
            }
            pagedBook(values, doc.documentInformation.title, doc.documentInformation.author)
        }
    }

    private suspend fun imagePages(count: Int, checkpoint: File, progress: suspend (Int, Int) -> Unit,
                                   image: (Int) -> Bitmap): ExtractedBook {
        require(count in 1..10000) { "Няма достъпни страници за разпознаване." }
        val pages = ocrSession { tess ->
            (0 until count).map { i ->
                currentCoroutineContext().ensureActive()
                recognize(tess, checkpoint, i) { image(i) }.also { progress(i + 1, count) }
            }
        }
        return pagedBook(pages)
    }

    private suspend fun <T> ocrSession(body: suspend (TessBaseAPI) -> T): T {
        if (!ocrInstalled()) throw OcrDataMissing()
        val tess = TessBaseAPI()
        try {
            check(tess.init(dataRoot.absolutePath, "bul+eng")) { "OCR не може да зареди езиковите данни." }
            return body(tess)
        } finally { tess.recycle() }
    }

    private fun recognize(tess: TessBaseAPI, checkpoint: File, index: Int, image: () -> Bitmap): String {
        checkpoint.mkdirs()
        val page = File(checkpoint, "$index.txt")
        if (page.exists()) return page.readText()
        val bitmap = image()
        try {
            tess.setImage(bitmap)
            val text = tess.utF8Text.orEmpty()
            val temp = File(checkpoint, "$index.tmp")
            temp.writeText(text)
            check(temp.renameTo(page)) { "Страницата за OCR не може да се запази." }
            return text
        } finally { tess.clear(); bitmap.recycle() }
    }

    private fun pagedBook(pages: List<String>, title: String? = null, author: String? = null): ExtractedBook {
        val lines = pages.map { it.trim().lines() }
        val recurring = lines.flatMap { it.take(1) + it.takeLast(1) }.map(String::trim)
            .filter { it.isNotBlank() && it.length < 150 }.groupingBy { it }.eachCount()
            .filterValues { it >= maxOf(3, (pages.size * .6).toInt()) }.keys
        val values = lines.map { page ->
            page.filterIndexed { i, line ->
                !(i == 0 || i == page.lastIndex) || line.trim() !in recurring && !line.trim().matches(Regex("\\d+"))
            }.joinToString("\n")
        }
        return BookExtraction.fromPlain(values.joinToString("\n\n")).copy(title = title, author = author)
    }

    private fun isImage(name: String) = name.substringAfterLast('.').lowercase() in imageExtensions
    private fun naturalKey(name: String) = Regex("\\d+").replace(name.lowercase()) { it.value.padStart(12, '0') }
    private fun bitmap(input: InputStream): Bitmap {
        val bytes = input.readBytes()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth > 0 && options.outHeight > 0) { "Изображението на страницата е повредено." }
        var scale = 1
        while ((options.outWidth.toLong() / scale) * (options.outHeight.toLong() / scale) > 16_000_000L) scale *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = scale })
            ?: error("Изображението на страницата не може да се зареди.")
    }
}
