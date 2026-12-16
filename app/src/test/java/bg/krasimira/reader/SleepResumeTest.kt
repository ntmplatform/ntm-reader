package bg.krasimira.reader

import org.junit.Assert.*
import org.junit.Test

class SleepResumeTest {
    private class MemoryStorage : SleepResumeStorage {
        val values = mutableMapOf<String, String>()
        override fun read(): String? = values["event"]
        override fun write(raw: String) { values["event"] = raw }
        override fun clear() { values.remove("event") }
    }

    private val event = SleepResume("book-1", 4200, 2, 120000, 1320000, 1800000, 1766000000000)

    @Test
    fun saveLoadAndClearRoundTrip() {
        val store = SleepResumeStore(MemoryStorage())
        assertNull(store.load())
        store.save(event)
        assertEquals(event, store.load())
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun eventSurvivesProcessDeathViaNewStoreInstance() {
        val storage = MemoryStorage()
        SleepResumeStore(storage).save(event)
        val reborn = SleepResumeStore(storage)
        assertEquals(event, reborn.load())
        reborn.clear()
        assertNull(SleepResumeStore(storage).load())
    }

    @Test
    fun corruptedOrIncompleteEventsDecodeToNull() {
        assertNull(SleepResume.decode(null))
        assertNull(SleepResume.decode(""))
        assertNull(SleepResume.decode("book-1\n1\n2"))
        assertNull(SleepResume.decode("book-1\nx\n2\n3\n4\n5\n6"))
        assertNull(SleepResume.decode("book-1\n-1\n2\n3\n4\n5\n6"))
        assertNull(SleepResume.decode("\n1\n2\n3\n4\n5\n6"))
        assertNull(SleepResume.decode("book-1\n${Long.MAX_VALUE}\n2\n3\n4\n5\n6"))
        assertNull(SleepResume.decode(event.encode() + "\nextra"))
        assertEquals(event, SleepResume.decode(event.encode()))
    }

    @Test
    fun rewindFiveTenFifteenCrossesChapterBoundaries() {
        val timeline = PlaybackTimeline(listOf(SpeechSpan(0, 100, "а".repeat(100)),
            SpeechSpan(101, 201, "б".repeat(100)), SpeechSpan(202, 302, "в".repeat(100))))
        timeline.measured(0, 600000)
        timeline.measured(1, 600000)
        timeline.measured(2, 600000)
        val position = timeline.absolute(2, 120000)
        assertEquals(1 to 420000L, SleepTimer.rewind(timeline, position, 5))
        assertEquals(1 to 120000L, SleepTimer.rewind(timeline, position, 10))
        assertEquals(0 to 420000L, SleepTimer.rewind(timeline, position, 15))
    }

    @Test
    fun rewindClampsAtBookStart() {
        val timeline = PlaybackTimeline(listOf(SpeechSpan(0, 100, "а".repeat(100)), SpeechSpan(101, 201, "б".repeat(100))))
        timeline.measured(0, 600000)
        timeline.measured(1, 600000)
        val position = timeline.absolute(0, 120000)
        assertEquals(0 to 0L, SleepTimer.rewind(timeline, position, 5))
        assertEquals(0 to 0L, SleepTimer.rewind(timeline, position, 15))
        assertEquals(0 to 0L, SleepTimer.rewind(timeline, 0, 15))
    }

    @Test
    fun rewindWithinCurrentChapterStaysInIt() {
        val timeline = PlaybackTimeline(listOf(SpeechSpan(0, 100, "а".repeat(100)),
            SpeechSpan(101, 201, "б".repeat(100)), SpeechSpan(202, 302, "в".repeat(100))))
        timeline.measured(0, 600000)
        timeline.measured(1, 600000)
        timeline.measured(2, 600000)
        assertEquals(2 to 100000L, SleepTimer.rewind(timeline, timeline.absolute(2, 400000), 5))
    }

    @Test
    fun rewindUsesDurationEstimatesForUnmeasuredChapters() {
        val spans = (0 until 40).map { SpeechSpan(it * 140, it * 140 + 140, "а".repeat(140)) }
        val timeline = PlaybackTimeline(spans)
        assertEquals(9 to 5000L, SleepTimer.rewind(timeline, timeline.absolute(39, 5000), 5))
    }
}
