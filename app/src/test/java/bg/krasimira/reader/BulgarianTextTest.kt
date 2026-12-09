package bg.krasimira.reader

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BulgarianTextTest {
    @Test
    fun detectsBulgarianWindowsEncoding() {
        val sample = "Вчера четох книга на български."
        assertEquals(DecodedText(sample, "Windows-1251"), BulgarianText.decode(sample.toByteArray(Charset.forName("windows-1251"))))
        assertEquals(DecodedText(sample, "UTF-8 BOM"), BulgarianText.decode(byteArrayOf(-17, -69, -65) + sample.toByteArray()))
    }

    @Test
    fun keepsInitialsAbbreviationsDatesAndDecimalsTogether() {
        val first = "На 12.05.2024 г. А. Б. Иванов плати 3.14 лв. в гр. София."
        assertEquals(listOf(first, "После си тръгна."), BulgarianText.sentences("$first После си тръгна.").map { it.text })
    }

    @Test
    fun chunksStayInsideUtf8BudgetAndCharacterPositionsRemainStable() {
        val text = "Много дълъг български абзац с продължение. ".repeat(600).trim()
        val spans = BulgarianText.chunks(text, 4500, 4500)
        assertTrue(spans.size > 1)
        assertTrue(spans.all { it.text.toByteArray().size <= 4500 && it.text == text.substring(it.start, it.end) })
        assertTrue(spans.zipWithNext().all { (left, right) -> left.end <= right.start })
        val offset = 750
        assertTrue(offset in spans[BulgarianText.locate(spans, offset)].let { it.start until it.end })
    }

    @Test
    fun pronunciationChangesWholeWordsOnly() {
        assertEquals("академия и банан", BulgarianText.pronounce("БАН и банан", mapOf("бан" to "академия")))
    }
}
