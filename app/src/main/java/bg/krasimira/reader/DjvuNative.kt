package bg.krasimira.reader

import android.graphics.Bitmap
import java.io.Closeable
import java.io.File

internal object DjvuNative {
    private val available by lazy { runCatching { System.loadLibrary("krasimira_djvu") }.isSuccess }
    external fun open(filename: ByteArray): Long
    external fun close(address: Long)
    external fun pageCount(address: Long): Int
    external fun text(address: Long, index: Int): ByteArray
    external fun render(address: Long, index: Int): IntArray

    fun document(file: File): DjvuDocument {
        check(available) { "Този пакет на NTM Reader няма вграден четец за DJVU. Използвайте PDF или EPUB." }
        val pointer = runCatching { open(file.absolutePath.toByteArray()) }.getOrElse {
            throw java.io.IOException("Книгата DJVU не може да бъде прочетена.", it)
        }
        check(pointer != 0L) { "Книгата DJVU не може да бъде прочетена." }
        return DjvuDocument(pointer)
    }
}

internal class DjvuDocument(private var address: Long) : Closeable {
    val pageCount: Int get() = DjvuNative.pageCount(address)
    fun text(index: Int): String = DjvuNative.text(address, index).decodeToString()
    fun image(index: Int): Bitmap {
        val pixels = DjvuNative.render(address, index)
        val width = pixels[0]
        val height = pixels[1]
        return Bitmap.createBitmap(pixels, 2, width, width, height, Bitmap.Config.ARGB_8888)
    }
    override fun close() {
        if (address != 0L) {
            DjvuNative.close(address)
            address = 0
        }
    }
}
