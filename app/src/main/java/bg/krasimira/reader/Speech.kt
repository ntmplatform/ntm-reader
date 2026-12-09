package bg.krasimira.reader

import android.content.Context
import android.media.MediaMetadataRetriever
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlin.random.Random

internal data class ReaderVoice(val id: String, val name: String)
internal data class SpeechInput(val text: String, val voice: String, val rate: Double, val before: String = "", val after: String = "")
internal data class SpeechResult(val bytes: ByteArray, val extension: String)
internal interface SpeechEngine {
    val id: String
    val title: String
    val requiresKey: Boolean get() = false
    val offline: Boolean get() = false
    val maxChars: Int get() = 2000
    val maxBytes: Int get() = 8000
    suspend fun voices(): List<ReaderVoice>
    suspend fun synthesize(input: SpeechInput): SpeechResult
    suspend fun quota(): Long? = null
}

internal class SpeechFailure(message: String, val code: Int = 0, val waitSeconds: Long = 0) : IOException(message)

internal fun speechXml(text: String, voice: String, rate: Double, locale: String = "bg-BG"): String {
    fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    val speed = "%+d%%".format(Locale.US, ((rate - 1) * 100).roundToInt())
    return """<speak version="1.0" xmlns="http://www.w3.org/2001/10/synthesis" xml:lang="$locale"><voice name="${xml(voice)}"><prosody pitch="+0Hz" rate="$speed" volume="+0%">${xml(text)}</prosody></voice></speak>"""
}

internal val microsoftVoices = listOf(ReaderVoice("bg-BG-KalinaNeural", "Калина"), ReaderVoice("bg-BG-BorislavNeural", "Борислав"))

internal class SpeechEngines(private val app: KrasimiraApp) : AutoCloseable {
    private val models = Mutex()
    private val edgeLock = Mutex()
    private val googleLock = Mutex()
    private var googleLast = 0L
    private var glas: GlasBgModel? = null
    val options = linkedMapOf("bgmtts" to "Глас БГ (BRAIN++) — офлайн", "system" to "Системен глас (Google)",
        "edge" to "Microsoft Калина / Борислав (безплатно, онлайн)", "piper" to "Piper – Димитър (офлайн)",
        "azure" to "Azure", "google" to "Google Chirp 3 HD", "elevenlabs" to "ElevenLabs", "custom" to "Собствен API")
    private val system = SystemSpeech(app)
    private val piperDelegate = lazy { PiperSpeech(app) }
    val piper by piperDelegate

    fun engine(key: String, settings: Map<String, String>): SpeechEngine = when (key) {
        "system" -> system
        "edge" -> edge()
        "piper" -> piper
        "azure", "google", "elevenlabs", "custom" -> cloud(key, settings)
        else -> object : SpeechEngine {
            override val id = "bgmtts"
            override val title = options.getValue(id)
            override val offline = true
            override val maxChars = 550
            override val maxBytes = 2000
            override suspend fun voices() = listOf(ReaderVoice("woman", "Глас БГ — женски"), ReaderVoice("man", "Глас БГ — мъжки"))
            override suspend fun synthesize(input: SpeechInput) = withContext(Dispatchers.IO) {
                models.withLock {
                    val model = glas ?: GlasBgModel { app.assets.open("bgmtts/$it") }.also { glas = it }
                    SpeechResult(GlasBgModel.pcmWave(model.synthesize(input.text, input.voice, input.rate, 0.0)), "wav")
                }
            }
        }
    }

