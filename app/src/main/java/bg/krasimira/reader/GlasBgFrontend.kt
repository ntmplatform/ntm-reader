package bg.krasimira.reader

import kotlinx.serialization.json.*
import java.io.InputStream
import java.text.Normalizer
import java.util.zip.GZIPInputStream

internal class GlasBgFrontend(private val open: (String) -> InputStream) {
    private val data = open("normalizer.json").bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
    private fun list(key: String) = data.getValue(key).jsonArray.map { it.jsonPrimitive.content }
    private fun strings(key: String) = data.getValue(key).jsonObject.mapValues { it.value.jsonPrimitive.content }
    private fun rows(key: String) = data.getValue(key).jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content } }
    private fun pairs(key: String) = data.getValue(key).jsonArray.map { it.jsonArray[0].jsonPrimitive.content to it.jsonArray[1].jsonPrimitive.content }
    val symbols = open("symbols.json").bufferedReader().use { r ->
        Json.parseToJsonElement(r.readText()).jsonArray.map { it.jsonPrimitive.content }
    }
    private val symbolIds = symbols.withIndex().associate { it.value to it.index }
    private val ones = rows("ONES")
    private val teens = list("TEENS")
    private val tens = list("TENS")
    private val hundreds = list("HUNDREDS")
    private val ordOnes = list("ORD_ONES")
    private val ordTeens = list("ORD_TEENS")
    private val ordTens = list("ORD_TENS")
    private val ordEnd = strings("ORD_END")
    private val letters = strings("LETTER")
    private val latinLetters = strings("LATIN_LETTER")
    private val units = rows("UNIT")
    private val unitsAlone = rows("UNIT_ALONE")
    private val cents = rows("CENTS")
    private val months = list("MONTHS")
    private val spoken = strings("SPOKEN")
    private val names = strings("SYMBOL_NAME")
    private val abbreviations = pairs("ABBR").map { unicode(it.first) to it.second }
    private val transliteration = pairs("TR")
    private val compounds = list("COMPOUND_FIRST").toSet()
    private val onsets = list("ONSETS").toSet()
    private val latinCaps = list("LATIN_CAPS_WORDS").toSet()
    private val fem = list("ROMAN_FEM").toSet()
    private val neut = list("ROMAN_NEUT").toSet()
    private val romanUnits = list("ROMAN_UNIT").toSet()
    private val roman = "X{0,3}(?:IX|IV|V?I{0,3})"
    private val vowels = "аеиоуъюя"
    private val number = """\d{1,3}(?:[ \u00a0]\d{3})+|\d+"""
    private val knownWords by lazy { read("vocab.txt").lineSequence().filter { it.isNotBlank() && !it.startsWith("##") }.map(::nfc).toSet() }
    private val bgAcronyms by lazy { tsv(read("acronyms_bg.tsv"), true) }
    private val latinAcronyms by lazy { tsv(read("acronyms_latin.tsv"), true) }
    // AGP stores .gz assets uncompressed under the name without .gz, while the JVM tests read the original archive.
    private val english by lazy {
        val stream = try { GZIPInputStream(open("en_bg.tsv.gz")) } catch (_: java.io.FileNotFoundException) { open("en_bg.tsv") }
        tsv(stream.bufferedReader().use { it.readText() })
    }
    val stress by lazy { GlasBgStress(read("vocab.txt"), tsv(read("fixed-stress.tsv")).mapValues { it.value.toInt() }) }

    private fun read(name: String) = open(name).bufferedReader().use { it.readText() }
    private fun nfc(value: String) = Normalizer.normalize(value, Normalizer.Form.NFC)
    // Android's ICU regex rejects (?U), but there \b, \w and \s are already Unicode-aware; the JVM needs the flag.
    private fun unicode(regex: String) = Regex(unicodeFlag + regex.replace("(?i)", "(?iu)"))
    private fun tsv(text: String, decompose: Boolean = false) = text.lineSequence().filter {
        '\t' in it && !it.startsWith('#')
    }.associate { it.substringBefore('\t') to it.substringAfter('\t').substringBefore('\t').let { v ->
        if (decompose) decompose(v) else v
    } }
    private fun decompose(value: String) = value.replace("ѝ", "и\u0300").replace("Ѝ", "И\u0300")
        .replace("ѐ", "е\u0300").replace("Ѐ", "Е\u0300")
    private fun alternatives(values: Collection<String>) =
        values.sortedByDescending(String::length).joinToString("|", transform = Regex::escape)
    private fun numberValue(value: String) = value.filterNot(Char::isWhitespace).replace("\u00a0", "").toLongOrNull() ?: 0L

    private fun below(n: Int, gender: String): List<String> = buildList {
        if (n / 100 != 0) add(hundreds[n / 100])
        val t = n % 100 / 10
        val u = n % 10
        if (t == 1) add(teens[u]) else {
            if (t > 1) add(tens[t])
            if (u > 0) add(ones.getValue(gender)[u])
        }
    }

    private fun join(parts: List<String>) = if (parts.size < 2) parts.joinToString("")
        else parts.dropLast(1).joinToString(" ") + " и " + parts.last()

    private fun cardinal(value: Long, gender: String = "n"): String {
        if (value == 0L) return "нула"
        if (value >= 1_000_000_000_000L) return value.toString().map { ones.getValue("n")[it.digitToInt()] }.joinToString(" ")
        var rest = value
        val groups = mutableListOf<String>()
        val scales = listOf(Triple(1_000_000_000L, "един милиард", "милиарда"),
            Triple(1_000_000L, "един милион", "милиона"), Triple(1000L, "хиляда", "хиляди"))
        for ((size, one, many) in scales) {
            val count = (rest / size).toInt()
            rest %= size
            if (count > 0) groups += if (count == 1) one else join(below(count, if (size == 1000L) "f" else "m")) + " " + many
        }
        val low = below(rest.toInt(), gender)
        if (low.isEmpty() && groups.size > 1 && " и " in groups.last()) return groups.joinToString(" ")
        if (groups.isNotEmpty() && low.size > 1) return (groups + join(low)).joinToString(" ")
        return join(groups + low)
    }

    private fun ordinal(value: Long, gender: String = "m"): String {
        if (value !in 1..9999) return cardinal(value)
        val n = value.toInt()
        val end = ordEnd.getValue(gender)
        val th = n / 1000
        val h = n % 1000 / 100
        val t = n % 100 / 10
        val u = n % 10
        val head = mutableListOf<String>()
        if (th > 0) head += if (th == 1) "хиляда" else ones.getValue("f")[th] + " хиляди"
        if (t == 0 && u == 0) {
            val forms = mapOf("m" to "ен", "f" to "на", "n" to "но", "pl" to "ни")
            if (h == 0) return (if (th == 1) "" else ones.getValue("f")[th]) + "хиляд" + forms.getValue(gender)
            val stems = listOf("", "стот", "двестот", "тристот", "четиристот", "петстот", "шестстот", "седемстот", "осемстот", "деветстот")
            return join(head + (stems[h] + forms.getValue(gender)))
        }
        if (h != 0) head += hundreds[h]
        val last = when {
            t == 1 -> ordTeens[u] + end
            u == 0 -> ordTens[t] + end
            else -> {
                if (t != 0) head += tens[t]
                ordOnes[u] + end
            }
        }
        return join(head + last)
    }

    fun alone(text: String): String? {
        val s = text.trim()
        if (s.isEmpty()) return null
        if (s.none(Char::isLetterOrDigit)) {
            return Regex("""\.\.\.|\S""").findAll(s).mapNotNull { names[it.value] }
                .joinToString(" ").ifEmpty { null }
        }
        val core = s.trim { it in ".,!?…:;\"'„“”«»()[] " }
        if (core.length != 1 || !core[0].isLetter()) return null
        return letters[core.uppercase()] ?: latinLetters[core.uppercase()]
    }

    private fun fraction(value: String): String {
        val rest = value.trimStart('0')
        return (List(value.length - rest.length) { "нула" } +
            listOfNotNull(rest.takeIf(String::isNotEmpty)?.let { cardinal(numberValue(it)) })).joinToString(" ")
    }

    private fun thousands(whole: String, mark: String, fraction: String) =
        mark == "." && fraction.length == 3 && whole.length <= 3 && !whole.startsWith('0')

    private fun withUnit(raw: String, unit: String): String {
        val (singular, plural, gender) = units.getValue(unit)
        val match = Regex("""(.+)([.,])(\d+)""").matchEntire(raw)
        if (match != null) {
            val (whole, separator, part) = match.destructured
            val integer = numberValue(whole)
            if (part.length == 2 && part != "00" && unit in cents) {
                val (singleCent, multipleCents, centGender) = cents.getValue(unit)
                val value = numberValue(part)
                val spokenCents = cardinal(value, centGender) + " " + if (value == 1L) singleCent else multipleCents
                return if (integer == 0L) spokenCents else
                    "${cardinal(integer, gender)} ${if (integer == 1L) singular else plural} и $spokenCents"
            }
            if (thousands(whole, separator, part)) return "${cardinal(numberValue(whole + part), gender)} $plural"
            if (part.any { it != '0' }) return "${cardinal(integer)} цяло и ${fraction(part)} $plural"
            return "${cardinal(integer, gender)} ${if (integer == 1L) singular else plural}"
        }
        val n = numberValue(raw)
        return "${cardinal(n, gender)} ${if (n == 1L) singular else plural}"
    }

    private fun romanValue(word: String): Long {
        val values = word.map { when (it) { 'I' -> 1; 'V' -> 5; else -> 10 } }
        return values.indices.sumOf { i -> if (values.getOrElse(i + 1) { 0 } > values[i]) -values[i] else values[i] }.toLong()
    }

    private fun date(day: String, month: Int, year: String) =
        "${ordinal(numberValue(day))} ${months[month - 1]}" +
            if (year.isEmpty()) "" else " ${ordinal(numberValue(year), "f")} година"

    private fun spell(word: String, latin: Boolean): String {
        val base = if (latin) latinLetters else letters
        val digits = word.takeLastWhile(Char::isDigit)
        val names = word.dropLast(digits.length).map { base[it.toString()] ?: it.lowercase() }.toMutableList()
        if (names.isEmpty()) return word
        if (digits.isNotEmpty()) return (names + cardinal(numberValue(digits), "m")).joinToString(" ")
        val last = names.last()
        val at = last.indexOfLast { it in vowels }
        if (at >= 0 && '\u0300' !in last) names[names.lastIndex] = last.substring(0, at + 1) + "\u0300" + last.substring(at + 1)
        return names.joinToString(" ")
    }

    private fun readable(word: String): Boolean {
        val w = word.lowercase()
        if (w.length < 3 || w.none { it in vowels }) return false
        val first = w.takeWhile { it !in vowels }
        if (first !in onsets || w.takeLastWhile { it !in vowels }.length > 2) return false
        if (Regex("[^$vowels]{3,}").containsMatchIn(w.drop(first.length))) return false
        if (Regex("[$vowels]{2,}").findAll(w).any { it.value.toSet().size < it.value.length }) return false
        return !(w.length == 3 && w[0] in vowels && w[1] !in vowels && w[2] !in vowels)
    }

    private fun expand(input: String): String {
        val englishTag = Regex("""(?s)\[en\].*?\[/en\]""")
        return buildString {
            var start = 0
            for (m in englishTag.findAll(input)) {
                append(expandBulgarian(input.substring(start, m.range.first)))
                append(m.value)
                start = m.range.last + 1
            }
            append(expandBulgarian(input.substring(start)))
        }
    }

    private fun expandBulgarian(input: String): String {
        var text = input
        fun sub(pattern: String, transform: (MatchResult, String) -> String) {
            val before = text
            text = unicode(pattern).replace(before) { transform(it, before) }
        }
        fun replacement(pattern: String, value: String) = sub(pattern) { _, _ -> value }
        sub("""(?<![\u0400-\u04ff\u0300\u0301+])[а-я]{7,}(?![\u0400-\u04ff\u0300\u0301+])""") { m, _ ->
            val w = m.value
            if (w in knownWords) w else {
                val split = (w.length - 4 downTo 3).firstOrNull { index ->
                    val a = w.take(index)
                    val b = w.drop(index)
                    val adjective = a.endsWith('о') && a.length >= 4 && a in knownWords &&
                        (if (a.endsWith("ьо")) a.dropLast(2) + "я" else a.dropLast(1) + "а") in knownWords
                    a.last() in "ое" && a.count { it in vowels } >= 2 && b.count { it in vowels } >= 2 &&
                        !(b.length == 4 && a.length < 5) && b != "тата" && (a in compounds || adjective) && b in knownWords
                }
                if (split == null) w else w.take(split) + " " + w.drop(split)
            }
        }
        sub("""(?<![\w+])(\+359|0\d{1,3})((?:[ \u00a0\-/]\d{2,4}){1,4})(?!\w)|(?<![\w+])(0[89]\d{8})(?!\w)""") { m, _ ->
            val (prefix, tail, compact) = m.destructured
            val groups = if (compact.isNotEmpty()) listOf(compact.take(4), compact.substring(4, 7), compact.drop(7))
                else listOf(prefix) + tail.trim(' ', '\u00a0', '-', '/').split(Regex("[ \u00a0/\u002d]"))
            if (groups.filterNot { it.startsWith('+') }.sumOf(String::length) < 8) m.value
            else groups.joinToString(", ") { if (it.startsWith('+')) "плюс " + cardinal(numberValue(it.drop(1))) else fraction(it) }
        }
        replacement("[`](?=[$vowels${vowels.uppercase()}])", "+")
        sub("""\+""") { m, original ->
            val left = original.getOrNull(m.range.first - 1)
            val right = original.getOrNull(m.range.last + 1)
            fun cyrillic(c: Char?) = c != null && c in '\u0400'..'\u04ff'
            if (right?.lowercaseChar() in vowels.toSet() && (left == null || !left.isLetterOrDigit() && left !in "_+" || cyrillic(left))) "+"
            else if (cyrillic(left) || cyrillic(right)) "" else " плюс "
        }
        replacement("""\s*=\s*""", " равно ")
        replacement("""\s*@\s*""", " кльомба ")
        replacement("#", " диез ")
        sub("""\b(\d{1,2})\.(\d{1,2}|[IVXХ]{1,4})\.(\d{4})(?:\s?(?:г\.|год\.))?""") { m, _ ->
            val (day, month, year) = m.destructured
            val index = month.toIntOrNull() ?: month.replace('Х', 'X').let {
                if (it.matches(Regex(roman))) romanValue(it).toInt() else 0
            }
            if (index in 1..12) date(day, index, year) else m.value
        }
        val monthPattern = months.joinToString("|")
        sub("""\b(\d{1,2})\s+($monthPattern)(?:\s+(\d{4})(?:\s?(?:г\.|година))?)?""") { m, _ ->
            date(m.groupValues[1], months.indexOf(m.groupValues[2]) + 1, m.groupValues[3])
        }
        sub("""(?i)\b(1\d{3}|20\d{2})(\s*(?:-|–|—|и|или|до)\s*)(1\d{3}|20\d{2})\s?(?:г\.|год\.)""") { m, _ ->
            ordinal(numberValue(m.groupValues[1]), "f") + m.groupValues[2] + ordinal(numberValue(m.groupValues[3]), "f") + " година"
        }
        sub("""(?i)\b(годин(?:и|ите)\s+)(1\d{3}|20\d{2})(\s*(?:-|–|—|и|или|до)\s*)(1\d{3}|20\d{2})\b""") { m, _ ->
            m.groupValues[1] + ordinal(numberValue(m.groupValues[2]), "f") + m.groupValues[3] + ordinal(numberValue(m.groupValues[4]), "f")
        }
        sub("""\b(\d{3,4})\s?г\.""") { m, _ -> ordinal(numberValue(m.groupValues[1]), "f") + " година" }
        sub("""\b(\d{3,4})(\s+година)""") { m, _ -> ordinal(numberValue(m.groupValues[1]), "f") + m.groupValues[2] }
        sub("""(?i)\b(годин(?:а|ата|и|ите)\s+)(\d{3,4})\b""") { m, _ ->
            m.groupValues[1] + ordinal(numberValue(m.groupValues[2]), "f")
        }
        sub("""(?i)\b((?:през|в|във|от|до|след|преди|около|към|между)\s+)(1\d{3}|20\d{2})(?=\s*(?:[.,;:!?)\]»“”—–]|$))""") { m, _ ->
            m.groupValues[1] + ordinal(numberValue(m.groupValues[2]), "f")
        }
        sub("""(?i)\b(през\s+)(1\d{3}|20\d{2})\b(?!-)(?!\s*(?:%|души|човека|километра|метра|лв|лева|евро|долара|години|часа|дни|пъти))""") { m, _ ->
            m.groupValues[1] + ordinal(numberValue(m.groupValues[2]), "f")
        }
        sub("""\b(\d{2,4})-те\b""") { m, _ ->
            val value = cardinal(numberValue(m.groupValues[1]))
                .replace(Regex("""(четри|\p{L}+) стотин$""")) { (if (it.groupValues[1] == "четри") "четири" else it.groupValues[1]) + "стотин" }
                .replace(Regex("четирсет$"), "четиридесет").replace(Regex("педесет$"), "петдесет")
                .replace(Regex("деведесет$"), "деветдесет")
            value + "те"
        }
        fun endDot(m: MatchResult, original: String) =
            if (Regex("""\s+[А-ЯA-Z]""").find(original, m.range.last + 1)?.range?.first == m.range.last + 1) "." else ""
        sub("""\b(\d{1,2}):(\d{2})(?:\s?ч\.)?""") { m, original ->
            val h = numberValue(m.groupValues[1])
            val min = numberValue(m.groupValues[2])
            val withUnit = m.value.endsWith("ч.")
            cardinal(h, "m") + (if (withUnit) " часа" else "") +
                (if (min == 0L) "" else " и " + cardinal(min, "f") +
                    if (withUnit) (if (min == 1L) " минута" else " минути") else "") +
                if (withUnit) endDot(m, original) else ""
        }
        sub("""(?<![\w.,])(\d{1,2})[.,](\d{2})(\s?ч\.|\s+час(?:а|ът)\b)""") { m, original ->
            val h = numberValue(m.groupValues[1])
            val min = numberValue(m.groupValues[2])
            val tail = m.groupValues[3]
            val withUnit = tail.endsWith("ч.")
            if (h > 24 || min > 59) m.value else cardinal(h, "m") +
                (if (withUnit) " часа" else "") +
                (if (min == 0L) "" else " и " + cardinal(min, "f") +
                    if (withUnit) (if (min == 1L) " минута" else " минути") else "") +
                if (withUnit) endDot(m, original) else tail
        }
        sub("""\b(\d+)-(ният|ния|ти|ви|ри|ми|ия|ият|я|ят|ра|та|ва|ма|во|то|мо|ро|ен|на|но|ни|и|а|о)\b""") { m, _ ->
            val suffix = m.groupValues[2]
            val gender = when (suffix) {
                "ра", "та", "ва", "ма", "а", "на" -> "f"
                "во", "то", "мо", "ро", "о", "но" -> "n"
                "ни", "ния", "ният" -> "pl"
                else -> "m"
            }
            ordinal(numberValue(m.groupValues[1]), gender) + when (suffix) {
                "ия", "я", "ния" -> "я"
                "ият", "ят", "ният" -> "ят"
                else -> ""
            }
        }
        val unitPattern = alternatives(units.keys)
        sub("""(?<![\w.,])((?:$number)(?:[.,]\d+)?)\s?($unitPattern)(?=[\s.,;:!?)/]|$)""") { m, original ->
            withUnit(m.groupValues[1], m.groupValues[2]) + if (m.groupValues[2].endsWith('.')) endDot(m, original) else ""
        }
        sub("""(?<![\w.,])(€|\x24)\s?((?:$number)(?:[.,]\d+)?)""") { m, _ -> withUnit(m.groupValues[2], m.groupValues[1]) }
        val alonePattern = alternatives(unitsAlone.keys)
        sub("""(?:(/)\s?|(?<![\w.,]))($alonePattern)(?=[\s.,;:!?)/]|$)""") { m, original ->
            val (one, many) = unitsAlone.getValue(m.groupValues[2])
            val value = when {
                m.groupValues[1].isNotEmpty() -> " на " + one
                Regex("""(?:^|\s)[НнЗз]а\s+$""").containsMatchIn(original.take(m.range.first)) -> one
                else -> many
            }
            value + if (m.groupValues[2].endsWith('.')) endDot(m, original) else ""
        }
        sub("""(?<![\w.,])($number)([.,])(\d+)\b(?![.,]\d)""") { m, original ->
            val (whole, mark, part) = m.destructured
            if (mark == "." && whole.length <= 2 && part.length <= 2 &&
                numberValue(whole) in 1..31 && numberValue(part) in 1..12 &&
                original.getOrNull(m.range.last + 1) == '.' &&
                unicode("""(?i)(?:^|\s)на\s+$""").containsMatchIn(original.take(m.range.first))) m.value
            else if (thousands(whole, mark, part)) cardinal(numberValue(whole + part))
            else "${cardinal(numberValue(whole))} цяло и ${fraction(part)}"
        }
        sub("""(?<![\w.,])($number)(?!\w)""") { m, _ -> cardinal(numberValue(m.groupValues[1])) }
        for ((pattern, value) in abbreviations) text = pattern.replace(text, Regex.escapeReplacement(value))
        sub("""\b(милиона|милиарда|хиляди|милион|милиард|хиляда)\s?(лв\.|лв\b|€|\x24)""") { m, original ->
            val unit = m.groupValues[2]
            m.groupValues[1] + " " + when (unit) { "$" -> "долара"; "€" -> "евро"; else -> "лева" } +
                if (unit == "лв.") endDot(m, original) else ""
        }
        sub("""(?<![\w+])[ХXIV]*Х[ХXIV]*(?![\w+])""") { m, _ ->
            m.value.replace('Х', 'X').takeIf { it.length >= 2 && it.matches(Regex(roman)) } ?: m.value
        }
        sub("""((?:[А-Яа-я]+\s+)?)(?<![\w+])(?=[IVX])($roman)(?![\w+])(\s+[А-Яа-я]+)?""") { m, original ->
            val (prefix, word, suffix) = m.destructured
            val previous = prefix.trim().lowercase()
            val next = suffix.trim().lowercase()
            val begin = m.groups[2]!!.range.first
            val end = m.groups[2]!!.range.last + 1
            if (word.length == 1 && !Regex("""(?:^|[\s„“"«(])[А-Я][а-я]+\s$""").containsMatchIn(original.take(begin))
                && previous !in romanUnits && next !in romanUnits && !Regex("""^\s+(?:век|в\.)""").containsMatchIn(original.drop(end))) m.value
            else {
                val gender = when {
                    previous in fem || next in fem -> "f"
                    previous in neut || next in neut -> "n"
                    next.length >= 3 && next.last() in "ая" && !next.startsWith("век") -> "f"
                    else -> "m"
                }
                prefix + ordinal(romanValue(word), gender) + suffix
            }
        }
        sub("""(?<![\w+\-])(?:[A-Z]{2,6}\d{0,3}|[A-Z]\d{1,3}|WiFi)(?![\w+])""") { m, _ ->
            val word = m.value
            val lower = word.lowercase()
            if (word == "OK") "окѐй" else latinAcronyms[word] ?:
                if (word in latinCaps || word.length >= 4 && lower.count { it in "aeiouy" } >= 2 &&
                    !Regex("""[^aeiouy\d]{3}|\d""").containsMatchIn(lower)) lower else spell(word, true)
        }
        sub("""(?<=[\u0300а-я])-([A-Z])(?![\w+])""") { m, _ -> " " + spell(m.groupValues[1], true) }
        sub("""(?<![\w+\u0300\u0301])[А-ЯЍ]{2,6}(?![\w+\u0300\u0301])""") { m, _ ->
            bgAcronyms[m.value] ?: if (m.value.length >= 4 && m.value.lowercase() in knownWords || readable(m.value))
                m.value.lowercase() else spell(m.value, false)
        }
        sub("""(?i)\b(${alternatives(spoken.keys)})\b""") { m, _ ->
            val value = spoken.getValue(m.value.lowercase())
            if (m.value.length > 1 && m.value == m.value.uppercase()) value.uppercase()
            else if (m.value.first().isUpperCase()) value.replaceFirstChar(Char::uppercase) else value
        }
        return text
    }

    private data class Item(val kind: String, val value: String)
    private val token = Regex(unicodeFlag + """(?is)(\[en\](.*?)\[/en\])|([+Ѐ-ӿ][+Ѐ-ӿ̀́]*)|([A-Za-zÀ-ɏ][A-Za-zÀ-ɏ̀-ͯ]*(?:['’][A-Za-z]+)*)|(\d+)|(\s+)|(.)""")
    private val punctuationMap = mapOf('„' to '"', '“' to '"', '”' to '"', '«' to '"', '»' to '"',
        '‘' to '\'', '’' to '\'', '–' to '—', '‐' to '-', '‑' to '-')
    private val punctuation = ".,!?;:—…\"'«»“”–()-"

    private fun items(text: String, forceEnglish: Boolean = false): List<Item> = buildList {
        for (m in token.findAll(text)) {
            val groups = m.groupValues
            when {
                groups[1].isNotEmpty() && !forceEnglish -> addAll(items(groups[2], true))
                forceEnglish && (groups[3].isNotEmpty() || groups[4].isNotEmpty() || groups[5].isNotEmpty()) -> add(Item("en", m.value))
                groups[3].isNotEmpty() -> add(Item("bg", m.value))
                groups[4].isNotEmpty() -> add(Item("en", m.value))
                groups[5].isNotEmpty() -> addAll(items(cardinal(numberValue(m.value))))
                groups[6].isNotEmpty() -> add(Item("space", " "))
                else -> {
                    val ch = m.value.singleOrNull()
                    val mapped = punctuationMap[ch] ?: ch
                    if (mapped != null && mapped in punctuation) add(Item("punct", mapped.toString()))
                    else add(Item("space", " "))
                }
            }
        }
    }

    private fun parseMarks(value: String): Pair<String, Int?> {
        val plain = StringBuilder()
        var mark: Int? = null
        var waiting = false
        var count = 0
        var invalid = false
        for (char in value) {
            when {
                char == '+' -> { if (waiting) invalid = true; waiting = true }
                char in "\u0300\u0301" -> {
                    if (plain.lastOrNull()?.lowercaseChar() !in BulgarianPhonemes.VOWELS.toSet() || mark != null) invalid = true
                    mark = count - 1
                }
                else -> {
                    val vowel = char.lowercaseChar() in BulgarianPhonemes.VOWELS
                    if (waiting) {
                        if (!vowel || mark != null) invalid = true
                        mark = count
                        waiting = false
                    }
                    if (vowel) count++
                    plain.append(char)
                }
            }
        }
        return plain.toString() to mark.takeIf { !invalid && !waiting }
    }

    private fun marked(word: String, index: Int?): String {
        if (index == null) return word
        val position = word.indices.filter { word[it].lowercaseChar() in BulgarianPhonemes.VOWELS }.getOrNull(index) ?: return word
        return word.take(position + 1) + "\u0300" + word.drop(position + 1)
    }

    private val englishSplit = Regex("""(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|(?<=[A-Za-z])(?=\d)|(?<=\d)(?=[A-Za-z])""")
    private fun englishWord(word: String, nested: Boolean = false): String {
        val lower = word.lowercase()
        english[lower]?.let { return it }
        if (lower.endsWith("'s")) english[lower.dropLast(2)]?.let { return it + "с" }
        if (word.matches(Regex("[A-Z]{2,5}"))) return spell(word, true)
        val pieces = if (nested) listOf(word) else englishSplit.split(word)
        if (pieces.size > 1) return pieces.joinToString(" ") { englishWord(it, true) }
        return transliteration.fold(lower) { current, (a, b) -> current.replace(a, b) }
    }

    private fun convert(text: String, ipa: Boolean, translate: Boolean = true): String {
        val tokens = items(decompose(expand(nfc(text))))
        val out = buildString {
            var index = 0
            while (index < tokens.size) {
                val (kind, raw) = tokens[index]
                val next = tokens.getOrNull(index + 1)
                val nextWord = tokens.getOrNull(index + 2)
                if (kind == "bg") {
                    val (plain, mark) = parseMarks(raw)
                    val lower = plain.lowercase()
                    val count = lower.count { it in BulgarianPhonemes.VOWELS }
                    val fixed = if (ipa && count > 1) fixedStress[lower] else null
                    val compound = if (lower in setOf("по", "най") && next == Item("punct", "-") && nextWord?.kind == "bg") 0 else null
                    val active = mark ?: fixed ?: compound
                    val following = if (count == 0 && next == Item("space", " ") && nextWord?.kind == "bg")
                        parseMarks(nextWord.value).first else null
                    if (ipa) append(BulgarianPhonemes.transcribe(lower, active, following))
                    else append(marked(plain, active))
                } else if (kind == "en" && ipa && translate) {
                    val group = mutableListOf(raw)
                    while (tokens.getOrNull(index + 1)?.kind == "space" && tokens.getOrNull(index + 2)?.kind == "en") {
                        index += 2
                        group += tokens[index].value
                    }
                    append(convert(group.joinToString(" ") { englishWord(it) }, true, false))
                } else append(raw)
                index++
            }
        }
        val clean = out.trim().replace(unicode("""\s+"""), " ")
        return if (ipa) clean else nfc(clean)
    }

    private val fixedStress by lazy { tsv(read("fixed-stress.tsv")).mapValues { it.value.toInt() } }
    fun normalized(text: String) = convert(text, false)
    fun ipa(text: String) = convert(text, true).replace('-', ' ')
    fun ids(ipa: String): IntArray = (listOf(0) + ipa.mapNotNull { symbolIds[it.toString()] }).toIntArray()
    fun sentences(text: String): List<String> = buildList {
        var pending = ""
        val clean = text.trim().replace(unicode("""\s+"""), " ")
        for (match in Regex("""[^.!?…]+[.!?…]*["»“”]?\s*""").findAll(clean)) {
            pending = "$pending ${match.value}".trim()
            if (pending.length >= 20) {
                add(pending)
                pending = ""
            }
        }
        if (pending.isNotEmpty()) add(pending)
    }
}

private val unicodeFlag = if (runCatching { Regex("(?U)a") }.isSuccess) "(?U)" else ""
