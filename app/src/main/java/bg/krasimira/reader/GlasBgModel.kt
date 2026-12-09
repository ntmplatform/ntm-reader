package bg.krasimira.reader

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import kotlin.math.roundToInt

internal class GlasBgModel(private val open: (String) -> InputStream) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    val frontend = GlasBgFrontend(open)
    private val sums = open("SHA256SUMS").bufferedReader().useLines { lines ->
        lines.filter(String::isNotBlank).associate { it.substringAfter("  ") to it.substringBefore("  ") }
    }
    private val sessions = linkedMapOf<String, OrtSession>()

    private fun session(file: String) = sessions.getOrPut(file) {
        val content = open(file).use(InputStream::readBytes)
        val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        check(hash == sums[file]) { "Файлът на модела „Глас БГ“ е повреден." }
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            env.createSession(content, options)
        }
    }

    private fun longs(values: List<Int>, vararg dimensions: Long): OnnxTensor =
        OnnxTensor.createTensor(env, LongBuffer.wrap(values.map(Int::toLong).toLongArray()), dimensions)

    private fun run(session: OrtSession, inputs: Map<String, OnnxTensor>): OrtSession.Result {
        try {
            return session.run(inputs)
        } finally {
            inputs.values.forEach(OnnxTensor::close)
        }
    }

    fun stressed(text: String): String {
        val segments = frontend.stress.prepare(frontend.normalized(text))
        val predictions = segments.map { segment ->
            segment.features?.let { f ->
                val t = f.ids.size.toLong()
                val nw = f.characters.size.toLong()
                val l = f.characters.first().size.toLong()
                val v = f.vowelPositions.first().size.toLong()
                val input = mapOf(
                    "ids" to longs(f.ids, 1, t),
                    "att" to longs(List(t.toInt()) { 1 }, 1, t),
                    "tok_word" to longs(f.tokenWords, 1, t),
                    "chars" to longs(f.characters.flatten(), nw, l),
                    "vpos" to longs(f.vowelPositions.flatten(), nw, v),
                    "vmask" to OnnxTensor.createTensor(env, f.vowelMask.map { row -> row.map { it != 0 }.toBooleanArray() }.toTypedArray()),
                    "cap" to OnnxTensor.createTensor(env, f.capitalized.toFloatArray()),
                )
                run(session("stress_small.onnx"), input).use { result ->
                    (result[0].value as Array<*>).map { row ->
                        val values = row as FloatArray
                        values.indices.maxBy { values[it] }
                    }
                }
            }
        }
        return frontend.stress.finish(segments, predictions)
    }

    private fun textGraph(tokens: IntArray, voice: Int): OrtSession.Result = run(session("text.int8.onnx"), mapOf(
        "tokens" to longs(tokens.toList(), 1, tokens.size.toLong()),
        "voice" to longs(listOf(voice), 1),
    ))

    private fun row(tensor: ai.onnxruntime.OnnxValue): FloatArray = (tensor.value as Array<*>)[0] as FloatArray

    fun durations(tokens: IntArray, voice: Int): FloatArray = textGraph(tokens, voice).use {
        row(it.get("dur").orElseThrow())
    }

    private fun synthSentence(sentence: String, tokens: IntArray, voice: Int, speed: Double, pause: Double?): FloatArray {
        val space = frontend.symbols.indexOf(" ")
        val punctuation = frontend.symbols.indices.filter { frontend.symbols[it] in GlasBgFrames.PUNCTUATION }.toSet()
        return textGraph(tokens, voice).use { text ->
            val duration = row(text.get("dur").orElseThrow())
            val frames = GlasBgFrames.allocate(duration, tokens, speed, space, punctuation)
            val length = frames.sum()
            val alignment = FloatArray(Math.multiplyExact(length, tokens.size))
            var frame = 0
            frames.forEachIndexed { index, count ->
                repeat(count) { alignment[index * length + frame++] = 1f }
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(alignment), longArrayOf(1, tokens.size.toLong(), length.toLong())).use { aln ->
                longs(listOf(voice), 1).use { v ->
                    session("decoder.int8.onnx").run(mapOf(
                        "h" to text.get("h").orElseThrow() as OnnxTensor,
                        "t_en" to text.get("t_en").orElseThrow() as OnnxTensor,
                        "aln" to aln,
                        "voice" to v,
                    )).use { decoded ->
                        val wave = row(decoded.get("wav").orElseThrow())
                        GlasBgAudio.fitPause(wave.copyOf((wave.size - 50).coerceAtLeast(0)), sentence, speed, pause)
                    }
                }
            }
        }
    }

    @Synchronized
    fun synthesize(text: String, voice: String, speed: Double = 1.0, endPause: Double? = null): FloatArray {
        require(speed.isFinite() && speed > 0)
        val tags = Regex("""(?iu)\[\s*(мъжки|мъж|man|женски|жена|woman)\s*]""")
        fun voiceId(value: String) = if (value.lowercase() in setOf("мъж", "мъжки", "man")) 1 else 0
        val parts = mutableListOf<Pair<Int, String>>()
        var start = 0
        var active = voiceId(voice)
        for (tag in tags.findAll(text)) {
            parts += active to text.substring(start, tag.range.first)
            active = voiceId(tag.groupValues[1])
            start = tag.range.last + 1
        }
        parts += active to text.substring(start)
        val sentences = parts.filter { it.second.isNotBlank() }.flatMap { (speaker, value) ->
            frontend.sentences(stressed((frontend.alone(value) ?: value).trim())).flatMap { sentence ->
                val tokens = frontend.ids(frontend.ipa(sentence))
                if (tokens.size <= 401) listOf(Triple(speaker, sentence, tokens))
                else BulgarianText.chunks(sentence, 180, 640).map { section ->
                    Triple(speaker, section.text, frontend.ids(frontend.ipa(section.text)))
                }
            }
        }
        val modelRate = if (speed > 1.2) 1.0 else speed
        val audio = sentences.mapIndexed { index, (speaker, sentence, tokens) ->
            synthSentence(sentence, tokens, speaker, modelRate, endPause.takeIf { index == sentences.lastIndex })
        }
        var offset = 0
        val result = FloatArray(audio.sumOf { it.size })
        for (chunk in audio) {
            chunk.copyInto(result, offset)
            offset += chunk.size
        }
        return if (speed > 1.2) GlasBgAudio.stretch(result, speed) else result
    }

    @Synchronized
    override fun close() {
        sessions.values.forEach(OrtSession::close)
        sessions.clear()
    }

    companion object {
        const val REVISION = "ab2c14f57baddbf6364a3d734555210df9bde4c1"

        fun pcmWave(samples: FloatArray, hz: Int = GlasBgAudio.SAMPLE_RATE): ByteArray =
            ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()).putInt(capacity() - 8).put("WAVEfmt ".toByteArray())
                putInt(16).putShort(1).putShort(1).putInt(hz).putInt(hz * 2).putShort(2).putShort(16)
                put("data".toByteArray()).putInt(samples.size * 2)
                for (value in samples) putShort((value.coerceIn(-1f, 1f) * 32767).roundToInt().toShort())
            }.array()
    }
}
