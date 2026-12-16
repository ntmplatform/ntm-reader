package bg.krasimira.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPrefetchTest {
    @Test
    fun endOfQueueDuringCacheTrimIsRecheckedOnce() = runBlocking {
        val queue = PlaybackPrefetch(this)
        val trimming = CompletableDeferred<Unit>()
        val trimmed = CompletableDeferred<Unit>()
        val refilled = CompletableDeferred<Unit>()
        var passes = 0
        val refill: suspend () -> Unit = {
            if (++passes == 1) {
                trimming.complete(Unit)
                trimmed.await()
            } else {
                refilled.complete(Unit)
            }
        }
        withTimeout(2000) {
            queue.request(refill)
            trimming.await()
            repeat(3) { queue.request(refill) }
            trimmed.complete(Unit)
            refilled.await()
        }
        assertEquals(2, passes)
    }

    @Test
    fun immediatePlayerCallbackDoesNotStartConcurrentWork() = runBlocking {
        val queue = PlaybackPrefetch(CoroutineScope(coroutineContext + Dispatchers.Unconfined))
        var passes = 0
        lateinit var refill: suspend () -> Unit
        refill = {
            if (++passes == 1) {
                queue.request(refill)
                assertEquals(1, passes)
            }
        }
        queue.request(refill)
        assertEquals(2, passes)
    }

    @Test
    fun cancellationDropsPendingWorkBeforeBookSwitch() = runBlocking {
        val queue = PlaybackPrefetch(this)
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        var old = 0
        val render: suspend () -> Unit = {
            old++
            started.complete(Unit)
            awaitCancellation()
        }
        withTimeout(2000) {
            queue.request(render)
            started.await()
            queue.request(render)
            queue.cancelAndJoin()
            queue.request { finished.complete(Unit) }
            finished.await()
        }
        assertEquals(1, old)
    }
}
