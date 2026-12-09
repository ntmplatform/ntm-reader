package bg.krasimira.reader

internal object BulgarianPhonemes {
    const val VOWELS = "аеиоуъюяѝ"
    private val vowelSounds = "aɛiiɔuɤua"
    private val vowelMap = "аеиѝоуъюя".zip(vowelSounds).associate { (letter, ipa) -> letter to ipa.toString() }
    private val consonants = mapOf(
        'б' to "b", 'в' to "v", 'г' to "ɡ", 'д' to "d", 'ж' to "ʒ", 'з' to "z",
        'й' to "j", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'п' to "p",
        'р' to "r", 'с' to "s", 'т' to "t", 'ф' to "f", 'х' to "x",
        'ц' to "ts", 'ч' to "tʃ", 'ш' to "ʃ",
    )
    private val digraphs = mapOf("дж" to "dʒ", "дз" to "dz")
    private val devoice = mapOf("b" to "p", "d" to "t", "ɡ" to "k", "v" to "f", "z" to "s",
        "ʒ" to "ʃ", "dz" to "ts", "dʒ" to "tʃ")
    private val voice = devoice.entries.associate { (voiced, voiceless) -> voiceless to voiced }
    private val voiceless = voice.keys + "x"
    private val obstruents = devoice.keys + voiceless
    private val front = setOf("ɛ", "i")

    private data class Segment(
        var sound: String,
        val vowel: Boolean = false,
        var palatal: Boolean = false,
        val stressed: Boolean = false,
    )

    fun transcribe(word: String, stress: Int?, nextWord: String? = null): String {
        val letters = word.lowercase()
        val vowels = letters.filter { it in VOWELS }
        val stressedVowel = stress ?: vowels.indexOf('ѝ').takeIf { it >= 0 }
        require(stressedVowel == null || stressedVowel in vowels.indices)
        val segments = mutableListOf<Segment>()
        var vowelIndex = 0
        var i = 0
        while (i < letters.length) {
            val letter = letters[i]
            val pair = letters.substring(i, (i + 2).coerceAtMost(letters.length))
            val digraph = digraphs[pair]
            if (digraph != null) {
                segments += Segment(digraph)
                i += 2
                continue
            }
            val previous = segments.lastOrNull()
            when {
                letter in VOWELS -> {
                    if (letter in "юя") {
                        if (previous != null && !previous.vowel && previous.sound != "j" &&
                            i > 0 && letters[i - 1] != 'ь'
                        ) previous.palatal = true
                        else segments += Segment("j")
                    }
                    segments += Segment(vowelMap.getValue(letter), vowel = true, stressed = vowelIndex == stressedVowel)
                    vowelIndex++
                }
                letter == 'ь' -> {
                    if (previous != null && !previous.vowel) previous.palatal = true
                    else segments += Segment("j")
                }
                letter == 'щ' -> {
                    segments += Segment("ʃ")
                    segments += Segment("t")
                }
                letter in consonants -> segments += Segment(consonants.getValue(letter))
                else -> throw IllegalArgumentException("Неразпозната буква в българска дума.")
            }
            i++
        }
        var following: String? = nextWord?.lowercase()?.takeIf(String::isNotEmpty)?.take(2)?.let { start ->
            val sound = if (start[0] == 'щ') "ʃ" else digraphs[start] ?: consonants[start[0]]
            sound?.takeIf { it in obstruents }.orEmpty()
        }
        for (segment in segments.asReversed()) {
            if (!segment.vowel && segment.sound in obstruents) {
                segment.sound = when {
                    following == null || following in voiceless -> devoice[segment.sound] ?: segment.sound
                    following in devoice && following != "v" -> voice[segment.sound] ?: segment.sound
                    else -> segment.sound
                }
            }
            following = if (!segment.vowel && segment.sound in obstruents) segment.sound else ""
        }
        return buildString {
            segments.forEachIndexed { index, segment ->
                if (segment.vowel) {
                    if (segment.stressed) append("ˈ")
                    append(segment.sound)
                } else {
                    val next = segments.getOrNull(index + 1)
                    val softL = next?.vowel == true && next.sound in front
                    append(if (segment.sound == "l" && !segment.palatal && !softL) "ɫ" else segment.sound)
                    if (segment.palatal) append("ʲ")
                }
            }
        }
    }
}