    private fun edge(): SpeechEngine = object : SpeechEngine {
        override val id = "edge"
        override val title = options.getValue(id)
        override suspend fun voices() = microsoftVoices

        override suspend fun synthesize(input: SpeechInput): SpeechResult = edgeLock.withLock {
            delay(Random.nextLong(300, 801))
            withTimeout(45000) {
                suspendCancellableCoroutine { continuation ->
                    val time = System.currentTimeMillis() / 1000
                    val request = Request.Builder().url(EdgeProtocol.connection(time)).apply {
                        EdgeProtocol.headers().forEach { (key, value) -> header(key, value) }
                    }.build()
                    val audio = ByteArrayOutputStream()
                    val socket = app.http.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(EdgeProtocol.config(time))
                            webSocket.send(EdgeProtocol.ssml(input.text, input.voice, input.rate, time))
                        }
                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            EdgeProtocol.audioPacket(bytes.toByteArray())?.let(audio::write)
                        }
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("Path:turn.end", true)) {
                                if (continuation.isActive) {
                                    if (audio.size() > 0) continuation.resume(SpeechResult(audio.toByteArray(), "mp3"))
                                    else continuation.resumeWithException(SpeechFailure("Edge не върна звук."))
                                }
                                webSocket.close(1000, null)
                            }
                        }
                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (continuation.isActive) continuation.resumeWithException(
                                SpeechFailure(if (response?.code == 403) "Edge отказа достъп (403). Изберете друг двигател."
                                    else "Връзката с Edge прекъсна.", response?.code ?: 0))
                        }
                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            if (continuation.isActive) continuation.resumeWithException(SpeechFailure("Edge прекъсна синтеза."))
                        }
                    })
                    continuation.invokeOnCancellation { socket.cancel() }
                }
            }
        }
    }

    private fun cloud(id: String, settings: Map<String, String>): SpeechEngine = object : SpeechEngine {
        override val id = id
        override val title = options.getValue(id)
        override val requiresKey = true
        override val maxChars = when (id) { "azure" -> 3000; "elevenlabs", "google" -> 4500; else -> 2000 }
        override val maxBytes = when (id) { "google" -> 4500; "azure" -> 12000; "elevenlabs" -> 18000; else -> 8000 }

        private val azureUrl: String get() {
            val region = settings["azureRegion"].orEmpty()
            require(region.matches(Regex("[a-z0-9]+"))) { "Въведете валиден регион за Azure." }
            return "https://$region.tts.speech.microsoft.com/cognitiveservices"
        }
        private val googleUrl = "https://texttospeech.googleapis.com/v1"
        private val elevenUrl = "https://api.elevenlabs.io/v1"

        override suspend fun voices(): List<ReaderVoice> = withContext(Dispatchers.IO) {
            when (id) {
                "azure" -> json(get("$azureUrl/voices/list")).jsonArray.filter { item ->
                    val o = item.jsonObject
                    o["Locale"]?.jsonPrimitive?.content == "bg-BG" ||
                        (o["SecondaryLocaleList"] as? JsonArray).orEmpty().any { it.jsonPrimitive.content == "bg-BG" }
                }.map { ReaderVoice(field(it, "ShortName"), "${field(it, "ShortName")} • ${gender(field(it, "Gender"))}") }
                    .ifEmpty { microsoftVoices }
                "google" -> json(get("$googleUrl/voices?languageCode=bg-BG")).jsonObject.getValue("voices").jsonArray
                    .sortedBy { !field(it, "name").contains("Chirp3-HD") }
                    .map { ReaderVoice(field(it, "name"), "${field(it, "name")} • ${gender(field(it, "ssmlGender"))}") }
                "elevenlabs" -> {
                    val voices = mutableListOf<ReaderVoice>()
                    var token = ""
                    val seen = mutableSetOf<String>()
                    do {
                        val suffix = if (token.isBlank()) "" else "&next_page_token=" + java.net.URLEncoder.encode(token, "UTF-8")
                        val response = json(get("https://api.elevenlabs.io/v2/voices?page_size=100$suffix")).jsonObject
                        voices += response.getValue("voices").jsonArray.map { ReaderVoice(field(it, "voice_id"), field(it, "name")) }
                        token = response["next_page_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    } while (token.isNotEmpty() && seen.add(token))
                    voices
                }
                else -> {
                    require(settings["customUrl"].orEmpty().startsWith("https://") &&
                        "{text}" in settings["customBody"].orEmpty()) {
                        "Първо настройте „Собствен API“ с HTTPS адрес и шаблон."
                    }
                    listOf(ReaderVoice(settings["customVoice"].orEmpty().ifBlank { "default" }, "Глас от собствения API"))
                }
            }
        }

        override suspend fun quota(): Long? = if (id == "elevenlabs") withContext(Dispatchers.IO) {
            val subscription = json(get("$elevenUrl/user/subscription")).jsonObject
            subscription.getValue("character_limit").jsonPrimitive.long - subscription.getValue("character_count").jsonPrimitive.long
        } else null

        override suspend fun synthesize(input: SpeechInput): SpeechResult = withContext(Dispatchers.IO) {
            when (id) {
                "azure" -> SpeechResult(call("$azureUrl/v1", speechXml(input.text, input.voice, input.rate),
                    "application/ssml+xml", mapOf("X-Microsoft-OutputFormat" to "riff-24khz-16bit-mono-pcm")), "wav")
                "google" -> googleLock.withLock {
                    delay((googleLast + 410L - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    googleLast = android.os.SystemClock.elapsedRealtime()
                    fun body(rate: Boolean) = buildJsonObject {
                        putJsonObject("input") { put("text", input.text) }
                        putJsonObject("voice") { put("languageCode", "bg-BG"); put("name", input.voice) }
                        putJsonObject("audioConfig") {
                            put("audioEncoding", "LINEAR16")
                            put("sampleRateHertz", 24000)
                            if (rate) put("speakingRate", input.rate)
                        }
                    }.toString()
                    val url = "$googleUrl/text:synthesize"
                    val data = try { call(url, body(input.rate != 1.0)) }
                    catch (e: SpeechFailure) { if (e.code == 400 && input.rate != 1.0) call(url, body(false)) else throw e }
                    SpeechResult(decode64(field(json(data), "audioContent")), "wav")
                }
                "elevenlabs" -> {
                    require(input.voice.matches(Regex("[A-Za-z0-9_-]+"))) { "Изберете валиден глас на ElevenLabs." }
                    val model = settings["elevenModel"] ?: "eleven_multilingual_v2"
                    fun body(language: Boolean) = buildJsonObject {
                        put("text", input.text); put("model_id", model); put("seed", 1234)
                        if (language) put("language_code", "bg")
                        if (model != "eleven_v3") {
                            put("previous_text", input.before.takeLast(500)); put("next_text", input.after.take(500))
                        }
                        putJsonObject("voice_settings") { put("stability", .5); put("similarity_boost", .75); put("speed", input.rate.coerceIn(.7, 1.2)) }
                    }.toString()
                    val url = "$elevenUrl/text-to-speech/${input.voice}?output_format=mp3_44100_128"
                    val bytes = try { call(url, body(true)) }
                    catch (e: SpeechFailure) { if (e.code in setOf(400, 422)) call(url, body(false)) else throw e }
                    SpeechResult(bytes, "mp3")
                }
                else -> {
                    val url = settings["customUrl"].orEmpty()
                    require(url.startsWith("https://")) { "Въведете HTTPS адрес за собствения API." }
                    val template = settings["customBody"].orEmpty()
                    require("{text}" in template) { "Добавете {text} в JSON шаблона." }
                    val body = template.replace(Regex("""\{(text|voice)}""")) {
                        JsonPrimitive(if (it.groupValues[1] == "text") input.text else input.voice).toString().drop(1).dropLast(1)
                    }
                    json(body.toByteArray())
                    val data = call(url, body)
                    val content = if (settings["customResponse"] == "base64")
                        decode64(field(json(data), settings["customField"].orEmpty().ifBlank { "audio" })) else data
                    SpeechResult(content, audioExtension(content))
                }
            }
        }

        private fun get(url: String) = call(url, null)
        private fun call(url: String, body: String?, contentType: String = "application/json",
                         extra: Map<String, String> = emptyMap()): ByteArray {
            val key = app.secrets.get(id)
            if (id != "custom") require(key.isNotBlank()) { "Въведете API ключ за $title." }
            val request = Request.Builder().url(url).header("User-Agent", "NTMReader/" + BuildConfig.VERSION_NAME).apply {
                when (id) {
                    "azure" -> header("Ocp-Apim-Subscription-Key", key)
                    "google" -> header("x-goog-api-key", key)
                    "elevenlabs" -> header("xi-api-key", key)
                    "custom" -> settings["customHeader"]?.takeIf { it.isNotBlank() && key.isNotBlank() }?.let { header(it, key) }
                }
                extra.forEach { (k, v) -> header(k, v) }
                if (body != null) post(body.toRequestBody(contentType.toMediaType()))
            }.build()
            return app.http.newCall(request).execute().use {
                if (!it.isSuccessful) throw SpeechFailure("$title върна HTTP ${it.code}.", it.code,
                    it.header("Retry-After")?.let { wait -> Opds.retryAfter(wait, 0) } ?: 0)
                val response = it.body ?: throw SpeechFailure("Двигателят не върна звук.")
                response.source().use { source ->
                    val data = ByteArrayOutputStream()
                    val buffer = ByteArray(16384)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        if (data.size() + read > 24_000_000) throw SpeechFailure("Отговорът на двигателя е прекалено голям.")
                        data.write(buffer, 0, read)
                    }
                    data.toByteArray()
                }
            }
        }
    }

    suspend fun closeModels() = withContext(Dispatchers.IO) {
        models.withLock { glas?.close(); glas = null }
        if (piperDelegate.isInitialized()) piper.release()
    }
    override fun close() { system.close(); glas?.close(); glas = null }
    private fun field(json: JsonElement, name: String) = json.jsonObject[name]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun json(raw: ByteArray) = Json.parseToJsonElement(raw.decodeToString())
    private fun decode64(data: String) = java.util.Base64.getDecoder().decode(data)
    private fun gender(value: String) = when (value.lowercase()) { "female" -> "женски"; "male" -> "мъжки"; else -> "неуказан" }
    private fun audioExtension(data: ByteArray) = when (data.take(4).toByteArray().decodeToString()) { "RIFF" -> "wav"; "OggS" -> "ogg"; else -> "mp3" }
}

internal class SystemSpeech(private val app: Context) : SpeechEngine, AutoCloseable {
    override val id = "system"
    override val title = "Системен глас (Google)"
    override val offline = true
    private var instance: TextToSpeech? = null
    private val lock = Mutex()

    private suspend fun initialized() = withContext(Dispatchers.Main.immediate) {
        instance ?: suspendCancellableCoroutine { continuation ->
            var ready: TextToSpeech? = null
            ready = TextToSpeech(app, { result ->
                val tts = ready
                if (continuation.isActive && tts != null) {
                    if (result == TextToSpeech.SUCCESS) continuation.resume(tts)
                    else { tts.shutdown(); continuation.resumeWithException(SpeechFailure("Системният двигател за говор е недостъпен.")) }
                }
            })
            continuation.invokeOnCancellation { ready.shutdown() }
        }.also { instance = it }
    }

    override suspend fun voices(): List<ReaderVoice> = lock.withLock {
        val tts = withTimeout(10000) { initialized() }
        tts.voices.orEmpty().filter { it.locale.language == "bg" }.sortedBy { it.isNetworkConnectionRequired }
            .map { ReaderVoice(it.name, "Български • ${if (it.isNetworkConnectionRequired) "онлайн" else "офлайн"} (${it.name})") }
    }

    override suspend fun synthesize(input: SpeechInput): SpeechResult = lock.withLock {
        val tts = withTimeout(10000) { initialized() }
        val voice = tts.voices.orEmpty().filter { it.locale.language == "bg" }.sortedBy { it.isNetworkConnectionRequired }
        val selected = voice.firstOrNull { it.name == input.voice } ?: voice.firstOrNull()
            ?: throw SpeechFailure("Липсва български системен глас. Инсталирайте езиковите данни за Google TTS.", 400)
        val file = File.createTempFile("tts-", ".wav", app.cacheDir)
        try {
            withTimeout(45000) {
                withContext(Dispatchers.Main.immediate) {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        val id = UUID.randomUUID().toString()
                        tts.voice = selected
                        tts.setSpeechRate(input.rate.toFloat())
                        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) { if (utteranceId == id && continuation.isActive) continuation.resume(Unit) }
                            @Deprecated("Framework callback")
                            override fun onError(utteranceId: String?) { if (utteranceId == id && continuation.isActive) continuation.resumeWithException(SpeechFailure("Системният глас не върна звук.")) }
                        })
                        if (tts.synthesizeToFile(input.text, android.os.Bundle(), file, id) != TextToSpeech.SUCCESS && continuation.isActive)
                            continuation.resumeWithException(SpeechFailure("Системният глас не успя да създаде звук."))
                        continuation.invokeOnCancellation { tts.stop() }
                    }
                }
            }
            SpeechResult(file.readBytes(), "wav")
        } finally { file.delete() }
    }

    override fun close() { instance?.shutdown(); instance = null }
}

