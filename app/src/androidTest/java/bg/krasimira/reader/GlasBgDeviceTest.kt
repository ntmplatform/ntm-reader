package bg.krasimira.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sqrt

/** Runs the Глас БГ goldens on Android's own regex, ICU and ONNX Runtime, not only on the JVM. */
@RunWith(AndroidJUnit4::class)
class GlasBgDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun json(name: String) = requireNotNull(javaClass.classLoader?.getResourceAsStream(name))
        .bufferedReader().use { Json.parseToJsonElement(it.readText()) }

    @Test
    fun largeBookSentencesDoNotExhaustNativeMemory() {
        val paragraph = "Луче работи като журналист на свободна практика. Тя пише всеки ден, а вечер чете книги! [мъж] Пиетро се връща късно?"
        val book = buildString { repeat(2500) { append(paragraph).append("\n\n") } }
        System.gc()
        val before = android.os.Debug.getNativeHeapAllocatedSize()
        val sentences = BulgarianText.sentences(book)
        val chunks = BulgarianText.chunks(book, 550, 2000)
        BookSpeechPlan(book, object : SpeechEngine {
            override val id = "bgmtts"
            override val title = "test"
            override suspend fun voices() = emptyList<ReaderVoice>()
            override suspend fun synthesize(input: SpeechInput) = error("not used")
        }, "woman", emptyMap())
        val grown = android.os.Debug.getNativeHeapAllocatedSize() - before
        assertEquals(5000, sentences.size)
        assertTrue(chunks.isNotEmpty())
        assertTrue("Нативната памет нарасна с ${grown / 1_000_000} MB", grown < 150_000_000)
    }

    @Test
    fun frontendAndAudioMatchGoldensOnDevice() {
        GlasBgModel { context.assets.open("bgmtts/$it") }.use { model ->
            val ft = model.frontend
            for (record in json("golden_frontend.json").jsonObject.getValue("cases").jsonArray) {
                val c = record.jsonObject
                fun str(key: String) = c.getValue(key).jsonPrimitive.contentOrNull
                val input = requireNotNull(str("input"))
                val sample = ft.alone(input) ?: input
                assertEquals(input, str("alone_text"), ft.alone(input))
                assertEquals(input, str("normalize_text_grave"), ft.normalized(sample))
                val stressed = model.stressed(sample)
                assertEquals(input, str("stress_text"), stressed)
                for ((sentence, expected) in ft.sentences(stressed).zip(c.getValue("sentences").jsonArray)) {
                    val ipa = ft.ipa(sentence)
                    assertEquals(sentence, expected.jsonObject.getValue("ipa").jsonPrimitive.content, ipa)
                    assertArrayEquals(expected.jsonObject.getValue("token_ids").jsonArray.map { it.jsonPrimitive.int }.toIntArray(), ft.ids(ipa))
                }
            }
            for (record in json("golden_audio.json").jsonArray) {
                val c = record.jsonObject
                val text = c.getValue("text").jsonPrimitive.content
                val wave = model.synthesize(text, c.getValue("voice").jsonPrimitive.content, c.getValue("speed").jsonPrimitive.double)
                val samples = c.getValue("samples").jsonPrimitive.int
                // The decoder adds random excitation and silence is trimmed in 240-sample blocks (10 ms),
                // so one block either way is the natural run-to-run variation on the device.
                assertTrue("$text: ${wave.size} vs $samples", kotlin.math.abs(wave.size - samples) <= 240)
                val rms = sqrt(wave.sumOf { (it * it).toDouble() } / wave.size)
                assertEquals(text, c.getValue("rms").jsonPrimitive.double, rms, c.getValue("rms").jsonPrimitive.double * .10)
            }
            assertTrue(model.synthesize("Книга, споделена през „Сподели“ от файловия мениджър.", "woman", 1.0).size > 24000)
            assertTrue(model.synthesize("Отворих Facebook и Google Chrome на телефона.", "man", 1.0).size > 24000)
        }
    }
}
