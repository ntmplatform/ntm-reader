package bg.krasimira.reader

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import org.jsoup.parser.Parser
import java.io.File
import java.net.URI
import java.util.zip.ZipFile

internal data class Chapter(val title: String, val offset: Int)
internal data class ExtractedBook(
    val text: String,
    val chapters: List<Chapter>,
    val title: String? = null,
    val author: String? = null,
)

internal object BookExtraction {
    private val headings = Regex("^(?:глава|част)\\s+\\d+", RegexOption.IGNORE_CASE)

    fun extract(file: File): ExtractedBook = when (file.extension.lowercase()) {
        "txt" -> fromPlain(BulgarianText.decode(file.readBytes()).value)
        "html", "htm" -> html(BulgarianText.decode(file.readBytes()).value)
        "docx" -> ZipFile(file).use(::docx)
        "epub" -> ZipFile(file).use(::epub)
        "fb2" -> fb2(file.readBytes())
        "zip" -> ZipFile(file).use { archive ->
            val entry = archive.entries().asSequence().firstOrNull {
                !it.isDirectory && it.name.endsWith(".fb2", ignoreCase = true)
            } ?: error("Архивът не съдържа книга във формат FB2.")
            fb2(archive.read(entry.name))
        }
        "kfx" -> error("Форматът KFX не може да се отвори. Ако имате право да конвертирате книгата, използвайте Calibre за EPUB версия.")
        else -> error("Форматът на файла не може да се извлече с този модул.")
    }

