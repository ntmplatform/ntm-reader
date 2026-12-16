package bg.krasimira.reader

import org.mozilla.universalchardet.UniversalDetector
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.Locale

internal data class DecodedText(val value: String, val encoding: String)
internal data class SpeechSpan(val start: Int, val end: Int, val text: String)

/**
 * Finds every match with a single Matcher. Kotlin's findAll creates a new Matcher per match, and Android's ICU
 * copies the whole input into native memory each time, which for a full book exhausts the device memory.
 */
internal fun Regex.allMatches(input: CharSequence, group: Int = 0): List<Pair<IntRange, String>> {
    val matcher = toPattern().matcher(input)
    return buildList { while (matcher.find()) add((matcher.start() until matcher.end()) to matcher.group(group).orEmpty()) }
}

internal object BulgarianText {
    private val boundary = Regex("""[.!?…]+[»”“"]*\s+(?=[\p{Lu}„"“«—–-])""")
    private val abbreviation = Regex(
        """(?<![\p{L}\p{M}\p{N}_])(?:г|гр|ул|бул|т\.е|т\.н|напр|др|с|проф|д-р|инж|стр|вж|чл|ал|т|млн|млрд|хил|лв|ок|в|бел\.\s*ред)\.$""",
        RegexOption.IGNORE_CASE,
    )
    private val initial = Regex("""(?<![\p{L}\p{M}\p{N}_])[\p{Lu}]\.$""")
    private val paragraphBreak = Regex("""\n[\p{Zs}\t]*\n(?:[\p{Zs}\t]*\n)*""")

    fun decode(bytes: ByteArray): DecodedText {
        fun read(charset: Charset, offset: Int = 0): String? = try {
            charset.newDecoder().decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
        val bom = bytes.size >= 3 && bytes[0] == 0xef.toByte() &&
            bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()
        val cp1251 = Charset.forName("windows-1251")
        val decoded = read(Charsets.UTF_8, if (bom) 3 else 0)?.let {
            DecodedText(it, if (bom) "UTF-8 BOM" else "UTF-8")
        } ?: read(cp1251)?.let { DecodedText(it, "Windows-1251") } ?: run {
            val detector = UniversalDetector().apply {
                handleData(bytes)
                dataEnd()
            }
            val encoding = detector.detectedCharset
                ?: throw IllegalArgumentException("Кодирането на текста не може да се разпознае.")
            DecodedText(requireNotNull(read(Charset.forName(encoding))), encoding)
        }
        val invalidCharacters = decoded.value.count { it == '\uFFFD' || it == '\u0000' }
        val mojibakePairs = Regex("""[РС][^\sА-Яа-я\p{Punct}]""").allMatches(decoded.value).size
        val letters = decoded.value.count(Char::isLetter)
        require(invalidCharacters == 0 && (letters < 20 || mojibakePairs * 6 < letters)) {
            "Кирилицата е повредена. Запазете файла като UTF-8."
        }
        return decoded
    }

    fun normalize(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')
        .replace(Regex("""[^\S\n]+"""), " ")
        .replace(Regex("""[\p{Cf}\p{Cc}&&[^\n]]"""), "")
        .replace(Regex("""(?<=\p{L})-\n (?=\p{Ll})|(?<=\p{L})-\n(?=\p{Ll})"""), "")
        .let { paragraphBreak.split(it).map { block -> block.replace('\n', ' ').trim() } }
        .filter(String::isNotBlank).joinToString("\n\n")

    fun pronounce(text: String, dictionary: Map<String, String>): String {
        if (dictionary.isEmpty()) return text
        val entries = dictionary.entries.associate { it.key.lowercase(Locale.ROOT) to it.value }
        val alternatives = entries.keys.sortedByDescending(String::length).joinToString("|", transform = Regex::escape)
        return Regex("""(?<![\p{L}\p{M}\p{N}_])(?:$alternatives)(?![\p{L}\p{M}\p{N}_])""",
            RegexOption.IGNORE_CASE).replace(text) { entries.getValue(it.value.lowercase(Locale.ROOT)) }
    }

    fun sentences(text: String): List<SpeechSpan> {
        val result = mutableListOf<SpeechSpan>()
        var start = 0
        fun append(end: Int) {
            val raw = text.substring(start, end)
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val offset = start + raw.indexOf(trimmed)
                result += SpeechSpan(offset, offset + trimmed.length, trimmed)
            }
        }
        val separators = (boundary.allMatches(text).map { it to false } +
            paragraphBreak.allMatches(text).map { it to true }).sortedBy { it.first.first.first }
        for ((match, paragraph) in separators) {
            val (range, value) = match
            if (range.first < start) continue
            val end = if (paragraph) range.first else range.first + value.trimEnd().length
            val candidate = text.substring(start, end).trimEnd('»', '”', '“', '"')
            if (!paragraph && (abbreviation.containsMatchIn(candidate) || initial.containsMatchIn(candidate))) continue
            append(end)
            start = range.last + 1
        }
        append(text.length)
        return result
    }

    fun chunks(text: String, characterLimit: Int, byteLimit: Int, maxSentences: Int = 3): List<SpeechSpan> {
        require(characterLimit >= 2 && byteLimit >= 4 && maxSentences > 0)
        val result = mutableListOf<SpeechSpan>()
        var group: SpeechSpan? = null
        var members = 0
        fun fits(value: String) = value.length <= characterLimit && value.toByteArray().size <= byteLimit

        for (sentence in sentences(text)) {
            var start = sentence.start
            while (start < sentence.end) {
                val remainder = text.substring(start, sentence.end)
                val pieceEnd = if (fits(remainder)) sentence.end else {
                    var end = start
                    var bytes = 0
                    while (end < sentence.end) {
                        val codePoint = text.codePointAt(end)
                        val length = Character.charCount(codePoint)
                        val codePointBytes = when {
                            codePoint <= 0x7f -> 1
                            codePoint <= 0x7ff -> 2
                            codePoint <= 0xffff -> 3
                            else -> 4
                        }
                        if (end + length - start > characterLimit || bytes + codePointBytes > byteLimit) break
                        bytes += codePointBytes
                        end += length
                    }
                    val prefix = text.substring(start, end)
                    val cut = prefix.indexOfLast { it in ";:—," }
                    val word = prefix.indexOfLast(Char::isWhitespace)
                    if (cut >= prefix.length / 2) start + cut + 1 else if (word > 0) start + word else end
                }
                val raw = text.substring(start, pieceEnd)
                val chunk = SpeechSpan(start, start + raw.trimEnd().length, raw.trimEnd())
                val previous = group
                val hasParagraphBreak = previous != null &&
                    paragraphBreak.containsMatchIn(text.substring(previous.end, chunk.start))
                val combined = previous?.let { text.substring(it.start, chunk.end) }
                if (previous != null && combined != null && !hasParagraphBreak && members < maxSentences && fits(combined)) {
                    group = SpeechSpan(previous.start, chunk.end, combined)
                    members++
                } else {
                    if (previous != null) result += previous
                    group = chunk
                    members = 1
                }
                start = pieceEnd
                while (start < sentence.end && text[start].isWhitespace()) start++
            }
        }
        group?.let(result::add)
        return result
    }

    fun locate(spans: List<SpeechSpan>, position: Int): Int =
        (spans.indexOfLast { it.start <= position }).coerceAtLeast(0)
}
