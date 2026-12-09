package bg.krasimira.reader

internal class BookSpeechPlan(
    private val source: String,
    private val engine: SpeechEngine,
    private val voice: String,
    prefs: Map<String, String>,
) {
    val spans = BulgarianText.chunks(source, engine.maxChars, engine.maxBytes)
    private val replacements = prefs["dictionary"].orEmpty().lineSequence().mapNotNull { line ->
        if (line.trimStart().startsWith('#') || '=' !in line) null
        else line.substringBefore('=').trim().takeIf(String::isNotEmpty)?.let { it to line.substringAfter('=').trim() }
    }.toMap()
    private val paragraphPause = prefs["pauseMs"]?.toIntOrNull()?.coerceIn(0, 10000) ?: 600
    val signature = when (engine.id) {
        "bgmtts" -> GlasBgModel.REVISION
        "elevenlabs" -> prefs["elevenModel"].orEmpty()
        "custom" -> listOf("customUrl", "customBody", "customHeader", "customField", "customResponse")
            .joinToString("\u0000") { prefs[it].orEmpty() }
        else -> ""
    }
    private val tagPattern = Regex("""(?iu)\[\s*(мъжки|мъж|man|женски|жена|woman)\s*]""")
    private val activeVoices = if (engine.id == "bgmtts") {
        val tags = tagPattern.allMatches(source, 1).iterator()
        var upcoming = if (tags.hasNext()) tags.next() else null
        var active = voice
        spans.map { span ->
            while (upcoming != null && upcoming!!.first.first < span.start) {
                val value = upcoming!!.second.lowercase()
                active = if (value in setOf("мъж", "мъжки", "man")) "man" else "woman"
                upcoming = if (tags.hasNext()) tags.next() else null
            }
            active
        }
    } else null

    data class Request(val speech: SpeechInput, val pauseMs: Int)
    fun request(index: Int): Request {
        val previous = spans.getOrNull(index - 1)
        val current = spans[index]
        val next = spans.getOrNull(index + 1)
        val replacement = BulgarianText.pronounce(current.text, replacements)
        val paragraph = next != null && source.substring(current.end, next.start).contains("\n\n")
        return Request(SpeechInput(replacement, activeVoices?.get(index) ?: voice, 1.0,
            previous?.text.orEmpty(), next?.text.orEmpty()), if (paragraph) paragraphPause else 0)
    }
}
