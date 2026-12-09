package bg.krasimira.reader

/** Pure rules for files that arrive from other apps or from a watched folder. */
internal object BookFiles {
    val EXTENSIONS = listOf("fb2.zip", "txt.zip", "txt", "epub", "pdf", "fb2", "zip", "docx", "htm", "html",
        "mobi", "azw3", "kfx", "djvu", "djv", "cbz", "cbr")
    private val partial = setOf("crdownload", "part", "tmp", "partial", "download", "opdownload")
    private val images = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val zipFamily = setOf("epub", "docx", "cbz", "zip", "fb2.zip", "txt.zip")
    const val KFX_MESSAGE = "Форматът KFX не може да се отвори. Ако имате право да конвертирате книгата, използвайте Calibre на компютър за EPUB версия."

    fun extension(name: String): String? {
        val lower = name.lowercase()
        return EXTENSIONS.firstOrNull { lower.endsWith(".$it") }
    }

    fun isPartial(name: String, size: Long): Boolean =
        size <= 0 || name.substringAfterLast('.', "").lowercase() in partial ||
            name.startsWith(".pending-") || name.startsWith(".trashed-")

    fun watchable(name: String, size: Long) = !isPartial(name, size) && extension(name) != null

    /** Identifies a file by its leading bytes; null means unknown binary content. */
    fun sniff(head: ByteArray): String? {
        fun at(offset: Int, text: String) = head.size >= offset + text.length &&
            text.indices.all { head[offset + it] == text[it].code.toByte() }
        if (at(0, "PK\u0003\u0004")) return if (at(30, "mimetypeapplication/epub+zip")) "epub" else "zip"
        if (at(0, "%PDF")) return "pdf"
        if (at(0, "AT&TFORM")) return "djvu"
        if (at(0, "Rar!")) return "rar"
        if (at(60, "BOOKMOBI")) return "mobi"
        if (at(0, "CONT") || at(0, "êDRMIONî")) return "kfx"
        val sample = head.copyOf(minOf(head.size, 2048))
        if (sample.any { it == 0.toByte() }) return null
        val text = sample.decodeToString().trimStart(Char(0xFEFF)).trimStart().lowercase()
        return when {
            text.startsWith("<!doctype html") || text.startsWith("<html") -> "html"
            "<fictionbook" in text -> "fb2"
            else -> "text"
        }
    }

    /** Recognises what a generic ZIP archive contains. */
    fun zipKind(entries: List<String>): String? {
        val names = entries.map { it.lowercase() }.filterNot { it.endsWith("/") }
        return when {
            "meta-inf/container.xml" in names || "mimetype" in names && names.any { it.endsWith(".opf") } -> "epub"
            "word/document.xml" in names -> "docx"
            names.any { it.endsWith(".fb2") } -> "fb2.zip"
            names.any { it.endsWith(".txt") } -> "txt.zip"
            names.isNotEmpty() && names.all { it.substringAfterLast('.') in images || it.endsWith("comicinfo.xml") } &&
                names.any { it.substringAfterLast('.') in images } -> "cbz"
            else -> null
        }
    }

    /**
     * Decides the real format from the file name AND the content. The declared MIME type is ignored.
     * Returns the extension to store the book with or throws with a Bulgarian message.
     */
    fun decide(name: String, head: ByteArray, zipEntries: () -> List<String>): String {
        val magic = sniff(head)
        val declared = extension(name)
        if (magic == "html" && declared != "html" && declared != "htm")
            throw IllegalArgumentException("Файлът е уеб страница, а не книга. Свалете самата книга и я споделете отново.")
        if (declared == "kfx" || magic == "kfx") throw IllegalArgumentException(KFX_MESSAGE)
        fun archive(): String = zipKind(zipEntries())
            ?: throw IllegalArgumentException("Архивът не съдържа поддържана книга.")
        val matches = when (declared) {
            null -> false
            "epub", "docx", "cbz", "fb2.zip", "txt.zip" -> magic == "zip" || magic == "epub"
            "zip" -> false
            "pdf" -> magic == "pdf"
            "djvu", "djv" -> magic == "djvu"
            "cbr" -> magic == "rar"
            "mobi", "azw3" -> magic == "mobi"
            "fb2" -> magic == "fb2" || magic == "text"
            "txt" -> magic == "text" || magic == "fb2"
            "html", "htm" -> magic == "html" || magic == "text"
            else -> false
        }
        if (matches) return declared!!
        return when (magic) {
            "epub" -> "epub"
            "zip" -> if (declared == "cbr") "cbz" else archive()
            "pdf" -> "pdf"
            "djvu" -> "djvu"
            "rar" -> "cbr"
            "mobi" -> if (declared == "azw3") "azw3" else "mobi"
            "fb2" -> "fb2"
            "text" -> if (declared == null || declared !in zipFamily) "txt"
                else throw IllegalArgumentException("Съдържанието на файла не съответства на формата ${declared.uppercase()}.")
            else -> throw IllegalArgumentException(
                if (declared == null) "Форматът на файла не се поддържа."
                else "Съдържанието на файла не съответства на формата ${declared.uppercase()}.")
        }
    }

