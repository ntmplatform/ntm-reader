package bg.krasimira.reader

import kotlinx.serialization.json.*
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class GlasBgModelTest {
    private fun resource(path: String) = requireNotNull(javaClass.classLoader?.getResourceAsStream(path))
    private fun json(path: String) = resource(path).bufferedReader().use { Json.parseToJsonElement(it.readText()) }

    @Test
    fun completeFrontendAndDurationsMatchGoldens() {
        GlasBgModel { resource("bgmtts/$it") }.use { model ->
            val ft = model.frontend
            for (record in json("golden/golden_frontend.json").jsonObject.getValue("cases").jsonArray) {
                val c = record.jsonObject
                fun str(key: String) = c.getValue(key).jsonPrimitive.contentOrNull
                val input = requireNotNull(str("input"))
                assertEquals(input, str("alone_text"), ft.alone(input))
                val sample = ft.alone(input) ?: input
                assertEquals(input, str("normalize_text_grave"), ft.normalized(sample))
                val stressed = model.stressed(sample)
                assertEquals(input, str("stress_text"), stressed)
                val sentences = c.getValue("sentences").jsonArray
                assertEquals(input, sentences.size, ft.sentences(stressed).size)
                for ((sentence, expected) in ft.sentences(stressed).zip(sentences)) {
                    val e = expected.jsonObject
                    assertEquals(e.getValue("text").jsonPrimitive.content, sentence)
                    val ipa = ft.ipa(sentence)
                    assertEquals(sentence, e.getValue("ipa").jsonPrimitive.content, ipa)
                    val ids = ft.ids(ipa)
                    assertArrayEquals(e.getValue("token_ids").jsonArray.map { it.jsonPrimitive.int }.toIntArray(), ids)
                    for ((voice, key) in listOf(0 to "dur_woman", 1 to "dur_man")) {
                        val target = e.getValue(key).jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
                        assertArrayEquals(target, model.durations(ids, voice), 1e-3f)
                    }
                }
            }
        }
    }

    @Test
    fun referenceAudioMatchesSampleCountAndEnergy() {
        GlasBgModel { resource("bgmtts/$it") }.use { model ->
            for (record in json("golden/golden_audio.json").jsonArray) {
                val c = record.jsonObject
                fun field(key: String) = c.getValue(key).jsonPrimitive
                val sample = field("text").content
                val wave = model.synthesize(sample, field("voice").content, field("speed").double)
                assertEquals(sample, field("samples").int, wave.size)
                val rms = sqrt(wave.sumOf { (it * it).toDouble() } / wave.size)
                val peak = wave.maxOf { abs(it) }.toDouble()
                assertEquals(sample, field("rms").double, rms, field("rms").double * .10)
                assertEquals(sample, field("peak").double, peak, field("peak").double * .20)
            }
        }
    }
}
