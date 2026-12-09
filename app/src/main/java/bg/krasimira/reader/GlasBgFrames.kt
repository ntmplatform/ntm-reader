package bg.krasimira.reader

internal object GlasBgFrames {
    val PUNCTUATION = ".,!?;:—…\"'«»“”–()".map(Char::toString).toSet()

    fun allocate(
        durations: FloatArray,
        tokens: IntArray,
        speed: Double,
        space: Int,
        punctuation: Set<Int>,
    ): IntArray {
        require(durations.size == tokens.size && durations.isNotEmpty())
        var cumulative = 0.0
        var previous = 0
        return IntArray(durations.size) { i ->
            cumulative += durations[i] / speed
            val rounded = Math.rint(cumulative).toInt()
            var frames = (rounded - previous).coerceAtLeast(1)
            previous = rounded
            if (i == 0) frames = frames.coerceAtMost(4)
            if (tokens[i] == space &&
                tokens.getOrNull(i - 1) !in punctuation &&
                tokens.getOrNull(i + 1) !in punctuation
            ) frames = 1
            frames
        }
    }
}
