package bg.krasimira.reader

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

internal object GlasBgAudio {
    const val SAMPLE_RATE = 24_000
    private val endMarks = mapOf('.' to .65, '?' to .8, '!' to .8, '…' to 1.05)

    fun fitPause(samples: FloatArray, sentence: String, speed: Double, pause: Double? = null): FloatArray {
        val blockSize = 240
        val blocks = samples.size / blockSize
        if (blocks < 3) return samples.copyOf()
        // The decoder adds random excitation. A small margin keeps borderline
        // quiet blocks from changing the cut from one synthesis to the next.
        val threshold = .0105 * samples.maxOf { abs(it) }
        val energies = DoubleArray(blocks) { block ->
            var sum = 0.0
            for (index in block * blockSize until (block + 1) * blockSize) {
                val sample = samples[index].toDouble()
                sum += sample * sample
            }
            sum / blockSize
        }
        val active = energies.indices.filter { index ->
            val left = energies.getOrElse(index - 1) { 0.0 }
            val right = energies.getOrElse(index + 1) { 0.0 }
            sqrt((left / 2 + energies[index] + right / 2) / 2) > threshold
        }
        if (active.isEmpty()) return samples.copyOf()
        val start = (active.first() * blockSize - 1440).coerceAtLeast(0)
        val end = ((active.last() + 1) * blockSize + 1440).coerceAtMost(samples.size)
        val mark = sentence.trimEnd { it.isWhitespace() || it in "\"»“”'" }.lastOrNull()
        val seconds = pause?.coerceAtLeast(0.0) ?: (endMarks[mark] ?: .65)
        val padding = Math.rint(seconds * SAMPLE_RATE / speed).toInt()
        return FloatArray(end - start + padding).also { samples.copyInto(it, 0, start, end) }
    }

    fun stretch(samples: FloatArray, rate: Double): FloatArray {
        require(rate.isFinite() && rate > 0)
        val length = (samples.size / rate).toInt()
        if (rate == 1.0 || length == 0) return samples.copyOf(length)
        val window = 720
        val hop = 360
        val tolerance = 240
        val hann = FloatArray(window) { index -> (.5 - .5 * cos(2 * PI * index / window)).toFloat() }
        val input = FloatArray(tolerance + samples.size + window + tolerance + (hop * rate).toInt() + 1)
        samples.copyInto(input, tolerance)
        val output = FloatArray(length + window)
        var previous = tolerance
        for (start in 0 until length step hop) {
            val target = tolerance + Math.rint(start * rate).toInt()
            var best = target
            if (start > 0) {
                val natural = previous + hop
                var bestScore = Float.NEGATIVE_INFINITY
                for (offset in (target - tolerance).coerceAtLeast(0)..target + tolerance) {
                    var score = 0f
                    for (i in 0 until window) score += input[offset + i] * input[natural + i]
                    if (score > bestScore) {
                        bestScore = score
                        best = offset
                    }
                }
            }
            for (i in 0 until window) output[start + i] += input[best + i] * hann[i]
            previous = best
        }
        return output.copyOf(length)
    }
}