internal data class AudioChunk(val file: File, val duration: Long)
internal class SpeechCache(private val app: KrasimiraApp) {
    private val mutex = Mutex()

    suspend fun obtain(bookId: String, engine: SpeechEngine, input: SpeechInput, signature: String,
                       pauseMs: Int = 0): AudioChunk = withContext(Dispatchers.IO) {
        val hash = MessageDigest.getInstance("SHA-256").digest(
            listOf(engine.id, input.voice, input.rate.toString(), signature, input.text, pauseMs.toString()).joinToString("\u0000").toByteArray()
        ).joinToString("") { "%02x".format(it) }
        val folder = app.library.audioDir(bookId).apply { mkdirs() }
        mutex.withLock {
            for (ext in listOf("wav", "mp3", "ogg")) {
                val path = File(folder, "$hash.$ext")
                if (path.exists()) {
                    try {
                        val duration = mediaDuration(path)
                        path.setLastModified(System.currentTimeMillis())
                        return@withLock AudioChunk(path, duration)
                    } catch (_: Exception) { path.delete() }
                }
            }
            var last: Exception? = null
            val retries = if (engine.offline) 1 else 6
            repeat(retries + 1) { attempt ->
                try {
                    val result = engine.synthesize(input)
                    val extension = if (pauseMs > 0) "wav" else result.extension
                    val temporary = File.createTempFile(hash.take(10), ".${result.extension}", folder)
                    try {
                        val bytes = if (pauseMs > 0 && result.extension == "wav") appendSilence(result.bytes, pauseMs)
                            else result.bytes
                        temporary.writeBytes(bytes)
                        if (pauseMs > 0 && result.extension != "wav") {
                            val padded = CompressedAudio.waveWithPause(temporary, pauseMs)
                            temporary.writeBytes(padded)
                        }
                        val length = mediaDuration(temporary)
                        require(length in maxOf(25L, input.text.length * 5L)..maxOf(12000L, input.text.length * 450L)) {
                            "Двигателят върна звук с неочаквана продължителност."
                        }
                        val output = File(folder, "$hash.$extension")
                        check(temporary.renameTo(output)) { "Кешът няма свободно място." }
                        return@withLock AudioChunk(output, length)
                    } finally { temporary.delete() }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    last = SpeechFailure("Времето за синтез изтече.")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is SpeechFailure && e.code in 400..499 && e.code !in listOf(403, 429)) throw e
                    if (e is IllegalArgumentException && attempt > 0) throw e
                    last = e
                }
                if (attempt < retries) delay(maxOf(1000L shl attempt, ((last as? SpeechFailure)?.waitSeconds ?: 0) * 1000))
            }
            throw last ?: SpeechFailure("Неуспешен синтез.")
        }
    }

    private fun mediaDuration(path: File): Long {
        require(path.length() > 44) { "Двигателят върна празен звук." }
        val media = MediaMetadataRetriever()
        try {
            media.setDataSource(path.absolutePath)
            return media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
                ?: throw SpeechFailure("Аудиофайлът е повреден.")
        } finally { media.release() }
    }

    private fun appendSilence(bytes: ByteArray, pauseMs: Int): ByteArray {
        if (bytes.size < 44 || bytes.copyOfRange(0, 4).decodeToString() != "RIFF") return bytes
        val src = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var index = 12
        var byteRate = 0
        while (index + 8 <= bytes.size) {
            val kind = bytes.copyOfRange(index, index + 4).decodeToString()
            val length = src.getInt(index + 4)
            if (length < 0 || index.toLong() + 8 + length > bytes.size) return bytes
            if (kind == "fmt " && length >= 16) byteRate = src.getInt(index + 16)
            if (kind == "data") {
                if (byteRate !in 1000..768000 || index + 8 + length != bytes.size) return bytes
                val padding = ((byteRate.toLong() * pauseMs / 1000) / 2 * 2).toInt()
                return bytes.copyOf(bytes.size + padding).also {
                    java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putInt(4, it.size - 8).putInt(index + 4, length + padding)
                }
            }
            index += 8 + length + (length and 1)
        }
        return bytes
    }

    fun trim(limitMb: Int, protected: Set<File>) {
        val files = File(app.cacheDir, "audio").walkTopDown().filter { it.isFile }.sortedBy(File::lastModified).toList()
        var bytes = files.sumOf(File::length)
        val maximum = limitMb.coerceAtLeast(10) * 1024L * 1024
        for (file in files) {
            if (bytes <= maximum) break
            if (file !in protected) {
                val length = file.length()
                if (file.delete()) bytes -= length
            }
        }
    }
}
