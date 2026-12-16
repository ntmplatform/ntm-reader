package bg.krasimira.reader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import bg.krasimira.reader.ui.*
import bg.krasimira.reader.ui.theme.LyraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private val reader: ReaderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleOpen(intent)
        lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) reader.scanFolders()
        })
        setContent {
            val prefs by reader.prefs.collectAsState()
            ReaderHome(reader, prefs) { dark ->
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    private fun handleOpen(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_BOOK) ?: return
        reader.openId(id, intent.getBooleanExtra(EXTRA_PLAY, false))
    }

    companion object {
        const val EXTRA_BOOK = "bg.krasimira.reader.BOOK"
        const val EXTRA_PLAY = "bg.krasimira.reader.PLAY"
    }
}

/** Entry point and navigation: the selected book shows the player, otherwise one of the three tabs. */
@Composable
private fun ReaderHome(model: ReaderViewModel, prefs: Map<String, String>, systemBars: (Boolean) -> Unit) {
    val books by model.books.collectAsState()
    val playing by model.playback.collectAsState()
    val activeId by model.selected.collectAsState()
    val info by model.info.collectAsState()
    val error by model.error.collectAsState()
    val duplicate by model.duplicate.collectAsState()
    val importing by model.importing.collectAsState()
    val offline by model.offlineProgress.collectAsState()
    val catalog by model.catalog.collectAsState()
    val book = books.firstOrNull { it.id == activeId }
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var about by rememberSaveable { mutableStateOf(false) }
    var readAlong by rememberSaveable { mutableStateOf(false) }
    var paidRequest by remember { mutableStateOf(false) }
    var voiceFor by remember { mutableStateOf<Book?>(null) }
    var defaultVoice by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(emptySet<String>()) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    var sleepResume by remember { mutableStateOf<SleepResume?>(null) }
    var sleepTimerPrompt by remember { mutableStateOf(false) }
    val snacks = remember { SnackbarHostState() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val intent = result.data
            val clip = intent?.clipData
            val files = if (clip == null) listOfNotNull(intent?.data)
                else (0 until clip.itemCount).map { clip.getItemAt(it).uri }
            model.insert(files)
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val tree = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && tree != null) model.chooseFolder(tree)
    }
    fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload"))
        runCatching { folderPicker.launch(intent) }.onFailure { model.error.value = "Изборът на папка не е наличен на това устройство." }
    }
    fun notifications() {
        if (!askedNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askedNotifications = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    fun add() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload"))
        picker.launch(intent)
    }
    fun play(target: Book) { notifications(); model.open(target, play = true) }

    fun resumeFromTimer(event: SleepResume, minutes: Long) {
        sleepResume = null
        sleepTimerPrompt = false
        notifications()
        model.resumeFromTimer(event, minutes)
    }

    LaunchedEffect(info) {
        if (info.isNotBlank()) { snacks.showSnackbar(info); model.info.value = "" }
    }
    LaunchedEffect(tab) {
        if (tab == 0) model.scanFolders()
        if (tab == 1 && model.catalog.value.feed == null && !model.catalog.value.loading)
            model.root(prefs["catalogs"]?.lineSequence()?.firstOrNull { it.startsWith("https://") } ?: Opds.ROOT)
    }
    LaunchedEffect(activeId) { if (activeId == null) readAlong = false }
    LaunchedEffect(Unit) {
        val event = withContext(Dispatchers.IO) { model.app.sleepResume.load() } ?: return@LaunchedEffect
        val found = withTimeoutOrNull(10_000) { model.books.first { list -> list.any { it.id == event.bookId } } }
        if (found == null) withContext(Dispatchers.IO) { model.app.sleepResume.clear() }
        else if (!playing.active) sleepResume = event
    }
    BackHandler(book != null || about || selection.isNotEmpty() || tab != 0) {
        when {
            readAlong -> readAlong = false
            book != null -> model.selected.value = null
            about -> about = false
            selection.isNotEmpty() -> selection = emptySet()
            tab == 1 && catalog.trail.size > 1 -> model.backCatalog()
            else -> tab = 0
        }
    }

    // The player is always dark; every other screen, the read-along text included, follows the chosen theme.
    LyraTheme(prefs["theme"], forceDark = book != null && !readAlong) { dark ->
        SideEffect { systemBars(dark) }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                book != null && readAlong -> Column {
                    ProgressStrip(importing, offline, model::cancelOffline)
                    ReadAlongScreen(model, book, playing, prefs["readSize"]?.toIntOrNull() ?: 19, { model.set("readSize", it.toString()) },
                        onBack = { readAlong = false }, onPlay = { play(book) })
                }
                book != null -> Box {
                    PlayerScreen(model, book, playing, onClose = { model.selected.value = null }, onPlay = { play(book) },
                        onRemove = { remove = setOf(book.id) }, onVoice = { voiceFor = book }, onText = { readAlong = true })
                    Box(Modifier.statusBarsPadding()) { ProgressStrip(importing, offline, model::cancelOffline) }
                }
                about -> AboutScreen { about = false }
                else -> Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snacks) },
                    bottomBar = {
                        Column {
                            val current = books.firstOrNull { it.id == playing.bookId }
                            if (current != null && playing.active) MiniPlayer(current, playing, onOpen = { model.open(current) }) {
                                model.player(if (playing.playing) "pause" else "play")
                            }
                            NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                                listOf<Triple<String, ImageVector, Int>>(Triple("Библиотека", LyraIcons.Library, 0),
                                    Triple("Читанка", LyraIcons.Compass, 1), Triple("Настройки", LyraIcons.Tune, 2)).forEach { (label, icon, index) ->
                                    NavigationBarItem(selected = tab == index, onClick = { tab = index; selection = emptySet() },
                                        icon = { Icon(icon, null, Modifier.size(22.dp)) }, label = { Text(label) },
                                        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                            selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            selectedTextColor = MaterialTheme.colorScheme.onBackground,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant))
                                }
                            }
                        }
                    },
                ) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        ProgressStrip(importing, offline, model::cancelOffline)
                        when (tab) {
                            0 -> if (books.isEmpty()) WelcomeScreen(::add) { tab = 1 }
                                else LibraryScreen(model, books, playing, selection, { selection = it }, ::add, { remove = it },
                                    { voiceFor = it }, ::play, ::chooseFolder)
                            1 -> CatalogScreen(model, catalog, prefs, ::notifications)
                            else -> SettingsScreen(model, prefs, ::chooseFolder, { defaultVoice = true }, { about = true },
                                paidRequest) { paidRequest = false }
                        }
                    }
                }
            }
        }

        if (error.isNotBlank()) AlertDialog(onDismissRequest = { model.error.value = "" },
            title = { Text("Възникна проблем") }, text = { Text(error) },
            confirmButton = { TextButton(onClick = { model.error.value = "" }) { Text("Разбрах") } })
        duplicate?.let { existing ->
            AlertDialog(onDismissRequest = { model.duplicate.value = null }, title = { Text("Вече е добавена") },
                text = { Text(existing.title) }, confirmButton = {
                    TextButton(onClick = { model.open(existing); model.duplicate.value = null }) { Text("Отвори я") }
                }, dismissButton = { TextButton(onClick = { model.duplicate.value = null }) { Text("Затвори") } })
        }
        if (remove.isNotEmpty()) AlertDialog(onDismissRequest = { remove = emptySet() },
            title = { Text("Изтрий от приложението?") }, text = { Text("Оригиналният файл в телефона остава.") },
            confirmButton = { TextButton(onClick = { model.remove(remove); selection = selection - remove; remove = emptySet() }) { Text("Изтрий") } },
            dismissButton = { TextButton(onClick = { remove = emptySet() }) { Text("Отказ") } })
        sleepResume?.let { event ->
            val resumeBook = books.firstOrNull { it.id == event.bookId }
            if (resumeBook != null && !sleepTimerPrompt) AlertDialog(onDismissRequest = { sleepResume = null },
                title = { Text("Продължи слушането?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Таймерът спря „${resumeBook.title}“. Откъде да продължа?")
                        TextButton(onClick = { resumeFromTimer(event, 5) }) { Text("Върни 5 минути назад") }
                        TextButton(onClick = { resumeFromTimer(event, 10) }) { Text("Върни 10 минути назад") }
                        TextButton(onClick = { resumeFromTimer(event, 15) }) { Text("Върни 15 минути назад") }
                        TextButton(onClick = { sleepTimerPrompt = true; notifications(); model.resumeFromTimer(event, 0) }) { Text("Настрой нов таймер") }
                    }
                },
                confirmButton = { TextButton(onClick = { resumeFromTimer(event, 0) }) { Text("Продължи от същото място") } },
                dismissButton = { TextButton(onClick = { sleepResume = null }) { Text("Затвори") } })
        }
        if (sleepTimerPrompt) sleepResume?.let { event ->
            TimerSheet(playing.active && playing.bookId == event.bookId, playing.timerMs,
                onTimer = { minutes ->
                    model.player("timer", value = minutes)
                    if (minutes > 0) { sleepResume = null; sleepTimerPrompt = false }
                },
                onExtend = { model.player("extend") },
                onDismiss = { sleepTimerPrompt = false })
        }
        voiceFor?.let { current ->
            LyraTheme(prefs["theme"]) {
                VoiceSheet(model, "Глас за „${current.title}“", current.engine.ifBlank { prefs["engine"] ?: "bgmtts" },
                    current.voice.ifBlank { if (current.engine.isBlank()) prefs["voice"].orEmpty() else "" }, forBook = true,
                    onPaid = { voiceFor = null; model.selected.value = null; tab = 2; paidRequest = true },
                    onDismiss = { voiceFor = null }) { engine, voice, makeDefault ->
                    model.updateVoice(current, engine, voice)
                    if (makeDefault) model.setFields(mapOf("engine" to engine, "voice" to voice))
                    voiceFor = null
                }
            }
        }
        if (defaultVoice) VoiceSheet(model, "Глас по подразбиране", prefs["engine"] ?: "bgmtts", prefs["voice"].orEmpty(), forBook = false,
            onPaid = { defaultVoice = false; paidRequest = true }, onDismiss = { defaultVoice = false }) { engine, voice, _ ->
            model.setDefaultVoice(engine, voice)
            defaultVoice = false
        }
    }
}

/** Thin progress line with a caption for imports, previews and offline audio. */
@Composable
private fun ProgressStrip(importing: String, offline: String, cancelOffline: () -> Unit) {
    if (importing.isNotBlank()) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
        Text(importing, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (offline.isNotBlank()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(offline, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = cancelOffline, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отказ") }
    }
}

internal fun bookStatus(book: Book) = when (book.extraction) {
    "READY" -> "Готова"
    "PENDING" -> "Подготвя се…"
    "OCR_REQUIRED" -> "Нужен е OCR"
    else -> "Грешка"
}

internal fun duration(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)
}
