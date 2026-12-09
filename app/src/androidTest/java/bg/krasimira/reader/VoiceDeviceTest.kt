package bg.krasimira.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app

    @Test
    fun downloadsAndSpeaksBothSherpaVoices() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("piper") == "true")
        val engine = app.speech.piper
        for (voice in engine.voices()) {
            engine.download(voice.id)
            assertTrue(engine.installed(voice.id))
            val audio = app.cache.obtain("voice-device-test", engine,
                SpeechInput("Здравейте. Това е българска книга.", voice.id, 1.0), "sherpa-test")
            assertTrue(voice.id, audio.duration > 500)
        }
        app.library.audioDir("voice-device-test").deleteRecursively()
    }

    @Test
    fun edgeVoiceReturnsDecodableSpeech() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("edge") == "true")
        val engine = app.speech.engine("edge", emptyMap())
        val result = app.cache.obtain("edge-device-test", engine,
            SpeechInput("Здравейте! Това е проверка на гласа.", "bg-BG-KalinaNeural", 1.0),
            "edge-mp3-decoding", pauseMs = 600)
        assertTrue(result.duration > 1000)
        assertTrue(result.file.extension == "wav")
        assertTrue(result.file.inputStream().use { input ->
            ByteArray(4).let { bytes -> input.read(bytes) == 4 && bytes.decodeToString() == "RIFF" }
        })
    }
}
