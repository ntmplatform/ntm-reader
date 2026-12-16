package bg.krasimira.reader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GlasBgGoldenTest {
    @Test
    fun frameRoundingMatchesReferenceAtBothRates() {
        val fixtures = resources("golden/golden_frontend.json")
            .let(Json::parseToJsonElement).jsonObject.getValue("cases").jsonArray
        val symbols = resources("bgmtts/symbols.json").let(Json::parseToJsonElement)
            .jsonArray.map { it.jsonPrimitive.content }
        val punctuation = symbols.indices.filter { symbols[it] in GlasBgFrames.PUNCTUATION }.toSet()
        for (case in fixtures) {
            for (record in case.jsonObject.getValue("sentences").jsonArray) {
                val sentence = record.jsonObject
                val tokens = sentence.getValue("token_ids").jsonArray.map { it.jsonPrimitive.int }.toIntArray()
                val durations = sentence.getValue("dur_woman").jsonArray
                    .map { it.jsonPrimitive.double.toFloat() }.toFloatArray()
                for ((rate, key) in listOf(1.0 to "frames_woman_speed1_wordgap1", 1.3 to "frames_woman_speed1_3")) {
                    val expected = sentence.getValue(key).jsonArray.map { it.jsonPrimitive.int }.toIntArray()
                    assertArrayEquals(sentence.getValue("ipa").jsonPrimitive.content, expected,
                        GlasBgFrames.allocate(durations, tokens, rate, symbols.indexOf(" "), punctuation))
                }
            }
        }
    }

    @Test
    fun transcribesBulgarianSoundsLikeReference() {
        assertEquals("bˈɤɫɡarski", BulgarianPhonemes.transcribe("български", 0))
        assertEquals("lˈɛt", BulgarianPhonemes.transcribe("лед", 0))
        assertEquals("z", BulgarianPhonemes.transcribe("с", null, "брат"))
        assertEquals("lʲulʲˈak", BulgarianPhonemes.transcribe("люляк", 1))
        assertEquals("dʒˈas", BulgarianPhonemes.transcribe("джаз", 0))
        assertEquals("ˈi", BulgarianPhonemes.transcribe("ѝ", null))
    }

    @Test
    fun stressModelInputsMatchReferenceForNormalizedFixtureText() {
        val fixed = resources("bgmtts/fixed-stress.tsv").lineSequence().filter(String::isNotBlank)
            .associate { line -> line.substringBefore('\t') to line.substringAfter('\t').toInt() }
        val model = GlasBgStress(resources("bgmtts/vocab.txt").lines().joinToString("\r\n"), fixed)
        val cases = Json.parseToJsonElement(resources("golden/golden_frontend.json")).jsonObject
            .getValue("cases").jsonArray
        for (case in cases) {
            val item = case.jsonObject
            val label = item.getValue("input").jsonPrimitive.content
            val observed = model.prepare(item.getValue("normalize_text_grave").jsonPrimitive.content)
            val expected = item.getValue("stress_features").jsonArray
            assertEquals(label, expected.size, observed.size)
            for ((segment, fixture) in observed.zip(expected)) {
                if (fixture == JsonNull) {
                    assertEquals(label, null, segment.features)
                    continue
                }
                val record = fixture.jsonObject
                fun row(key: String) = record.getValue(key).jsonArray.map { it.jsonPrimitive.int }
                fun matrix(key: String) = record.getValue(key).jsonArray
                    .map { it.jsonArray.map { value -> value.jsonPrimitive.int } }
                val result = requireNotNull(segment.features)
                assertEquals(label, row("ids"), result.ids)
                assertEquals(label, row("tok_word"), result.tokenWords)
                assertEquals(label, matrix("chars"), result.characters)
                assertEquals(label, matrix("vpos"), result.vowelPositions)
                assertEquals(label, matrix("vmask"), result.vowelMask)
                assertEquals(label, record.getValue("cap").jsonArray.map { it.jsonPrimitive.double.toFloat() },
                    result.capitalized)
            }
        }
    }

    private fun resources(name: String): String =
        requireNotNull(javaClass.classLoader?.getResourceAsStream(name)).bufferedReader().use { it.readText() }
}
