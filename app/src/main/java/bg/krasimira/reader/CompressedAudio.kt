package bg.krasimira.reader

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object CompressedAudio {
    fun waveWithPause(file: File, pauseMs: Int): ByteArray {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Във файла няма аудио поток.")
            val format = extractor.getTrackFormat(index)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(index)
            val decoder = MediaCodec.createDecoderByType(mime)
            try {
                format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                decoder.configure(format, null, null, 0)
                decoder.start()
                var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var encoding = AudioFormat.ENCODING_PCM_16BIT
                val output = ByteArrayOutputStream()
                val info = MediaCodec.BufferInfo()
                var inputEnded = false
                var outputEnded = false
                val deadline = SystemClock.elapsedRealtime() + 20000L
                while (!outputEnded && SystemClock.elapsedRealtime() < deadline) {
                    if (!inputEnded) {
                        val slot = decoder.dequeueInputBuffer(5000L)
                        if (slot >= 0) {
                            val buffer = requireNotNull(decoder.getInputBuffer(slot))
                            buffer.clear()
                            val samples = extractor.readSampleData(buffer, 0)
                            if (samples < 0) {
                                decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                decoder.queueInputBuffer(slot, 0, samples, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val slot = decoder.dequeueOutputBuffer(info, 5000L)
                    if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val actual = decoder.outputFormat
                        sampleRate = actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (actual.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = actual.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    } else if (slot >= 0) {
                        try {
                            if (info.size > 0) {
                                val buffer = requireNotNull(decoder.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                appendMono(output, buffer, channels, encoding)
                                require(output.size() < 40_000_000) { "Декодираният аудио откъс е прекалено голям." }
                            }
                            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally { decoder.releaseOutputBuffer(slot, false) }
                    }
                }
                check(outputEnded && output.size() > 0 && sampleRate in 8000..192000) { "Декодирането на откъса беше прекъснато." }
                val quiet = (sampleRate * pauseMs / 1000) * 2
                val data = output.toByteArray()
                return ByteBuffer.allocate(44 + data.size + quiet).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray()).putInt(capacity() - 8).put("WAVEfmt ".toByteArray())
                    putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
                    put("data".toByteArray()).putInt(data.size + quiet).put(data)
                }.array()
            } finally { decoder.release() }
        } finally { extractor.release() }
    }

    private fun appendMono(output: ByteArrayOutputStream, samples: ByteBuffer, channels: Int, encoding: Int) {
        require(channels in 1..8) { "Неподдържан брой аудио канали." }
        val float = encoding == AudioFormat.ENCODING_PCM_FLOAT
        require(float || encoding == AudioFormat.ENCODING_PCM_16BIT) { "Неподдържано аудио кодиране." }
        val stride = channels * if (float) 4 else 2
        while (samples.remaining() >= stride) {
            var sum = 0
            repeat(channels) { sum += if (float) (samples.float.coerceIn(-1f, 1f) * 32767).toInt() else samples.short.toInt() }
            val mono = sum / channels
            output.write(mono and 255)
            output.write((mono ushr 8) and 255)
        }
    }
}
