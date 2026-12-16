package bg.krasimira.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/** Main-thread only. A transition (including ENDED) can arrive during render or cache trimming. */
internal class PlaybackPrefetch(private val scope: CoroutineScope) {
    private var worker: Job? = null
    private var requested = false

    fun request(refill: suspend () -> Unit) {
        requested = true
        if (worker?.isCompleted == false) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            do {
                requested = false
                refill() // Always recompute the next item from the current playlist.
            } while (requested)
        }
        // Main.immediate can synchronously re-enter request() via an ExoPlayer callback.
        worker = job
        job.start()
    }

    suspend fun cancelAndJoin() {
        worker?.cancelAndJoin()
    }
}
