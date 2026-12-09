package bg.krasimira.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookExtractionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun readsHtmlAndPreservesChapterPositions() {
        val file = folder.newFile("книга.html")
        file.writeText("<title>Книга</title><nav>Меню</nav><h1>Глава 1</h1><p>Български текст.</p><h2>Глава 2</h2>")
        val book = BookExtraction.extract(file)
        assertEquals("Книга", book.title)
        assertFalse(book.text.contains("Меню"))
        assertEquals("Глава 2", book.text.substring(book.chapters[1].offset))
    }

    @Test
    fun keepsEpubSpineOrderAndDecodesChapterFiles() {
        val file = folder.newFile("книга.epub")
        archive(file, mapOf(
            "META-INF/container.xml" to "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>",
            "OPS/book.opf" to """
                <package xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <metadata><dc:title>Моя книга</dc:title></metadata>
                  <manifest><item id="a" href="A.xhtml"/><item id="b" href="B.xhtml"/></manifest>
                  <spine><itemref idref="b"/><itemref idref="a"/></spine>
                </package>
            """.trimIndent(),
            "OPS/A.xhtml" to "<h1>Глава 2</h1><p>Втора глава.</p>",
            "OPS/B.xhtml" to "<h1>Глава 1</h1><p>Първа глава.</p>",
        ))
        val book = BookExtraction.extract(file)
        assertEquals("Моя книга", book.title)
        assertEquals(listOf("Глава 1", "Глава 2"), book.chapters.map { it.title })
    }

    @Test
    fun readsDocxParagraphRunsAndStyle() {
        val file = folder.newFile("книга.docx")
        archive(file, mapOf("word/document.xml" to """
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                <w:r><w:t>Глава 1</w:t></w:r></w:p>
                <w:p><w:r><w:t>Текст </w:t></w:r><w:r><w:t>за четене.</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()))
        val book = BookExtraction.extract(file)
        assertEquals(listOf(Chapter("Глава 1", 0)), book.chapters)
        assertEquals("Глава 1\n\nТекст за четене.", book.text)
    }

    @Test
    fun readsZippedFb2AndMetadata() {
        val file = folder.newFile("книга.fb2.zip")
        archive(file, mapOf("книга.fb2" to """
            <FictionBook><description><title-info><book-title>Заглавие</book-title>
              <author><first-name>Иван</first-name><last-name>Петров</last-name></author>
            </title-info></description><body><section><title><p>Глава 1</p></title>
              <p>Първи абзац.</p></section></body></FictionBook>
        """.trimIndent()))
        val book = BookExtraction.extract(file)
        assertEquals("Иван Петров", book.author)
        assertEquals("Заглавие", book.title)
        assertEquals("Глава 1\n\nПърви абзац.", book.text)
    }

    @Test
    fun epubNavAndNcxResolveSectionOffsets() {
        for (nav in listOf(true, false)) {
            val file = folder.newFile(if (nav) "nav.epub" else "ncx.epub")
            val route = if (nav) """<item id="toc" properties="nav" href="toc.xhtml"/>"""
                else """<item id="toc" media-type="application/x-dtbncx+xml" href="toc.ncx"/>"""
            archive(file, mapOf(
                "META-INF/container.xml" to """<container><rootfile full-path="OPS/package.opf"/></container>""",
                "OPS/package.opf" to """
                    <package><manifest>$route<item id="a" href="book.xhtml"/></manifest>
                    <spine><itemref idref="a"/></spine></package>
                """.trimIndent(),
                "OPS/book.xhtml" to """<p>Първи абзац.</p><section id="second"><p>Начало на главата.</p></section>""",
                (if (nav) "OPS/toc.xhtml" else "OPS/toc.ncx") to
                    if (nav) """<nav epub:type="toc"><a href="book.xhtml#second">Втора глава</a></nav>"""
                    else """<ncx><navMap><navPoint><navLabel><text>Втора глава</text></navLabel><content src="book.xhtml#second"/></navPoint></navMap></ncx>""",
            ))
            val book = BookExtraction.extract(file)
            val chapter = book.chapters.single()
            assertEquals("Втора глава", chapter.title)
            assertEquals("Начало на главата.", book.text.substring(chapter.offset))
        }
    }

    private fun archive(file: File, entries: Map<String, String>) = ZipOutputStream(file.outputStream()).use {
        for ((path, text) in entries) {
            it.putNextEntry(ZipEntry(path))
            it.write(text.toByteArray())
            it.closeEntry()
        }
    }
}
