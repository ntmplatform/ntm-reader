package bg.krasimira.reader

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

internal object EdgeProtocol {
    private const val HOST = "speech.platform.bing.com/consumer/speech/synthesize/readaloud"
    private const val CLIENT = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val VERSION = "143.0.3650.75"
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"
    private val date = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
    private fun uuid() = UUID.randomUUID().toString().replace("-", "")
    fun connection(time: Long) = "wss://$HOST/edge/v1?TrustedClientToken=$CLIENT&ConnectionId=${uuid()}&Sec-MS-GEC=${token(time)}&Sec-MS-GEC-Version=2-$VERSION"
    fun headers() = mapOf("User-Agent" to USER_AGENT, "Origin" to "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold",
        "Pragma" to "no-cache", "Cache-Control" to "no-cache", "Accept-Language" to "en-US,en;q=0.9",
        "Cookie" to "muid=${uuid().uppercase()};")
    fun config(time: Long) = "X-Timestamp:${date.format(Instant.ofEpochSecond(time).atOffset(ZoneOffset.UTC))}\r\n" +
        "Content-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
        """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}""" + "\r\n"
    fun ssml(text: String, voice: String, rate: Double, time: Long) =
        "X-RequestId:${uuid()}\r\nContent-Type:application/ssml+xml\r\n" +
            "X-Timestamp:${date.format(Instant.ofEpochSecond(time).atOffset(ZoneOffset.UTC))}Z\r\nPath:ssml\r\n\r\n" +
            speechXml(text, voice, rate, "en-US")

    fun audioPacket(bytes: ByteArray): ByteArray? {
        if (bytes.size < 2) return null
        val length = (bytes[0].toInt() and 255) * 256 + (bytes[1].toInt() and 255)
        if (length + 2 > bytes.size) return null
        val headers = bytes.copyOfRange(2, length + 2).decodeToString()
        return if (headers.contains("Path:audio", true)) bytes.copyOfRange(length + 2, bytes.size) else null
    }