    /** Builds our own file name: never trust a shared name for paths. */
    fun safeName(display: String?, extension: String): String {
        val base = display.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val known = extension(base)
        val stem = (if (known != null) base.dropLast(known.length + 1) else base)
            .map { if (it.isLetterOrDigit() || it in " -_.,()!'") it else '_' }.joinToString("")
            .replace(Regex("_+"), "_").replace(Regex("\\s+"), " ").trim(' ', '.', '_').take(120)
            .ifBlank { "Книга" }
        val name = "$stem.$extension"
        return if (name.startsWith("extracted.")) "Книга-$name" else name
    }
}

internal sealed interface Incoming {
    data class Files(val uris: List<String>) : Incoming
    data class Link(val url: String, val chitankaBook: Int?) : Incoming
    data class TooMany(val count: Int) : Incoming
    data class Unsupported(val message: String) : Incoming

    companion object {
        const val LIMIT = 10
        const val LINK_MESSAGE = "Получен е линк, не файл. Отворете го в браузъра, свалете файла и го споделете отново."
        private val url = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
        private val chitanka = Regex("^https?://(?:www\\.)?chitanka\\.info/book/(\\d+)(?:[-./?#].*)?$", RegexOption.IGNORE_CASE)

        /** Interprets SEND, SEND_MULTIPLE and VIEW without touching Android classes. */
        fun parse(action: String?, streams: List<String>, data: String?, text: String?): Incoming {
            val files = when (action) {
                "android.intent.action.VIEW" -> listOfNotNull(data)
                "android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE" -> streams
                else -> return Unsupported("Действието не се поддържа.")
            }.filter(::acceptableUri).distinct()
            if (files.size > LIMIT) return TooMany(files.size)
            if (files.isNotEmpty()) return Files(files)
            val shared = text?.trim().orEmpty()
            val link = url.find(shared)?.value?.trimEnd('.', ',', ')', '»', '"')
            if (link != null && shared.length - link.length <= 300) {
                return Link(link, chitanka.find(link)?.groupValues?.get(1)?.toIntOrNull())
            }
            return Unsupported(if (shared.isNotBlank()) "Получен е текст, а не файл с книга." else "Няма файл за добавяне.")
        }

        /** Accepts content:// and file:// that do not point into private app or system storage. */
        fun acceptableUri(uri: String): Boolean {
            val lower = uri.lowercase()
            if (lower.startsWith("content://")) return true
            if (!lower.startsWith("file://")) return false
            val path = java.net.URI(uri).normalize().path ?: return false
            return !path.contains("/../") && listOf("/data/", "/proc/", "/system/", "/dev/").none { path.startsWith(it) }
        }

        fun chitankaFile(book: Int, format: String) = "https://chitanka.info/book/$book" + when (format) {
            "FB2" -> ".fb2.zip"
            "TXT" -> ".txt.zip"
            else -> ".epub"
        }
    }
}

internal data class FolderDoc(val uri: String, val tree: String, val name: String, val size: Long,
                              val modified: Long, val directory: Boolean = false, val documentId: String = "")

internal class FolderUnavailable(val tree: String) : Exception("Папката не е достъпна.")

internal object FolderWatch {
    const val MAX_FOLDERS = 3
    const val ANDROID_11_HINT = "Android 11 и по-новите версии не позволяват да изберете самата папка „Изтегляния“. " +
        "В прозореца за избор отворете „Изтегляния“, създайте подпапка, например „Книги“, и я изберете. Запазвайте книгите там или използвайте „Сподели“."
    const val REVOKED = "Няма достъп до следената папка или тя е изтрита. Изберете папката отново."

    data class Result(val fresh: List<FolderDoc>, val present: Set<String>, val broken: List<String>)

    fun candidates(docs: List<FolderDoc>) = docs.filter { !it.directory && BookFiles.watchable(it.name, it.size) }

    /** A file is new when we never saw it, or when it changed after the user decided about it. */
    fun isFresh(doc: FolderDoc, seen: SeenFile?) = seen == null || seen.size != doc.size || seen.modified != doc.modified

    suspend fun scan(trees: List<String>, permitted: (String) -> Boolean, list: suspend (String) -> List<FolderDoc>,
                     seen: Map<String, SeenFile>, settle: suspend () -> Unit): Result {
        val broken = mutableListOf<String>()
        val first = linkedMapOf<String, List<FolderDoc>>()
        for (tree in trees) {
            if (!permitted(tree)) { broken += tree; continue }
            try { first[tree] = candidates(list(tree)) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { broken += tree }
        }
        val present = first.values.flatten().map { it.uri }.toSet()
        val changed = first.mapValues { (_, docs) -> docs.filter { isFresh(it, seen[it.uri]) } }.filterValues { it.isNotEmpty() }
        if (changed.isEmpty()) return Result(emptyList(), present, broken)
        settle()
        val fresh = mutableListOf<FolderDoc>()
        for ((tree, docs) in changed) {
            val again = try { candidates(list(tree)).associateBy { it.uri } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { broken += tree; continue }
            fresh += docs.filter { doc -> again[doc.uri]?.let { it.size == doc.size && it.modified == doc.modified } == true }
        }
        return Result(fresh, present, broken.distinct())
    }
}
