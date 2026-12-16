package bg.krasimira.reader

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

internal data class ReaderState(
    val bookId: String = "",
    val title: String = "",
    val text: String = "",
    val active: Boolean = false,
    val playing: Boolean = false,
    val pending: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val charOffset: Int = 0,
    val speed: Float = 1f,
    val timerMs: Long = 0,
    val issue: String = "",
)

class PlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commandMutex = Mutex()
    private var book: Book? = null
    private var text = ""
    private var spans = emptyList<SpeechSpan>()
    private var timeline = PlaybackTimeline(emptyList())
    private var engine: SpeechEngine? = null
    private var speechPlan: BookSpeechPlan? = null
    private var voice = ""
    private var prefs = emptyMap<String, String>()
    private var ready = mutableMapOf<Int, AudioChunk>()
    private val prefetch = PlaybackPrefetch(scope)
    private var queueIssue = ""
    private var load: Job? = null
    private var fade: Long? = null
    private var timerShown = -1L
    private var pending = false
    private var seeking = false
    private var ending = false
    private var issue = ""
    private var lastSave = 0L
    private val state get() = applicationContext.app.playback

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000).build()
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
        player.setHandleAudioBecomingNoisy(true)
        val intent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(intent).build()
        // In-app startService commands do not bind a MediaController. Register for Media3 foreground handling.
        addSession(session)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Log.d("NTMPlayback", "playing=$isPlaying chunk=${index()} state=${player.playbackState}")
                publish()
                if (!isPlaying && !seeking) scope.launch { save() }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                publish()
                if (!seeking) {
                    val oldest = player.currentMediaItemIndex - 5
                    if (oldest > 0) player.removeMediaItems(0, oldest)
                    queueMore()
                }
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                publish()
                if (!seeking) scope.launch { save() }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && !seeking && !ending) {
                    if (index() == spans.lastIndex && spans.isNotEmpty()) {
                        ending = true
                        // The session may destroy the service right after the end, so persist outside its scope.
                        val finished = book
                        val values = listOf(index().toLong(), player.currentPosition, timeline.total())
                        val length = text.length
                        if (finished != null) app.scope.launch {
                            app.library.dao.position(finished.id, length, values[0].toInt(), values[1], values[2], "FINISHED", System.currentTimeMillis())
                        }
                        scope.launch { stopReader() }
                    } else queueMore()
                }
                publish()
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.w("NTMPlayback", "player error=${error.errorCode} chunk=${index()}")
                issue = "Аудиото не може да бъде възпроизведено."
                publish()
            }
        })
        scope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val remaining = fade?.minus(now)
                if (remaining != null) {
                    player.volume = SleepTimer.volume(remaining)
                    val minute = (remaining.coerceAtLeast(0) + 59999) / 60000
                    if (minute != timerShown) {
                        timerShown = minute
                        refreshNotificationMetadata()
                    }
                    if (remaining <= 0) {
                        fade = null
                        save()
                        recordTimerStop()
                        stopReader()
                    }
                }
                if (player.isPlaying && now - lastSave >= 5000) save()
                publish()
                delay(if (remaining != null && remaining <= 10000) 150 else 500)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        if (intent?.action?.startsWith(PREFIX) == true) {
            val action = intent.action!!.removePrefix(PREFIX)
            when (action) {
                "open", "seek", "jump", "skip", "voice", "resume" -> {
                    load?.cancel()
                    load = scope.launch {
                        commandMutex.withLock {
                            try {
                                when (action) {
                                    "open" -> {
                                        app.sleepResume.clear()
                                        open(intent.getStringExtra("book").orEmpty(), requested = intent.getLongExtra("value", 0).takeIf { it > 0 }?.toInt())
                                    }
                                    "resume" -> resumeAfterTimer(intent.getStringExtra("book").orEmpty(),
                                        intent.getLongExtra("value", 0), intent.getIntExtra("chunk", -1), intent.getLongExtra("offset", -1))
                                    "seek" -> seekAbsolute(intent.getLongExtra("value", 0))
                                    "jump" -> seekChar(intent.getLongExtra("value", 0).toInt())
                                    "skip" -> seekAbsolute(absolute() + intent.getLongExtra("value", 0))
                                    "voice" -> book?.id?.let { save(); open(it, changed = true) }
                                }
                            } catch (e: Exception) {
                                // A nested voice lookup timeout must not leave the UI pending.
                                currentCoroutineContext().ensureActive()
                                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                                Log.w("NTMPlayback", "command=$action failure=${e.javaClass.simpleName}")
                                pending = false; seeking = false
                                issue = e.message ?: "Неуспешно възпроизвеждане."
                                publish()
                            }
                        }
                    }
                }
                "pause" -> { app.sleepResume.clear(); player.pause(); scope.launch { save() } }
                "play" -> {
                    app.sleepResume.clear()
                    if (player.mediaItemCount > 0) {
                        player.play()
                        // Play alone cannot restart a non-final exhausted playlist.
                        if (queueIssue.isNotEmpty() || player.playbackState == Player.STATE_ENDED) queueMore()
                    }
                }
                "stop" -> {
                    app.sleepResume.clear()
                    load?.cancel()
                    scope.launch { commandMutex.withLock { save(); stopReader() } }
                }
                "speed" -> {
                    val speed = intent.getFloatExtra("speed", 1f).coerceIn(.75f, 2f)
                    player.setPlaybackSpeed(speed)
                    book?.let { current -> scope.launch { app.library.dao.voice(current.id, current.engine, current.voice, speed) } }
                }
                "timer" -> {
                    val minutes = intent.getLongExtra("value", 0)
                    fade = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60000 else null
                    player.volume = 1f
                    timerShown = -1
                    refreshNotificationMetadata()
                }
                "extend" -> {
                    fade = SleepTimer.extend(fade, SystemClock.elapsedRealtime())
                    player.volume = 1f
                    timerShown = -1
                    refreshNotificationMetadata()
                }
            }
        }
        return result
    }

    private suspend fun open(id: String, changed: Boolean = false, requested: Int? = null, exact: Pair<Int, Long>? = null) {
        if (id.isBlank()) return
        val resume = if (changed) state.value.charOffset else null
        if (!changed) save()
        prefetch.cancelAndJoin()
        seeking = true
        pending = true
        issue = ""
        queueIssue = ""
        ending = false
        player.pause()
        player.clearMediaItems()
        val picked = app.library.dao.get(id) ?: error("Книгата вече не е в библиотеката.")
        require(picked.extraction == "READY") { "Книгата още не е подготвена." }
        book = picked
        publish()
        prefs = app.settings.all()
        val selection = picked.engine.ifBlank { prefs["engine"] ?: "bgmtts" }
        engine = app.speech.engine(selection, prefs)
        voice = picked.voice.ifBlank {
            if (selection == prefs["engine"]) prefs["voice"].orEmpty() else ""
        }.ifBlank { engine!!.voices().firstOrNull()?.id.orEmpty() }
        text = withContext(Dispatchers.IO) { app.library.textFile(id).readText() }
        ready = mutableMapOf()
        speechPlan = BookSpeechPlan(text, requireNotNull(engine), voice, prefs)
        spans = requireNotNull(speechPlan).spans
        check(spans.isNotEmpty()) { "Книгата няма текст за четене." }
        timeline = PlaybackTimeline(spans)
        val restart = picked.status == "FINISHED" || picked.charOffset >= text.trimEnd().length
        val offset = requested ?: resume ?: if (restart) 0 else picked.charOffset
        val sentenceStart = if (changed) BulgarianText.sentences(text)
            .lastOrNull { it.start <= offset }?.start ?: 0 else null
        val (target, approximate) = timeline.fromChar(sentenceStart ?: offset)
        val position = if (changed) 0 else if (requested != null) approximate else if (target == picked.chunkIndex && resume == null && !restart)
            (picked.offsetMs - 2000).coerceAtLeast(0) else (approximate - 2000).coerceAtLeast(0)
        app.library.dao.voice(id, selection, voice, picked.speed)
        book = picked.copy(engine = selection, voice = voice)
        val speed = if (picked.lastPlayedAt == 0L && picked.engine.isBlank())
            prefs["speed"]?.toFloatOrNull()?.coerceIn(.75f, 2f) ?: picked.speed else picked.speed
        player.setPlaybackSpeed(speed)
        if (speed != picked.speed) app.library.dao.voice(id, selection, voice, speed)
        try { place(exact?.first ?: target, exact?.second ?: position, true, sentenceStart ?: requested) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (selection != "bgmtts") throw e
            android.util.Log.w("KRASIMIRA", "Глас БГ failed, falling back to the system voice", e)
            engine = app.speech.engine("system", prefs)
            val system = engine!!.voices().firstOrNull() ?: throw e
            voice = system.id
            speechPlan = BookSpeechPlan(text, requireNotNull(engine), voice, prefs)
            spans = requireNotNull(speechPlan).spans
            timeline = PlaybackTimeline(spans)
            val fallback = timeline.fromChar(offset)
            issue = "Използва се българският системен глас."
            place(fallback.first, fallback.second, true)
        }
    }

    private suspend fun render(index: Int): AudioChunk {
        ready[index]?.takeIf { it.file.isFile }?.let { return it }
        val current = book ?: error("Няма избрана книга.")
        val selected = engine ?: error("Няма избран двигател.")
        val plan = requireNotNull(speechPlan)
        val request = plan.request(index)
        val audio = app.cache.obtain(current.id, selected, request.speech, plan.signature, request.pauseMs)
        ready[index] = audio
        timeline.measured(index, audio.duration)
        return audio
    }

    private fun media(index: Int, file: File): MediaItem {
        val current = requireNotNull(book)
        val countdown = fade?.let { ((it - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 59999) / 60000 }
        val title = if (countdown != null) "$APP_TITLE • Таймер $countdown мин." else APP_TITLE
        return MediaItem.Builder().setMediaId(index.toString()).setUri(android.net.Uri.fromFile(file))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(current.title).build()).build()
    }

    private fun refreshNotificationMetadata() {
        val i = index()
        val file = ready[i]?.file ?: return
        val playlistIndex = player.currentMediaItemIndex
        if (playlistIndex in 0 until player.mediaItemCount) player.replaceMediaItem(playlistIndex, media(i, file))
    }

    private suspend fun place(index: Int, offset: Long, resume: Boolean, character: Int? = null) {
        seeking = true
        pending = true
        queueIssue = ""
        player.pause()
        publish()
        val chunk = render(index)
        val measuredOffset = character?.let { timeline.fromChar(it).second } ?: offset
        player.setMediaItem(media(index, chunk.file), measuredOffset.coerceIn(0, (chunk.duration - 1).coerceAtLeast(0)))
        player.prepare()
        seeking = false
        pending = false
        if (resume) player.play()
        save()
        publish()
        queueMore()
    }

    private fun queueMore() {
        if (seeking || ending || spans.isEmpty() || player.mediaItemCount == 0) return
        prefetch.request {
            try {
                var next = (player.getMediaItemAt(player.mediaItemCount - 1).mediaId.toIntOrNull() ?: index()) + 1
                val first = next
                val count = prefs["prefetch"]?.toIntOrNull()?.coerceIn(1, 15) ?: 5
                while (next < spans.size && next <= index() + maxOf(count, 5).coerceAtMost(35) ||
                    next < spans.size && next <= index() + 35 && timeline.prefix(next) - absolute() < 120000) {
                    val audio = render(next)
                    val waiting = player.playbackState == Player.STATE_ENDED
                    player.addMediaItem(media(next, audio.file))
                    queueIssue = ""
                    if (waiting) {
                        Log.i("NTMPlayback", "refilled chunk=$next playWhenReady=${player.playWhenReady}")
                        val playing = player.playWhenReady
                        player.seekTo(player.mediaItemCount - 1, 0)
                        player.prepare()
                        if (playing) player.play()
                    }
                    next++
                    publish()
                }
                if (next == first) return@request
                val protected = (0 until player.mediaItemCount).mapNotNull { item ->
                    val id = player.getMediaItemAt(item).mediaId.toIntOrNull()
                    ready[id]?.file
                }.toSet()
                withContext(Dispatchers.IO) { app.cache.trim(prefs["cacheMb"]?.toIntOrNull() ?: 1024, protected) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.w("NTMPlayback", "queue failure=${e.javaClass.simpleName} chunk=${index()} state=${player.playbackState}")
                queueIssue = e.message ?: "Следващият откъс не може да се подготви."
                publish()
            }
        }
    }

    private suspend fun seekAbsolute(value: Long) {
        if (spans.isEmpty()) return
        val (index, time) = timeline.locate(value)
        seek(index, time)
    }

    private suspend fun resumeAfterTimer(id: String, minutes: Long, chunk: Int, offset: Long) {
        app.sleepResume.clear()
        val exact = if (chunk >= 0 && offset >= 0) chunk to offset else null
        open(id, exact = exact)
        if (minutes > 0 && spans.isNotEmpty()) {
            val (target, time) = SleepTimer.rewind(timeline, absolute(), minutes.toInt())
            seek(target, time)
        }
    }
    private suspend fun seekChar(value: Int) {
        if (spans.isEmpty()) return
        val (i, time) = timeline.fromChar(value)
        seek(i, time)
    }

    private suspend fun seek(target: Int, offset: Long) {
        val items = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == target.toString() }
        if (items == null) {
            prefetch.cancelAndJoin()
            place(target, offset, player.playWhenReady)
        } else {
            player.seekTo(items, offset.coerceAtMost(timeline.duration(target) - 1))
            save()
            publish()
        }
    }

    private fun index() = player.currentMediaItem?.mediaId?.toIntOrNull() ?: 0
    private fun absolute() = if (spans.isEmpty()) 0 else timeline.absolute(index().coerceIn(spans.indices), player.currentPosition)
    private fun charOffset() = if (spans.isEmpty()) 0 else timeline.charAt(index().coerceIn(spans.indices), player.currentPosition)

    private suspend fun save() {
        val current = book ?: return
        if (spans.isEmpty() || player.mediaItemCount == 0) return
        lastSave = SystemClock.elapsedRealtime()
        val index = index().coerceIn(spans.indices)
        app.library.dao.position(current.id, charOffset(), index, player.currentPosition,
            timeline.total(), "LISTENING", System.currentTimeMillis())
    }

    private fun recordTimerStop() {
        val current = book ?: return
        if (spans.isEmpty() || player.mediaItemCount == 0) return
        app.sleepResume.save(SleepResume(current.id, charOffset(), index().coerceIn(spans.indices),
            player.currentPosition, absolute(), timeline.total(), System.currentTimeMillis()))
    }

    private fun publish() {
        val current = book ?: return
        state.value = ReaderState(current.id, current.title, text, player.mediaItemCount > 0, player.isPlaying,
            pending, absolute(), timeline.total(), charOffset(), player.playbackParameters.speed,
            fade?.minus(SystemClock.elapsedRealtime())?.coerceAtLeast(0) ?: 0, queueIssue.ifEmpty { issue })
    }

    private suspend fun stopReader() {
        prefetch.cancelAndJoin()
        seeking = true
        player.stop()
        player.clearMediaItems()
        fade = null
        player.volume = 1f
        val previous = state.value
        book = null
        spans = emptyList()
        speechPlan = null
        state.value = previous.copy(active = false, playing = false, pending = false, timerMs = 0)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        scope.launch { save() }
        if (!player.isPlaying) stopSelf()
    }

    override fun onDestroy() {
        val current = book
        val currentIdx = index()
        val currentOffset = if (spans.isNotEmpty()) charOffset() else 0
        val ms = player.currentPosition
        val duration = timeline.total()
        if (current != null && player.mediaItemCount > 0 && !ending) {
            val repository = app.library
            CoroutineScope(Dispatchers.IO).launch {
                repository.dao.position(current.id, currentOffset, currentIdx, ms, duration, "LISTENING", System.currentTimeMillis())
            }
        }
        scope.cancel()
        val engines = app.speech
        CoroutineScope(Dispatchers.IO).launch { engines.closeModels() }
        state.value = state.value.copy(active = false, playing = false, pending = false)
        session.release()
        player.release()
        super.onDestroy()
    }

    companion object {
        private const val PREFIX = "bg.krasimira.reader.action."
        internal fun command(context: Context, action: String, book: String = "", value: Long = 0, speed: Float = 1f) {
            context.startService(Intent(context, PlaybackService::class.java).setAction(PREFIX + action)
                .putExtra("book", book).putExtra("value", value).putExtra("speed", speed))
        }

        internal fun resume(context: Context, event: SleepResume, minutes: Long) {
            context.startService(Intent(context, PlaybackService::class.java).setAction(PREFIX + "resume")
                .putExtra("book", event.bookId).putExtra("value", minutes)
                .putExtra("chunk", event.chunkIndex).putExtra("offset", event.offsetMs))
        }
    }
}
