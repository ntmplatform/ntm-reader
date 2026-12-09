package bg.krasimira.reader

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import bg.krasimira.reader.ui.AppLogo
import bg.krasimira.reader.ui.theme.LyraTheme
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class ShareItem(val name: String, val bookId: String? = null, val duplicate: Boolean = false, val error: String = "")

internal sealed interface ShareState {
    data class Working(val text: String, val download: Boolean = false) : ShareState
    data class Done(val items: List<ShareItem>, val lowSpace: Boolean = false) : ShareState
    data class Message(val text: String, val chitankaBook: Int? = null) : ShareState
}

/** Keeps the copy running in the application scope so a rotation or a closed sheet does not lose a half-copied file. */
internal class ShareViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KrasimiraApp
    val state = MutableStateFlow<ShareState>(ShareState.Working("Подготовка…"))
    private var started = false

    fun start(incoming: Incoming) {
        if (started) return
        started = true
        when (incoming) {
            is Incoming.TooMany -> state.value = ShareState.Message(
                "Получени са ${incoming.count} файла. Изберете от 1 до ${Incoming.LIMIT} файла. Нито един файл не е добавен.")
            is Incoming.Unsupported -> state.value = ShareState.Message(incoming.message)
            is Incoming.Link -> state.value = ShareState.Message(
                if (incoming.chitankaBook != null) "Получен е линк към книга от Читанка." else Incoming.LINK_MESSAGE, incoming.chitankaBook)
            is Incoming.Files -> app.scope.launch {
                val items = mutableListOf<ShareItem>()
                for ((index, uri) in incoming.uris.withIndex()) {
                    try {
                        val result = app.incoming.import(Uri.parse(uri)) { done, total ->
                            val percent = if (total > 0) " • ${done * 100 / total}%" else ""
                            state.value = ShareState.Working("Копиране на файл ${index + 1} от ${incoming.uris.size}$percent")
                        }
                        items += ShareItem(result.book.title, result.book.id, result.duplicate)
                    } catch (e: CancellationException) { throw e }
                    catch (e: SecurityException) { items += ShareItem("Файл ${index + 1}", error = "Нямаме разрешение да прочетем файла. Споделете го отново.") }
                    catch (e: Exception) { items += ShareItem("Файл ${index + 1}", error = e.message ?: "Файлът не беше добавен.") }
                }
                state.value = ShareState.Done(items, app.incoming.lowSpace())
            }
        }
    }

    fun chitanka(book: Int) = app.scope.launch {
        val urn = "urn:x-chitanka:book:$book"
        app.library.dao.byUrn(urn)?.let { state.value = ShareState.Done(listOf(ShareItem(it.title, it.id, true))); return@launch }
        state.value = ShareState.Working("Изтегляне от Читанка…", true)
        try {
            val format = app.settings.all()["format"].orEmpty()
            val id = CatalogQueue.add(app, CatalogQueue.Source(Incoming.chitankaFile(book, format), urn, "", "", ""))
            val work = WorkManager.getInstance(app)
            val done = work.getWorkInfoByIdFlow(id).filterNotNull().first { info ->
                if (info.progress.getString("reason") != null)
                    state.value = ShareState.Working(info.progress.getString("reason") + " Изтеглянето ще продължи автоматично.", true)
                info.state.isFinished || info.outputData.getString("challenge") != null
            }
            val bookId = done.outputData.getString("book")
            state.value = when {
                done.state == WorkInfo.State.SUCCEEDED && bookId != null -> {
                    val added = app.library.dao.get(bookId)
                    ShareState.Done(listOf(ShareItem(added?.title ?: "Книга", bookId, done.outputData.getBoolean("duplicate", false))))
                }
                done.outputData.getString("challenge") != null ->
                    ShareState.Message("Читанка изисква потвърждение. Отворете раздела „Читанка“ в приложението, потвърдете проверката и опитайте отново.")
                done.state == WorkInfo.State.CANCELLED -> ShareState.Message("Изтеглянето е отказано.")
                else -> ShareState.Message(done.outputData.getString("reason") ?: "Книгата не може да се изтегли.")
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { state.value = ShareState.Message(e.message ?: "Книгата не може да се изтегли.") }
    }
}

/** Lightweight entry point for "Сподели с NTM Reader" and "Отвори с NTM Reader". */
class ImportActivity : ComponentActivity() {
    private val share: ShareViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        share.start(read(intent))
        setContent {
            val prefs by application.app.settings.values.collectAsState(emptyMap())
            LyraTheme(prefs["theme"]) { ShareSheet() }
        }
    }

    private fun read(intent: Intent?): Incoming {
        if (intent == null) return Incoming.Unsupported("Няма файл за добавяне.")
        val streams = buildList {
            if (intent.action == Intent.ACTION_SEND)
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
            if (intent.action == Intent.ACTION_SEND_MULTIPLE)
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::addAll)
            if (isEmpty() && intent.action != Intent.ACTION_VIEW) intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
            }
        }.map(Uri::toString)
        return Incoming.parse(intent.action, streams, intent.data?.toString(), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
    }

    private fun openMain(book: String?, play: Boolean) {
        val main = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (book != null) main.putExtra(MainActivity.EXTRA_BOOK, book).putExtra(MainActivity.EXTRA_PLAY, play)
        startActivity(main)
        finish()
    }

    @Composable
    private fun ShareSheet() {
        val state by share.state.collectAsState()
        val books by application.app.library.books.collectAsState(emptyList())
        when (val current = state) {
            is ShareState.Working -> AlertDialog(icon = { AppLogo(56.dp) }, onDismissRequest = {}, title = { Text(APP_TITLE) },
                text = { Column { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(current.text, Modifier.padding(top = 12.dp)) } },
                confirmButton = { if (current.download) TextButton(onClick = ::finish) { Text("Скрий") } })
            is ShareState.Message -> AlertDialog(icon = { AppLogo(56.dp) }, onDismissRequest = ::finish, title = { Text(APP_TITLE) },
                text = { Text(current.text) },
                confirmButton = {
                    val book = current.chitankaBook
                    if (book != null) TextButton(onClick = { share.chitanka(book) }) { Text("Свали от Читанка") }
                    else TextButton(onClick = ::finish) { Text("Разбрах") }
                },
                dismissButton = { if (current.chitankaBook != null) TextButton(onClick = ::finish) { Text("Отказ") } })
            is ShareState.Done -> {
                val added = current.items.filter { it.bookId != null }
                val single = current.items.singleOrNull()
                val title = when {
                    single?.duplicate == true -> "Вече е в библиотеката"
                    single?.bookId != null -> "Добавено: ${single.name}"
                    added.isEmpty() -> "Нищо не е добавено"
                    else -> "Добавени книги: ${added.size} от ${current.items.size}"
                }
                AlertDialog(icon = { AppLogo(56.dp) }, onDismissRequest = ::finish, title = { Text(title) },
                    text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (item in current.items) {
                            val book = books.firstOrNull { it.id == item.bookId }
                            when {
                                item.error.isNotBlank() -> Text("${item.name}: ${item.error}", color = MaterialTheme.colorScheme.error)
                                book != null -> {
                                    Text(if (item.duplicate) "${book.title} — вече е в библиотеката" else "${book.title} • ${book.format}")
                                    Text(bookStatus(book) + book.problem.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (book.extraction == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                else -> Text(item.name)
                            }
                        }
                        if (current.lowSpace) Text("Свободното място в телефона е малко.", color = MaterialTheme.colorScheme.error)
                    } },
                    confirmButton = {
                        val first = added.firstOrNull()
                        if (first != null) TextButton(onClick = { openMain(first.bookId, single?.duplicate != true) }) {
                            Text(if (single?.duplicate == true) "Отвори" else "Слушай сега")
                        } else TextButton(onClick = ::finish) { Text("Разбрах") }
                    },
                    dismissButton = { if (added.isNotEmpty()) TextButton(onClick = { openMain(null, false) }) { Text("Към библиотеката") } })
            }
        }
    }
}
