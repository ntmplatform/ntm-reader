package bg.krasimira.reader

import java.io.File

internal object MobiNative {
    private val available by lazy { runCatching { System.loadLibrary("krasimira_mobi") }.isSuccess }
    external fun extract(filename: ByteArray): Array<ByteArray>

    fun document(file: File): ExtractedBook? {
        if (!available) return null
        val parts = extract(file.absolutePath.toByteArray())
        val title = parts[0].decodeToString().trim().ifBlank { null }
        val author = parts[1].decodeToString().trim().ifBlank { null }
        return BookExtraction.fromMarkup(parts.drop(2).map { it.decodeToString() }, title, author)
            .takeIf { it.text.isNotBlank() }
    }
}
