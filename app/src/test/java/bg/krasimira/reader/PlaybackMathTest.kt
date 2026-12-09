package bg.krasimira.reader

import org.junit.Assert.*
import org.junit.Test

class PlaybackMathTest {
    @Test
    fun seekSpansAndVoiceChangesKeepLogicalPosition() {
        val spans = listOf(SpeechSpan(0, 100, "а".repeat(100)), SpeechSpan(101, 201, "б".repeat(100)),
            SpeechSpan(202, 302, "в".repeat(100)))
        val timeline = PlaybackTimeline(spans)
        timeline.measured(0, 6000)
        timeline.measured(1, 20000)
        timeline.measured(2, 10000)
        assertEquals(1 to 9000L, timeline.locate(timeline.absolute(0, 5000) + 10000))
        assertEquals(0 to 5000L, timeline.locate(timeline.absolute(1, 9000) - 10000))
        val character = timeline.charAt(1, 10000)
        val replacement = PlaybackTimeline(listOf(SpeechSpan(0, 150, "а".repeat(150)),
            SpeechSpan(150, 302, "б".repeat(152))))
        assertTrue(replacement.fromChar(character).first == 1)
    }

    @Test
    fun timerFadeAndExtendUseMonotonicDeadline() {
        assertEquals(1f, SleepTimer.volume(20_000), 0.001f)
        assertEquals(.5f, SleepTimer.volume(5_000), 0.001f)
        assertEquals(0f, SleepTimer.volume(-1), 0.001f)
        assertEquals(309_000L, SleepTimer.extend(9_000, 3_000))
        assertEquals(303_000L, SleepTimer.extend(null, 3_000))
    }

    @Test
    fun microsoftHandshakeMatchesReferenceDigest() {
        assertEquals("FDA8112B8756B195-BA3F4ED428AF8E21948543EAD66D831CEAAFE0A00E5471312ECDDC3C7422E611",
            EdgeProtocol.token(1780000000))
    }
}
