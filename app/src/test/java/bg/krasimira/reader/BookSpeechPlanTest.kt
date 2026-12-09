package bg.krasimira.reader

import kotlinx.coroutines.runBlocking
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

internal class MockTtsEngine : SpeechEngine {
    override val id = "bgmtts"
    override val title = "Тестов глас"
    override val offline = true
    override val maxChars = 58
    override suspend fun voices() = listOf(ReaderVoice("woman", "Жена"), ReaderVoice("man", "Мъж"))
    override suspend fun synthesize(input: SpeechInput): SpeechResult {
        val samples = FloatArray(input.text.length.coerceAtLeast(1) * 240) { index ->
            (.05 * sin(2 * PI * 330 * index / 24000)).toFloat()
        }
        return SpeechResult(GlasBgModel.pcmWave(samples), "wav")
    }
}

class BookSpeechPlanTest {
    @Test
    fun activeTagAndDictionaryAreSharedAcrossParagraphs() = runBlocking {
        val input = "[мъж] Това е първият откъс на БАН.\n\nТова е вторият откъс.\n\n[жена] И последен."
        val engine = MockTtsEngine()
        val plan = BookSpeechPlan(input, engine, "woman", mapOf("dictionary" to "БАН=академия", "pauseMs" to "700"))
        assertEquals(3, plan.spans.size)
        assertTrue(plan.request(0).speech.text.contains("академия"))
        assertEquals("man", plan.request(1).speech.voice)
        assertEquals(700, plan.request(1).pauseMs)
        assertEquals(0, plan.request(2).pauseMs)
        val audio = engine.synthesize(plan.request(1).speech)
        assertEquals("RIFF", audio.bytes.copyOfRange(0, 4).decodeToString())
    }
}
