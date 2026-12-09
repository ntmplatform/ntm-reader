package bg.krasimira.reader

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

internal class PiperSpeech(private val app: KrasimiraApp) : SpeechEngine {
    override val id = "piper"
    override val title = "Piper – Димитър (офлайн)"
    override val offline = true
    private val lock = Mutex()
    private val root = File(app.filesDir, "models")
    private var current: Pair<String, OfflineTts>? = null
    override suspend fun voices() = listOf(ReaderVoice("dimitar", "Димитър — Piper"), ReaderVoice("coqui", "Български — Coqui CV"))
    private val base = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"
    private val piper = "https://huggingface.co/rhasspy/piper-voices/resolve/main/bg/bg_BG/dimitar/medium/bg_BG-dimitar-medium.onnx"

    fun installed(voice: String) = File(root, "$voice/model.onnx").isFile && File(root, "$voice/tokens.txt").isFile && File(root, "$voice/revision-2").isFile

    suspend fun download(voice: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (installed(voice)) return@withLock
            require(voice in setOf("dimitar", "coqui"))
            root.mkdirs()
            require(root.usableSpace > 210_000_000) { "Няма достатъчно място за модела." }
            val temp = File(root, ".$voice-download").apply { deleteRecursively(); mkdirs() }
            try {
                if (voice == "coqui") {
                    val archive = File(temp, "coqui.tar.bz2")
                    fetch("$base/vits-coqui-bg-cv.tar.bz2", "fa690d739e2f1e331261a1372d12c726d1f9ac58874bf3cbc4dfd8c95d8c4606", archive)
                    unpack(archive, temp)
                    archive.delete()
                    val sub = File(temp, "vits-coqui-bg-cv")
                    for (name in listOf("model.onnx", "tokens.txt")) {
                        check(File(sub, name).renameTo(File(temp, name))) { "Архивът на Coqui CV е непълен." }
                    }
                    sub.deleteRecursively()
                } else {
                    val model = File(temp, "model.onnx")
                    val config = File(temp, "config.json")
                    fetch(piper, "2305bc55def71c799fbfc866d15415f57a3465097b7bf9be41a14a26574ad6f3", model)
                    fetch("$piper.json", "5e604812cfc68864643ae2b76bdfaea24142afb21f1830f099f2362a3280d514", config)
                    val graph = Json.parseToJsonElement(config.readText()).jsonObject
                    val tokens = graph.getValue("phoneme_id_map").jsonObject.entries
                        .map { (key, value) -> key to value.jsonArray.first().jsonPrimitive.int }
                        .filter { (token, _) -> token.codePointCount(0, token.length) == 1 }
                        .sortedBy { it.second }.distinctBy { it.second }
                    File(temp, "tokens.txt").writeText(tokens.joinToString("\n") { "${it.first} ${it.second}" } + "\n")
                    addMetadata(model, mapOf("model_type" to "vits", "comment" to "piper",
                        "add_blank" to "1", "n_speakers" to "1", "sample_rate" to "22050", "language" to "Bulgarian",
                        "voice" to "bg", "model_lang" to "Bulgarian", "bos_id" to "1", "eos_id" to "2", "pad_id" to "0"))
                    val archive = File(temp, "espeak.tar.bz2")
                    fetch("$base/espeak-ng-data.tar.bz2", "4135ccf82e1f40613491c0874d4945ae9e9c7840933d8e25a6f9e003d9ebf533", archive)
                    unpack(archive, temp)
                    archive.delete()
                }
                File(temp, "revision-2").writeText("2")
                File(root, voice).takeIf { it.isDirectory }?.deleteRecursively()
                check(temp.renameTo(File(root, voice))) { "Моделът не може да се запише." }
            } finally { temp.deleteRecursively() }
        }
    }

    private fun fetch(url: String, checksum: String, target: File) {
        val hash = MessageDigest.getInstance("SHA-256")
        app.http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            require(response.isSuccessful) { "Моделът е недостъпен (HTTP ${response.code})." }
            val stream = requireNotNull(response.body).byteStream()
            target.outputStream().buffered().use { output ->
                val buffer = ByteArray(128 * 1024)
                var total = 0L
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 150_000_000L) { "Архивът е прекалено голям." }
                    hash.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
        }
        check(hash.digest().joinToString("") { "%02x".format(it) } == checksum) { "Контролната сума на модела е грешна." }
    }

    private fun unpack(archive: File, directory: File) {
        var total = 0L
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val target = File(directory, entry.name).canonicalFile
                require(target.path.startsWith(directory.canonicalPath + File.separator))
                if (entry.isDirectory) target.mkdirs()
                else if (entry.isFile) {
                    total += entry.size
                    require(total <= 200_000_000)
                    target.parentFile?.mkdirs()
                    target.outputStream().buffered().use { tar.copyTo(it) }
                }
            }
        }
    }

    private fun addMetadata(model: File, properties: Map<String, String>) {
        fun ByteArrayOutputStream.varint(value: Int) {
            var n = value
            while (n >= 128) { write((n and 127) or 128); n = n ushr 7 }
            write(n)
        }
        fun ByteArrayOutputStream.field(number: Int, bytes: ByteArray) {
            varint(number * 8 + 2); varint(bytes.size); write(bytes)
        }
        val fields = ByteArrayOutputStream()
        for ((key, value) in properties) {
            val encoded = ByteArrayOutputStream()
            encoded.field(1, key.toByteArray())
            encoded.field(2, value.toByteArray())
            fields.field(14, encoded.toByteArray())
        }
        model.appendBytes(fields.toByteArray())
    }

    suspend fun release() = lock.withLock {
        current?.second?.release()
        current = null
    }

    override suspend fun synthesize(input: SpeechInput): SpeechResult = withContext(Dispatchers.IO) {
        lock.withLock {
            require(installed(input.voice)) { "Изтеглете избрания офлайн глас от „Настройки“." }
            val model = current?.takeIf { it.first == input.voice }?.second ?: run {
                current?.second?.release()
                val folder = File(root, input.voice)
                val data = File(folder, "espeak-ng-data")
                OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(model = File(folder, "model.onnx").path,
                        tokens = File(folder, "tokens.txt").path, dataDir = if (data.isDirectory) data.path else "",
                        noiseScale = .5f, noiseScaleW = .333f),
                    numThreads = 2,
                ))).also { current = input.voice to it }
            }
            val audio = model.generate(input.text, 0, input.rate.toFloat())
            SpeechResult(GlasBgModel.pcmWave(audio.samples, audio.sampleRate), "wav")
        }
    }
}
