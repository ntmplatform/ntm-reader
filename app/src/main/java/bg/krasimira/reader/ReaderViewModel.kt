package bg.krasimira.reader

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

internal data class CatalogPage(
    val feed: Opds.Feed? = null,
    val trail: List<Pair<String, String>> = emptyList(),
    val loading: Boolean = false,
    val issue: String = "",
    val browserUrl: String? = null,
    val search: String = "",
    val suggestions: String = "",
    val hints: List<String> = emptyList(),
)

internal data class CatalogDownloadPrompt(val title: String, val browserUrl: String?, val canRetry: Boolean)

internal class ReaderViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as KrasimiraApp
    private val work = WorkManager.getInstance(app)
    val prefs = app.settings.values.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val books = app.library.books.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val playback = app.playback
    val selected = MutableStateFlow<String?>(null)
    val info = MutableStateFlow("")
    val duplicate = MutableStateFlow<Book?>(null)
    val importing = MutableStateFlow("")
    val error = MutableStateFlow("")
    val download = MutableStateFlow<UUID?>(null)
    val downloadState = MutableStateFlow<WorkInfo?>(null)
    val catalog = MutableStateFlow(CatalogPage())
    private var catalogJob: Job? = null
    private var searching: Job? = null
    private var catalogRetry: (() -> Unit)? = null
    val downloadPrompt = MutableStateFlow<CatalogDownloadPrompt?>(null)
    private var downloadRetry: (() -> Unit)? = null
    private var downloadJob: Job? = null
    private var preview: android.media.MediaPlayer? = null
    val offlineProgress = MutableStateFlow("")
    private var offlineJob: Job? = null

    fun insert(uris: List<Uri>) {
        if (uris.isEmpty() || importing.value.isNotBlank()) return
        if (uris.size > 10) { error.value = "Изберете от 1 до 10 файла. Нито един файл не е добавен."; return }
        viewModelScope.launch {
            importing.value = "Добавяне…"
            try {
                for ((i, uri) in uris.withIndex()) {
                    try {
                        val item = app.library.fromUri(uri) { done, total ->
                            val percent = if (total > 0) " • ${done * 100 / total}%" else ""
                            importing.value = "Добавяне на ${i + 1} от ${uris.size}$percent"
                        }
                        if (item.duplicate) duplicate.value = item.book
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error.value = e.message ?: "Файлът не беше добавен." }
                }
            } finally { importing.value = "" }
        }
    }

    val watchedFiles = app.database.seen().offered().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val brokenFolders = MutableStateFlow<List<String>>(emptyList())
    private var scanJob: Job? = null
    private var lastScan = 0L

    fun scanFolders(force: Boolean = false) {
        if (scanJob?.isActive == true || !force && System.currentTimeMillis() - lastScan < 10_000) return
        lastScan = System.currentTimeMillis()
        scanJob = viewModelScope.launch {
            try { brokenFolders.value = app.watcher.scan().second }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }

    fun chooseFolder(tree: Uri) = operation {
        withContext(Dispatchers.IO) { app.watcher.add(tree) }
        for (lost in brokenFolders.value - tree.toString()) app.watcher.remove(lost)
        brokenFolders.value = emptyList()
        info.value = "Папката се следи. Новите книги ще се показват в библиотеката."
        scanFolders(true)
    }

    fun removeFolder(tree: String) = operation {
        app.watcher.remove(tree)
        brokenFolders.value = brokenFolders.value - tree
    }

    fun skipWatched(uris: Collection<String>) = operation {
        for (uri in uris) app.database.seen().decide(uri, "SKIPPED")
    }

    fun importWatched(uris: Collection<String>) {
        if (uris.isEmpty() || importing.value.isNotBlank()) return
        if (uris.size > Incoming.LIMIT) { error.value = "Изберете от 1 до ${Incoming.LIMIT} файла. Нито един файл не е добавен."; return }
        viewModelScope.launch {
            val problems = mutableListOf<String>()
            try {
                for ((i, uri) in uris.withIndex()) {
                    val name = watchedFiles.value.firstOrNull { it.uri == uri }?.name ?: "Файл ${i + 1}"
                    try {
                        val item = app.incoming.import(Uri.parse(uri)) { done, total ->
                            val percent = if (total > 0) " • ${done * 100 / total}%" else ""
                            importing.value = "Добавяне на ${i + 1} от ${uris.size}$percent"
                        }
                        app.database.seen().decide(uri, "IMPORTED", item.book.hash)
                        if (item.duplicate && uris.size == 1) duplicate.value = item.book
                    } catch (e: CancellationException) { throw e }
                    catch (e: SecurityException) { problems += "$name: ${FolderWatch.REVOKED}"; scanFolders(true) }
                    catch (e: Exception) {
                        app.database.seen().decide(uri, "FAILED")
                        problems += "$name: ${e.message ?: "Файлът не беше добавен."}"
                    }
                }
            } finally { importing.value = "" }
            if (problems.isNotEmpty()) error.value = problems.joinToString("\n")
            else info.value = "Книгите са добавени и се подготвят."
        }
    }

    fun openId(id: String, play: Boolean) = operation {
        val book = app.library.dao.get(id) ?: return@operation
        selected.value = book.id
        if (!play) return@operation
        val ready = withTimeoutOrNull(120_000) { books.first { list -> list.any { it.id == id && it.extraction != "PENDING" } } }
        val current = ready?.firstOrNull { it.id == id }
        if (current?.extraction == "READY" && selected.value == id) player("open", id)
    }

    fun open(book: Book, play: Boolean = false) {
        selected.value = book.id
        if (play && book.extraction == "READY") player("open", book.id)
    }

    fun player(action: String, id: String = "", value: Long = 0, speed: Float = 1f) =
        PlaybackService.command(app, action, id, value, speed)

    fun resumeFromTimer(event: SleepResume, minutes: Long) {
        selected.value = event.bookId
        PlaybackService.resume(app, event, minutes)
    }

    fun remove(ids: Set<String>) = operation {
        if (playback.value.bookId in ids && playback.value.active) {
            player("stop")
            withTimeoutOrNull(4000) { playback.first { !it.active } }
        }
        for (id in ids) app.library.delete(id)
        if (selected.value in ids) selected.value = null
    }
    fun mark(book: Book, finished: Boolean) = operation {
        app.library.dao.status(book.id, if (finished) "FINISHED" else if (book.lastPlayedAt > 0) "LISTENING" else "NEW")
    }
    fun set(key: String, value: String) = operation { app.settings.set(key, value) }
    fun setFields(values: Map<String, String>) = operation { for ((key, value) in values) app.settings.set(key, value) }
    fun secret(key: String, value: String) = operation { withContext(Dispatchers.IO) { app.secrets.set(key, value) } }
    suspend fun savedSecret(key: String) = withContext(Dispatchers.IO) { runCatching { app.secrets.get(key) }.getOrDefault("") }

    suspend fun voices(id: String) = withContext(Dispatchers.IO) {
        app.speech.engine(id, app.settings.all()).voices()
    }
    fun test(id: String, key: String, values: Map<String, String>) = operation {
        withContext(Dispatchers.IO) { app.secrets.set(id, key) }
        for ((keyName, value) in values) app.settings.set(keyName, value)
        val engine = app.speech.engine(id, app.settings.all())
        val voices = engine.voices()
        if (id == "custom") {
            val voice = voices.first().id
            app.cache.obtain("preview", engine, SpeechInput("Здравейте.", voice, 1.0), "custom-test")
        }
        val quota = engine.quota()
        info.value = "Връзката работи. Гласове: ${voices.size}" + if (quota != null) " • Оставащи знаци: $quota" else ""
    }

    /** Speed chosen while the book is not playing; the service applies it on the next open. */
    fun setSpeed(book: Book, speed: Float) = operation { app.library.dao.voice(book.id, book.engine, book.voice, speed.coerceIn(.75f, 2f)) }

    /** New default voice; the book that is playing right now switches to it at once. */
    fun setDefaultVoice(engine: String, voice: String) = operation {
        app.settings.set("engine", engine)
        app.settings.set("voice", voice)
        val state = playback.value
        val current = if (state.active) app.library.dao.get(state.bookId) else null
        if (current != null && (current.engine != engine || current.voice != voice)) {
            app.library.dao.voice(current.id, engine, voice, current.speed)
            player("voice")
        }
    }

    fun updateVoice(book: Book, engine: String, voice: String) = operation {
        app.library.dao.voice(book.id, engine, voice, book.speed)
        if (playback.value.active && playback.value.bookId == book.id) player("voice")
    }

    fun preview(engine: String, voice: String) = operation {
        importing.value = "Подготовка на пример…"
        try {
            val selected = app.speech.engine(engine, app.settings.all())
            val sample = app.cache.obtain("preview", selected, SpeechInput("Здравейте! Това е пример за четене на български.", voice, 1.0), GlasBgModel.REVISION)
            preview?.release()
            preview = android.media.MediaPlayer().apply {
                setDataSource(sample.file.path)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { it.release(); if (preview === it) preview = null }
                setOnErrorListener { media, _, _ -> media.release(); if (preview === media) preview = null; true }
                prepareAsync()
            }
        } finally { importing.value = "" }
    }

    fun installVoice(voice: String) = operation {
        importing.value = "Изтегляне на офлайн глас…"
        try { app.speech.piper.download(voice); info.value = "Офлайн гласът е изтеглен." }
        finally { importing.value = "" }
    }

    fun installOcr() = operation {
        importing.value = "Изтегляне на езиковите данни за OCR…"
        try {
            withContext(Dispatchers.IO) { AndroidExtraction(app).downloadOcr() }
            books.value.filter { it.extraction == "OCR_REQUIRED" }.forEach { app.library.queueExtraction(it.id) }
            info.value = "Езиковите данни са готови."
        } finally { importing.value = "" }
    }

    fun offline(book: Book) {
        offlineJob?.cancel()
        offlineJob = operation {
            val settings = app.settings.all()
            val engine = app.speech.engine(book.engine.ifBlank { settings["engine"] ?: "bgmtts" }, settings)
            val voice = book.voice.ifBlank { if (engine.id == settings["engine"]) settings["voice"].orEmpty() else "" }
                .ifBlank { engine.voices().first().id }
            val text = withContext(Dispatchers.IO) { app.library.textFile(book.id).readText() }
            val plan = BookSpeechPlan(text, engine, voice, settings)
            val parts = plan.spans
            val quota = engine.quota()
            require(quota == null || quota >= parts.sumOf { it.text.length }) { "Няма достатъчно знаци в абонамента." }
            var bytes = 0L
            try {
                for (index in parts.indices) {
                    offlineProgress.value = "Откъс ${index + 1}/${parts.size} • ${bytes / 1_000_000} MB"
                    val request = plan.request(index)
                    val audio = app.cache.obtain(book.id, engine, request.speech, plan.signature, request.pauseMs)
                    bytes += audio.file.length()
                }
                info.value = "Аудиото е готово за офлайн слушане • ${bytes / 1_000_000} MB."
            } finally { offlineProgress.value = "" }
        }
    }
    fun cancelOffline() { offlineJob?.cancel() }

    val checkingCatalog = MutableStateFlow(false)

    /** Checks that the address is an OPDS feed, then appends it to the existing catalogs. */
    fun addCatalog(input: String, done: () -> Unit) {
        val url = Opds.catalogUrl(input)
        if (url == null) { error.value = "Въведете HTTPS адрес на каталог, например https://chitanka.info/catalog.opds"; return }
        val current = Opds.catalogs(prefs.value)
        if (url in current) { info.value = "Този каталог вече е добавен."; done(); return }
        if (checkingCatalog.value) return
        operation {
            checkingCatalog.value = true
            try {
                val title = withContext(Dispatchers.IO) {
                    try {
                        val feed = app.opds.feed(url)
                        require(feed.entries.isNotEmpty() || feed.title.isNotBlank()) { "not OPDS" }
                        feed.title
                    }
                    catch (e: OpdsFailure) {
                        when (e.kind) {
                            OpdsFailure.Kind.CHALLENGE -> ""
                            OpdsFailure.Kind.OFFLINE -> throw IllegalStateException("Няма връзка със сайта. Проверете адреса и интернета.")
                            else -> throw IllegalStateException(e.message)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        throw IllegalStateException("На този адрес няма OPDS каталог. Адресът обикновено завършва на /opds, .opds или .xml.")
                    }
                }
                app.settings.set("catalogs", (current + url).joinToString("\n"))
                if (title.isNotBlank()) app.settings.set("catalogTitle:$url", title.trim().take(80))
                info.value = "Каталогът „${title.ifBlank { Opds.catalogName(emptyMap(), url) }}“ е добавен."
                done()
            } finally { checkingCatalog.value = false }
        }
    }

    fun removeCatalog(url: String) = operation {
        val current = Opds.catalogs(prefs.value)
        if (current.size <= 1) { error.value = "Трябва да остане поне един каталог."; return@operation }
        val left = current - url
        app.settings.set("catalogs", left.joinToString("\n"))
        if (catalog.value.trail.firstOrNull()?.first == url) root(left.first())
    }

    fun root(url: String = Opds.ROOT) {
        if (catalog.value.trail.firstOrNull()?.first != url) catalog.value = CatalogPage()
        navigate(url, emptyList())
    }
    fun navigate(url: String, trail: List<Pair<String, String>> = catalog.value.trail) {
        catalogJob?.cancel()
        catalogRetry = { navigate(url, trail) }
        catalogJob = operation {
            val old = catalog.value
            catalog.value = old.copy(loading = true, issue = "", browserUrl = null, hints = emptyList())
            try {
                val (feed, offline) = withContext(Dispatchers.IO) {
                    try { app.opds.feed(url) to false }
                    catch (e: OpdsFailure) {
                        try { app.opds.feed(url, true) to true }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { throw e }
                    }
                }
                val templates = withContext(Dispatchers.IO) {
                    val link = feed.search
                    if (link == null || offline) null to null
                    else if ("opds" in link.type && "{searchTerms}" in link.url) link.url to null
                    else runCatching { app.opds.get(link.url) { response ->
                        response.body?.byteStream()?.use { Opds.searchTemplates(it, response.request.url.toString()) }
                    } }.getOrNull() ?: (null to null)
                }
                catalog.value = CatalogPage(feed, trail + (url to feed.title), issue = if (offline) "Показваме последния запазен каталог." else "",
                    browserUrl = if (offline && Opds.isChitanka(url)) "https://chitanka.info/" else null,
                    search = templates.first ?: old.search, suggestions = templates.second ?: feed.suggestion ?: old.suggestions)
            } catch (failure: OpdsFailure) {
                catalog.value = old.copy(loading = false, issue = catalogUnavailable(old),
                    browserUrl = if (Opds.isChitanka(url)) "https://chitanka.info/" else null)
            } catch (failure: CancellationException) { throw failure }
            catch (_: Exception) {
                catalog.value = old.copy(loading = false, issue = catalogUnavailable(old),
                    browserUrl = if (Opds.isChitanka(url)) "https://chitanka.info/" else null)
            }
        }
    }

    fun next() {
        val page = catalog.value
        val link = page.feed?.next ?: return
        if (page.loading) return
        catalogJob = operation {
            catalog.value = page.copy(loading = true, issue = "", browserUrl = null)
            try {
                val feed = withContext(Dispatchers.IO) { app.opds.feed(link) }
                catalog.value = page.copy(feed = feed.copy(title = page.feed.title,
                    entries = (page.feed.entries + feed.entries).distinctBy { it.id }), loading = false, issue = "", browserUrl = null)
            } catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) {
                catalog.value = page.copy(loading = false, issue = catalogUnavailable(page),
                    browserUrl = if (Opds.isChitanka(link)) "https://chitanka.info/" else null)
                catalogRetry = ::next
            }
        }
    }

    private fun catalogUnavailable(page: CatalogPage) =
        if (page.feed == null) "Каталогът е временно недостъпен."
        else "Можете да продължите с вече заредените книги."

    fun backCatalog() {
        val trail = catalog.value.trail.dropLast(1)
        if (trail.isNotEmpty()) navigate(trail.last().first, trail.dropLast(1))
    }

    fun search(query: String) {
        val template = catalog.value.search
        if (template.isBlank()) { info.value = "Каталогът не предоставя търсене на тази страница."; return }
        if (query.isNotBlank()) navigate(Opds.query(template, query.trim()))
    }

    fun hints(query: String) {
        searching?.cancel()
        val template = catalog.value.suggestions
        if (query.length < 3 || template.isBlank()) { catalog.update { it.copy(hints = emptyList()) }; return }
        searching = viewModelScope.launch {
            delay(450)
            val url = if ("{searchTerms}" in template) Opds.query(template, query) else return@launch
            val items = withContext(Dispatchers.IO) {
                runCatching {
                    app.opds.get(url) { response ->
                        val data = Json.parseToJsonElement(response.body?.string().orEmpty())
                        val values = (data as? JsonArray)?.let { it.getOrNull(1) as? JsonArray ?: it }.orEmpty()
                        values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.take(8)
                    }
                }.getOrDefault(emptyList())
            }
            catalog.update { it.copy(hints = items) }
        }
    }

    fun enqueue(entry: Opds.Entry) = operation {
        val existing = app.library.dao.byUrn(entry.id)
        if (existing != null) { duplicate.value = existing; return@operation }
        val link = Opds.preferred(entry, prefs.value["format"].orEmpty()) ?: error("Няма поддържан формат за изтегляне.")
        val source = CatalogQueue.Source(link.url, entry.id, entry.title, entry.authors.joinToString { it.name }, entry.cover.orEmpty())
        enqueue(source, Opds.bookPage(entry, link.url), alreadyRetried = false)
    }

    private suspend fun enqueue(source: CatalogQueue.Source, browserUrl: String?, alreadyRetried: Boolean) {
        val id = CatalogQueue.add(app, source)
        downloadPrompt.value = null
        downloadRetry = null
        download.value = id
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            work.getWorkInfoByIdFlow(id).filterNotNull().collect { state ->
                downloadState.value = state
                val challenge = state.outputData.getString("challenge")
                if (state.state == WorkInfo.State.SUCCEEDED) {
                    val bookId = state.outputData.getString("book") ?: return@collect
                    val book = app.library.dao.get(bookId) ?: return@collect
                    if (state.outputData.getBoolean("duplicate", false)) duplicate.value = book
                    else { selected.value = book.id; info.value = "Книгата е добавена и се подготвя." }
                } else if (challenge != null) {
                    downloadPrompt.value = CatalogDownloadPrompt(source.title, browserUrl, !alreadyRetried)
                    if (!alreadyRetried) downloadRetry = { operation { enqueue(source, browserUrl, alreadyRetried = true) } }
                } else if (state.state == WorkInfo.State.FAILED) {
                    error.value = state.outputData.getString("reason") ?: "Книгата не може да се изтегли."
                }
                if (state.state.isFinished) cancel()
            }
        }
    }

    fun cancelDownload() { download.value?.let { work.cancelWorkById(it) } }
    fun retryCatalog() { catalogRetry?.invoke() }

    fun retryCatalogDownload() {
        val retry = downloadRetry ?: return
        downloadRetry = null
        downloadPrompt.value = null
        retry()
    }

    fun dismissCatalogDownloadPrompt() {
        downloadRetry = null
        downloadPrompt.value = null
    }

    fun operation(action: suspend () -> Unit): Job = viewModelScope.launch {
        try { action() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error.value = e.message ?: "Операцията не успя." }
    }

    override fun onCleared() {
        preview?.release()
        super.onCleared()
    }
}
