package bg.krasimira.reader

import java.text.Normalizer

internal class GlasBgStress(vocabulary: String, private val fixedStress: Map<String, Int>) {
    private val vocabulary = vocabulary.split('\n').withIndex().associate { it.value to it.index }
    private val wordPattern = Regex("[а-яА-ЯѝЍѐЀ\u0300\u0301]+")
    private val segmentSeparator = Regex("(?<=[.!?…])\\s+|\\n")
    private val alphabet = "абвгдежзийклмнопрстуфхцчшщъьюя"
    private val vowels = "аеиоуъюя"
    private val marks = "\u0300\u0301"

    data class Features(
        val ids: List<Int>,
        val tokenWords: List<Int>,
        val characters: List<List<Int>>,
        val vowelPositions: List<List<Int>>,
        val vowelMask: List<List<Int>>,
        val capitalized: List<Float>,
    )
    data class Word(val start: Int, val end: Int, val folded: String, val capitalized: Boolean)
    data class Segment(
        val plain: String,
        val separator: String,
        val words: List<Word>,
        val manual: List<Int?>,
        val features: Features?,
    )

    fun prepare(normalized: String): List<Segment> {
        val marked = wordPattern.replace(normalized) { match ->
            val literal = match.value
            val decomposed = if (fold(literal).count { it in vowels } >= 2) {
                literal.replace("ѝ", "и\u0300").replace("Ѝ", "И\u0300")
                    .replace("ѐ", "е\u0300").replace("Ѐ", "Е\u0300")
            } else literal
            val index = fixedStress[fold(decomposed)]
            if (index == null || manualIndex(decomposed) != null) decomposed
            else insertMark(decomposed, index)
        }
        val sections = mutableListOf<Segment>()
        var start = 0
        for (separator in segmentSeparator.findAll(marked)) {
            sections += segment(marked.substring(start, separator.range.first), separator.value)
            start = separator.range.last + 1
        }
        sections += segment(marked.substring(start), "")
        return sections
    }

    fun finish(segments: List<Segment>, predictions: List<List<Int>?>): String = buildString {
        for ((segment, predicted) in segments.zip(predictions)) {
            var end = 0
            segment.words.forEachIndexed { index, word ->
                val mark = segment.manual.getOrNull(index) ?: predicted?.getOrNull(index)
                if (mark != null) {
                    append(segment.plain, end, word.start)
                    append(insertMark(segment.plain.substring(word.start, word.end), mark, clamp = true))
                    end = word.end
                }
            }
            append(segment.plain, end, segment.plain.length)
            append(segment.separator)
        }
    }

    private fun segment(marked: String, separator: String): Segment {
        val plain = marked.filterNot { it in marks }
        val words = wordPattern.findAll(plain).mapNotNull { match ->
            val folded = fold(match.value)
            if (folded.count { it in vowels } < 2) null
            else Word(match.range.first, match.range.last + 1, folded, match.value.first().isUpperCase())
        }.toList()
        val manual = wordPattern.findAll(marked).filter { match -> fold(match.value).count { it in vowels } >= 2 }
            .map { manualIndex(it.value) }.toList()
        val features = if (manual.any { it == null }) features(plain, words) else null
        return Segment(plain, separator, words, manual, features)
    }

    private fun features(plain: String, words: List<Word>): Features {
        val tokens = tokenize(plain.lowercase())
        val wordWidth = words.maxOfOrNull { it.folded.length } ?: 1
        val vowelWidth = (words.maxOfOrNull { word -> word.folded.count { it in vowels } } ?: 0).coerceAtLeast(2)
        val positions = words.map { word -> word.folded.indices.filter { word.folded[it] in vowels } }
        return Features(
            ids = tokens.map { it.first },
            tokenWords = tokens.map { token -> words.indexOfFirst { token.second in it.start until it.end } },
            characters = words.map { word ->
                List(wordWidth) { index -> word.folded.getOrNull(index)?.let { alphabet.indexOf(it) + 2 } ?: 0 }
            },
            vowelPositions = positions.map { row -> List(vowelWidth) { row.getOrElse(it) { 0 } } },
            vowelMask = positions.map { row -> List(vowelWidth) { if (it < row.size) 1 else 0 } },
            capitalized = words.map { if (it.capitalized) 1f else 0f },
        )
    }

    private fun tokenize(text: String): List<Pair<Int, Int>> {
        val groups = mutableListOf<List<Pair<Char, Int>>>()
        var pending = mutableListOf<Pair<Char, Int>>()
        fun flush() {
            if (pending.isNotEmpty()) groups.add(pending)
            pending = mutableListOf()
        }
        text.forEachIndexed { offset, char ->
            for (folded in Normalizer.normalize(char.toString(), Normalizer.Form.NFD).lowercase()) {
                when {
                    folded.isWhitespace() -> flush()
                    punctuation(folded) -> {
                        flush()
                        groups += listOf(folded to offset)
                    }
                    else -> pending += folded to offset
                }
            }
        }
        flush()
        val tokens = mutableListOf(vocabulary.getValue("[CLS]") to -1)
        val unknown = vocabulary.getValue("[UNK]")
        for (group in groups) {
            val word = group.joinToString("") { it.first.toString() }
            val pieces = mutableListOf<Pair<Int, Int>>()
            var index = 0
            while (index < word.length && word.length <= 100) {
                var end = word.length
                var id: Int? = null
                while (end > index) {
                    val prefix = if (index == 0) "" else "##"
                    id = vocabulary[prefix + word.substring(index, end)]
                    if (id != null) break
                    end--
                }
                if (id == null) break
                pieces += id to group[index].second
                index = end
            }
            if (index == word.length) tokens.addAll(pieces)
            else tokens += unknown to group.first().second
        }
        return tokens.take(255) + (vocabulary.getValue("[SEP]") to -1)
    }

    private fun fold(word: String) = word.lowercase().replace('ѝ', 'и').replace('ѐ', 'е')

    private fun manualIndex(word: String): Int? {
        var index = -1
        var marked: Int? = null
        for (char in fold(word)) {
            if (char in vowels) index++
            if (char in marks && index >= 0) marked = index
        }
        return marked
    }

    private fun insertMark(word: String, index: Int, clamp: Boolean = false): String {
        val folded = fold(word)
        val positions = folded.indices.filter { folded[it] in vowels }
        val position = positions.getOrNull(if (clamp) index.coerceAtMost(positions.lastIndex) else index)
            ?: return word
        return word.substring(0, position + 1) + "\u0300" + word.substring(position + 1)
    }

    private fun punctuation(char: Char): Boolean =
        char in '!'..'/' || char in ':'..'@' || char in '['..'`' || char in '{'..'~' ||
            Character.getType(char) in listOf(
                Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
                Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
                Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
                Character.OTHER_PUNCTUATION.toInt(),
            )
}
