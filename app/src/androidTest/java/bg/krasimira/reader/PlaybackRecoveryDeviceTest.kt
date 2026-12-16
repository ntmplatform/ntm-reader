package bg.krasimira.reader

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Simulate a write failure only in a unique fixture's cache. Run with the player idle. */
@RunWith(AndroidJUnit4::class)
class PlaybackRecoveryDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app

    private suspend fun await(timeout: Long = 60000L, condition: suspend () -> Boolean) {
        withTimeout(timeout) { while (!condition()) delay(100) }
    }

    @Test
    fun playResumesAtNextChunkAfterCacheRecovers() = runBlocking<Unit> {
        check(!app.playback.value.active)
        val token = UUID.randomUUID()
        val source = "Слънцето изгря.\n\nВтората лодка премина под моста и спря на отсрещния бряг.\n\nКрай. $token"
        val fixture = source.byteInputStream().use {
            app.library.import("Recovery-$token.txt", -1, it, LibraryRepository.Metadata())
        }
        check(!fixture.duplicate)
        val id = fixture.book.id
        try {
            await { app.library.dao.get(id)?.extraction == "READY" }
            app.library.dao.voice(id, "bgmtts", "woman", 1f)
            val prefs = app.settings.all()
            val engine = app.speech.engine("bgmtts", prefs)
            val plan = BookSpeechPlan(app.library.textFile(id).readText(), engine, "woman", prefs)
            assertTrue(plan.spans.size >= 3)
            val request = plan.request(1)
            val audio = app.cache.obtain(id, engine, request.speech, plan.signature, request.pauseMs)
            val path = audio.file
            val backup = File(path.parentFile, "fixture.wav")
            check(path.renameTo(backup) && path.mkdir())
            val obstacle = File(path, "block")
            check(obstacle.createNewFile())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                try {
                    scenario.onActivity { PlaybackService.command(it, "open", id) }
                    await { app.playback.value.let { it.bookId == id && it.playing && it.position > 0 } }
                    await { app.playback.value.let { it.active && !it.playing && it.issue.isNotBlank() } }
                    // Let the already-started final retry finish before restoring the file.
                    delay(5000)
                    val stopped = app.playback.value
                    assertTrue(stopped.active && !stopped.playing && stopped.issue.isNotBlank())
                    assertTrue(stopped.charOffset < plan.spans[1].start)
                    Log.i("NTMRecovery", "blocked pos=${stopped.position} char=${stopped.charOffset}")
                    check(obstacle.delete() && path.delete() && backup.renameTo(path))
                    scenario.onActivity { PlaybackService.command(it, "play") }
                    await(15000) { app.playback.value.let {
                        it.playing && it.position > stopped.position && it.charOffset > plan.spans[1].start
                    } }
                    val resumed = app.playback.value
                    assertEquals("", resumed.issue)
                    Log.i("NTMRecovery", "resumed pos=${resumed.position} char=${resumed.charOffset}")
                } finally {
                    if (app.playback.value.bookId == id) {
                        scenario.onActivity { PlaybackService.command(it, "stop") }
                        await { !app.playback.value.active }
                    }
                }
            }
        } finally {
            app.library.delete(id)
        }
    }
}