    internal fun fromPlain(input: String): ExtractedBook {
        val builder = Builder()
        input.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\\n\\s*\\n")).forEach { block ->
            val lines = block.lines()
            if (lines.firstOrNull()?.trim()?.let { headings.containsMatchIn(it) || it.startsWith("# ") } == true) {
                builder.add(lines.first().trim().removePrefix("# "), true)
                builder.add(lines.drop(1).joinToString("\n"))
            } else {
                builder.add(block)
            }
        }
        return builder.finish()
    }

    fun fromMarkup(pages: List<String>, title: String?, author: String?): ExtractedBook {
        val builder = Builder()
        pages.forEach { addHtml(Jsoup.parse(it).body(), builder) }
        return builder.finish(title, author)
    }

    private fun html(input: String): ExtractedBook {
        val document = Jsoup.parse(input)
        val builder = Builder()
        addHtml(document.body(), builder)
        return builder.finish(document.title().takeIf(String::isNotBlank),
            document.selectFirst("meta[name=author]")?.attr("content"))
    }

    private fun addHtml(root: Element, builder: Builder) {
        root.select("script,style,nav,noscript,header,footer").remove()
        val blocks = root.select("h1,h2,h3,h4,h5,h6,p,li,blockquote,pre")
        if (blocks.isEmpty()) builder.add(root.text())
        else for (block in blocks) {
            if (block.parents().any { it in blocks }) continue
            val marked = block.attr("data-krasimira-toc").ifBlank {
                block.parents().firstOrNull { it.hasAttr("data-krasimira-toc") }
                    ?.let { parent -> parent.attr("data-krasimira-toc").also { parent.removeAttr("data-krasimira-toc") } }
                    .orEmpty()
            }
            if (marked.isNotBlank()) builder.mark(marked)
            builder.add(block.text(), marked.isBlank() && block.normalName().matches(Regex("h[1-6]")))
        }
    }

    private fun docx(archive: ZipFile): ExtractedBook {
        val builder = Builder()
        val input = archive.read("word/document.xml")
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(input.inputStream(), null)
        }
        var paragraphDepth = 0
        var style = ""
        val text = StringBuilder()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when {
                parser.eventType == XmlPullParser.START_TAG && parser.name == "p" -> {
                    paragraphDepth = parser.depth
                    style = ""
                    text.clear()
                }
                parser.eventType == XmlPullParser.START_TAG && paragraphDepth > 0 -> when (parser.name) {
                    "pStyle" -> style = (0 until parser.attributeCount).firstOrNull {
                        parser.getAttributeName(it) == "val"
                    }?.let(parser::getAttributeValue).orEmpty()
                    "t" -> text.append(parser.nextText())
                    "tab", "br", "cr" -> text.append(' ')
                }
                parser.eventType == XmlPullParser.END_TAG && paragraphDepth == parser.depth && parser.name == "p" -> {
                    builder.add(text.toString(), style.startsWith("Heading", ignoreCase = true) ||
                        style.startsWith("Заглавие", ignoreCase = true))
                    paragraphDepth = 0
                }
            }
            parser.next()
        }
        val properties = archive.getEntry("docProps/core.xml")?.let { xml(archive.read(it.name)) }
        return builder.finish(properties?.getElementsByTag("dc:title")?.firstOrNull()?.text(),
            properties?.getElementsByTag("dc:creator")?.firstOrNull()?.text())
    }

    private fun epub(archive: ZipFile): ExtractedBook {
        val container = xml(archive.read("META-INF/container.xml"))
        val packagePath = container.getElementsByTag("rootfile").firstOrNull()?.attr("full-path")
            ?: error("В EPUB липсва описанието на книгата.")
        val opf = xml(archive.read(packagePath))
        val entries = opf.getElementsByTag("item")
        val manifest = entries.associate { it.attr("id") to it.attr("href") }
        val builder = Builder()
        val toc = mutableMapOf<String, MutableList<Pair<String?, String>>>()
        fun addToC(base: String, href: String, text: String) {
            if (href.isBlank() || text.isBlank()) return
            val link = resolved(base, href)
            val path = link.path.trimStart('/')
            toc.getOrPut(path) { mutableListOf() } += link.fragment to text
        }
        val nav = entries.firstOrNull { "nav" in it.attr("properties").split(' ') }
        if (nav != null) {
            val navPath = resolved(packagePath, nav.attr("href")).path.trimStart('/')
            val navRoot = Jsoup.parse(archive.read(navPath).decodeToString())
            val sections = navRoot.getElementsByTag("nav")
            val primary = sections.firstOrNull { it.attr("epub:type") == "toc" } ?: sections.firstOrNull()
            primary?.select("a[href]")?.forEach { addToC(navPath, it.attr("href"), it.text()) }
        } else {
            val ncx = entries.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" }
            if (ncx != null) {
                val path = resolved(packagePath, ncx.attr("href")).path.trimStart('/')
                xml(archive.read(path)).getElementsByTag("navPoint").forEach { point ->
                    val label = point.children().firstOrNull { it.normalName().equals("navlabel", true) }?.text().orEmpty()
                    val source = point.children().firstOrNull { it.normalName() == "content" }?.attr("src").orEmpty()
                    addToC(path, source, label)
                }
            }
        }
        for (reference in opf.getElementsByTag("itemref")) {
            val href = manifest[reference.attr("idref")] ?: continue
            val chapterPath = resolved(packagePath, href).path.trimStart('/')
            val body = Jsoup.parse(archive.read(chapterPath).decodeToString()).body()
            val marks = toc[chapterPath].orEmpty()
            for ((anchor, title) in marks) {
                if (anchor == null) builder.mark(title)
                else {
                    val element = body.getElementById(anchor)
                    if (element != null) element.attr("data-krasimira-toc", title)
                }
            }
            addHtml(body, builder)
        }
        return builder.finish(opf.getElementsByTag("dc:title").firstOrNull()?.text(),
            opf.getElementsByTag("dc:creator").firstOrNull()?.text())
    }

    private fun resolved(base: String, link: String): URI =
        URI(null, null, "/$base", null).resolve(link.replace(" ", "%20")).normalize()

    private fun fb2(input: ByteArray): ExtractedBook {
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(input.inputStream(), null)
        }
        var bodyDepth = 0
        var titleDepth = 0
        var captureDepth = 0
        var captured = ""
        var authorDepth = 0
        var title: String? = null
        val names = linkedMapOf<String, String>()
        val authorParts = listOf("first-name", "middle-name", "last-name")
        val paragraph = StringBuilder()
        val heading = StringBuilder()
        val builder = Builder()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (val name = parser.name) {
                    "body" -> if (parser.getAttributeValue(null, "name") != "notes") bodyDepth = parser.depth
                    "title" -> if (bodyDepth != 0 && titleDepth == 0) {
                        heading.clear()
                        titleDepth = parser.depth
                    }
                    "p", "v", "subtitle" -> if (bodyDepth != 0 && captureDepth == 0) {
                        paragraph.clear()
                        captureDepth = parser.depth
                        captured = name
                    }
                    "book-title" -> if (bodyDepth == 0 && title == null) title = parser.nextText()
                    "author" -> if (bodyDepth == 0 && names.isEmpty()) authorDepth = parser.depth
                    in authorParts -> if (authorDepth > 0) names[name] = parser.nextText()
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (captureDepth > 0) paragraph.append(parser.text)
                XmlPullParser.END_TAG -> {
                    if (captureDepth == parser.depth) {
                        val value = paragraph.toString().trim()
                        if (titleDepth > 0) {
                            if (heading.isNotEmpty()) heading.append(' ')
                            heading.append(value)
                        } else builder.add(value, captured == "subtitle")
                        captureDepth = 0
                    }
                    if (titleDepth == parser.depth && parser.name == "title") {
                        builder.add(heading.toString(), true)
                        titleDepth = 0
                    }
                    if (authorDepth == parser.depth && parser.name == "author") authorDepth = 0
                    if (bodyDepth == parser.depth && parser.name == "body") bodyDepth = 0
                }
            }
            parser.next()
        }
        return builder.finish(title, authorParts.mapNotNull(names::get).joinToString(" "))
    }

    private fun xml(bytes: ByteArray) = bytes.inputStream().use { Jsoup.parse(it, null, "", Parser.xmlParser()) }

    private fun ZipFile.read(name: String): ByteArray {
        val entry = getEntry(name) ?: error("В архива липсва необходима част от книгата.")
        require(entry.size in 0..64_000_000L) { "Част от архива е прекалено голяма." }
        return getInputStream(entry).use { it.readBytes() }
    }

    private class Builder {
        private val content = StringBuilder()
        private val chapters = mutableListOf<Chapter>()

        fun mark(title: String) {
            val offset = if (content.isNotEmpty()) content.length + 2 else 0
            if (chapters.lastOrNull()?.offset != offset) chapters += Chapter(title, offset)
        }

        fun add(value: String, heading: Boolean = false) {
            val normalized = BulgarianText.normalize(value)
            if (normalized.isEmpty()) return
            if (content.isNotEmpty()) content.append("\n\n")
            if (heading && chapters.lastOrNull()?.offset != content.length) chapters += Chapter(normalized, content.length)
            content.append(normalized)
        }

        fun finish(title: String? = null, author: String? = null) =
            ExtractedBook(content.toString(), chapters.toList(),
                title?.takeIf(String::isNotBlank), author?.takeIf(String::isNotBlank))
    }
}