    private fun constantAt(index: Int) = EdgeDigestConstants.sha256_round_constants[index]
    private fun small0(x: Int) = Integer.rotateRight(x, 7) xor Integer.rotateRight(x, 18) xor (x ushr 3)
    private fun small1(x: Int) = Integer.rotateRight(x, 17) xor Integer.rotateRight(x, 19) xor (x ushr 10)
    private fun expand(w: IntArray, start: Int) {
        for (i in start..63) w[i] = small1(w[i - 2]) + w[i - 7] + small0(w[i - 15]) + w[i - 16]
    }
    private fun rounds(state: IntArray, words: IntArray, start: Int = 0): IntArray {
        var (a, b, c, d, e) = state
        var f = state[5]
        var g = state[6]
        var h = state[7]
        for (i in start..63) {
            val big1 = Integer.rotateRight(e, 6) xor Integer.rotateRight(e, 11) xor Integer.rotateRight(e, 25)
            val big0 = Integer.rotateRight(a, 2) xor Integer.rotateRight(a, 13) xor Integer.rotateRight(a, 22)
            val constant = if (i == 14 && start == 14) 0xC9DC06A7u.toInt() else constantAt(i)
            val t1 = h + big1 + (g xor (e and (f xor g))) + constant + words[i]
            val t2 = big0 + ((a and b) or (c and (a or b)))
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        return intArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun digest(data: ByteArray): ByteArray {
        val w = IntArray(64)
        w[14] = ByteBuffer.wrap(byteArrayOf(0) + data.copyOfRange(0, 3)).int
        w[15] = ByteBuffer.wrap(data, 3, 4).int
        for (i in 16..29) {
            var value = EdgeDigestConstants.sha256_schedule[i - 16]
            if (i - 2 >= 14) value += small1(w[i - 2]) xor if (i == 16) 0x000B92C0 else 0
            if (i - 7 >= 14) value += w[i - 7]
            if (i - 15 >= 14) value += small0(w[i - 15]) xor if (i == 29) 0x059C0B80 else 0
            w[i] = value
        }
        w[30] = small1(w[28]) + w[23] + small0(w[15]) + w[14] + 0xC9DC06A7u.toInt() - constantAt(14)
        expand(w, 31)
        val state = rounds(EdgeDigestConstants.sha256_state, w, 14)
        state.indices.forEach { state[it] += EdgeDigestConstants.sha256_initial[it] }
        val length = 57 + data.size
        val pad = (55 - length).mod(64)
        val bytes = ByteBuffer.allocate(data.size - 7 + 1 + pad + 8)
            .put(data, 7, data.size - 7).put(0x80.toByte()).put(ByteArray(pad)).putLong(length * 8L).array()
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.remaining() > 0) {
            for (i in 0..15) w[i] = buffer.int
            expand(w, 16)
            val updated = rounds(state, w)
            state.indices.forEach { state[it] += updated[it] }
        }
        return ByteBuffer.allocate(32).apply { state.forEach { putInt(it) } }.array()
    }

    private fun cs64(data: ByteArray, hash: ByteArray): ByteArray {
        fun rotate(x: Int) = Integer.rotateLeft(x, 16)
        val key = ByteBuffer.wrap(hash).order(ByteOrder.LITTLE_ENDIAN)
        val ka = key.int or 1
        val kb = key.int or 1
        val factors = intArrayOf(ka * 0x82893933u.toInt(), kb * 0x82893933u.toInt())
        val coefficient = EdgeDigestConstants.cs64_coefficients
        val terms = (coefficient.indices step 2).map { coefficient[it] * factors[it / 2 % 2] }.toMutableList()
        val offsets = (1 until coefficient.size step 2).map { coefficient[it] }.toMutableList()
        val words = ByteBuffer.allocate(((data.size + 1 + 7) / 8) * 8).order(ByteOrder.LITTLE_ENDIAN)
        words.put(0).put(data).position(0)
        var i = 0
        while (words.hasRemaining()) {
            val word = words.int
            val even = i % 2 == 0
            var t = word * if (even) ka else kb
            var o = rotate(word) * if (even) 0xEF0569FBu.toInt() else 0xC31713DBu.toInt()
            if (i == 0) { t += 0xF2F90B1Au.toInt() * factors[0]; o += 0x0B1A0000 }
            terms += t; offsets += o; i++
        }
        var state = 0
        var acc = 0
        var swapAcc = 0
        var last = 0
        for (index in terms.indices step 2) {
            val x = terms[index]
            val y = terms[index + 1]
            val q1 = rotate(offsets[index] + x) * 0x76F50F34
            swapAcc += rotate(q1) * 0xC3EFEA97u.toInt() + q1
            val q2 = rotate(offsets[index + 1] + y) * 0x1881CE3C
            last = rotate(q2) * 0x35BD1EC9 + q2
            swapAcc += last
            state = rotate(state * ka + x) * 0xCF98B111u.toInt()
            state = rotate(state) * 0x87085B9Fu.toInt()
            state = rotate(state) * 0x12CEB96D
            state = rotate(state) * 0x257E1D83
            acc += state
            var part = rotate(state * kb + y) * 0xA27416F5u.toInt()
            part = rotate(part) * 0xD38396FFu.toInt()
            state = rotate(rotate(part) * 0x7C932B89) * 0xBFA49F69u.toInt()
            acc += state
        }
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(last xor state).putInt(swapAcc xor acc).array()
    }

    fun token(unixSeconds: Long): String {
        val epoch = unixSeconds + 11644473600L
        val ticks = (epoch - epoch % 300L) * 10000000L
        val data = "$ticks$CLIENT".toByteArray(Charsets.US_ASCII)
        val hash = digest(data)
        fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02X".format(it) }
        return "${hex(cs64(data, hash))}-${hex(hash)}"
    }
}
