package bg.krasimira.reader

internal class PlaybackTimeline(private val spans: List<SpeechSpan>) {
    private val measured = LongArray(spans.size)
    val size get() = spans.size
    fun measured(index: Int, duration: Long) { measured[index] = duration.coerceAtLeast(1) }
    fun duration(index: Int) = measured[index].takeIf { it > 0 } ?: (spans[index].text.length * 1000L / 14).coerceAtLeast(250)
    fun prefix(index: Int): Long = (0 until index.coerceIn(0, size)).sumOf(::duration)
    fun total() = prefix(size)
    fun absolute(index: Int, offset: Long) = prefix(index) + offset.coerceIn(0, duration(index))
    fun locate(position: Long): Pair<Int, Long> {
        require(size > 0)
        var remaining = position.coerceIn(0, total())
        for (i in 0 until size) {
            val duration = duration(i)
            if (remaining < duration || i == size - 1) return i to remaining.coerceAtMost(duration)
            remaining -= duration
        }
        error("Невалидна позиция.")
    }
    fun fromChar(offset: Int): Pair<Int, Long> {
        val index = BulgarianText.locate(spans, offset)
        val span = spans[index]
        val part = (offset - span.start).coerceIn(0, span.end - span.start)
        return index to (duration(index) * part / (span.end - span.start).coerceAtLeast(1))
    }
    fun charAt(index: Int, position: Long): Int {
        val span = spans[index]
        val fraction = position.coerceIn(0, duration(index)).toDouble() / duration(index)
        return span.start + ((span.end - span.start) * fraction).toInt()
    }
}

internal object SleepTimer {
    const val FADE_MS = 10000L
    fun extend(deadline: Long?, now: Long) = maxOf(deadline ?: now, now) + 300000L
    fun volume(remaining: Long) = (remaining.toFloat() / FADE_MS).coerceIn(0f, 1f)
    fun rewind(timeline: PlaybackTimeline, positionMs: Long, minutes: Int): Pair<Int, Long> =
        timeline.locate((positionMs - minutes * 60000L).coerceAtLeast(0))
}
