package bg.krasimira.reader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.Book
import bg.krasimira.reader.FolderWatch
import bg.krasimira.reader.ReaderState
import bg.krasimira.reader.ReaderViewModel
import bg.krasimira.reader.bookStatus
import bg.krasimira.reader.ui.theme.Literata
import bg.krasimira.reader.ui.theme.Lyra
import kotlin.math.roundToInt

private val filters = listOf("" to "Всички", "LISTENING" to "Слушам", "NEW" to "Нови", "FINISHED" to "Изслушани")

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryScreen(model: ReaderViewModel, books: List<Book>, playback: ReaderState, selection: Set<String>,
                           setSelection: (Set<String>) -> Unit, onAdd: () -> Unit, onRemove: (Set<String>) -> Unit,
                           onVoice: (Book) -> Unit, onPlay: (Book) -> Unit, chooseFolder: () -> Unit) {
    val watched by model.watchedFiles.collectAsState()
    val broken by model.brokenFolders.collectAsState()
    var filter by rememberSaveable { mutableStateOf("") }
    var review by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val resume = books.filter { it.status == "LISTENING" && it.extraction == "READY" }.maxByOrNull { it.lastPlayedAt }
    val shown = books.filter { filter.isBlank() || it.status == filter }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selection.isEmpty()) {
                Text("Библиотека", Modifier.padding(start = 20.dp, end = 12.dp, top = 28.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.headlineLarge)
            } else Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { setSelection(emptySet()) }) { Icon(LyraIcons.Close, "Откажи избора") }
                Text("Избрани: ${selection.size}", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = { onRemove(selection) }) { Icon(LyraIcons.Delete, "Изтрий избраните") }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp)) {
                if (resume != null && selection.isEmpty()) item {
                    ContinueCard(resume, playback, { model.open(resume) }) { onPlay(resume) }
                    Spacer(Modifier.height(16.dp))
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((key, label) in filters) PillChip(label, filter == key) { filter = key }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (broken.isNotEmpty()) item {
                    InfoCard(LyraIcons.Folder, FolderWatch.REVOKED, "Следена папка", "Избери отново", chooseFolder, error = true)
                    TextButton(onClick = { broken.forEach(model::removeFolder) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Спри следенето") }
                    Spacer(Modifier.height(8.dp))
                }
                if (watched.isNotEmpty()) item {
                    val folder = folderName(watched.first().tree)
                    val count = watched.size
                    InfoCard(LyraIcons.Folder, "$count ${if (count == 1) "нов файл" else "нови файла"} в „$folder“", "От следената папка",
                        "Прегледай", onAction = { review = true })
                    Spacer(Modifier.height(8.dp))
                }
                if (shown.isEmpty()) item {
                    Text("Няма книги в този списък.", Modifier.padding(vertical = 24.dp), color = scheme.onSurfaceVariant)
                }
                items(shown, key = { it.id }) { book ->
                    BookRow(book, book.id in selection, selection.isNotEmpty(), playback, model, onVoice, onRemove,
                        onClick = {
                            if (selection.isEmpty()) model.open(book)
                            else setSelection(if (book.id in selection) selection - book.id else selection + book.id)
                        }, onLongClick = { setSelection(selection + book.id) })
                }
            }
        }
        if (selection.isEmpty()) ExtendedFloatingActionButton(onClick = onAdd, containerColor = scheme.tertiary, contentColor = scheme.onTertiary,
            shape = RoundedCornerShape(18.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(LyraIcons.Plus, null, Modifier.size(22.dp)) },
            text = { Text("Добави книги", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) })
    }
    if (review) WatchedSheet(watched, model::importWatched, model::skipWatched) { review = false }
}

@Composable
private fun ContinueCard(book: Book, playback: ReaderState, onOpen: () -> Unit, onPlay: () -> Unit) {
    val list = chapters(book)
    val char = if (playback.bookId == book.id) playback.charOffset else book.charOffset
    val fraction = if (book.characters > 0) (char.toFloat() / book.characters).coerceIn(0f, 1f) else 0f
    val chapter = list.getOrNull(chapterIndex(list, char))?.title
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Lyra.Indigo).clickable(onClick = onOpen).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        BookCover(book.title, book.author, book.cover, Modifier.size(84.dp, 124.dp), radius = 8.dp, titleSize = 15.sp,
            padding = 8.dp)
        Column(Modifier.weight(1f).height(124.dp)) {
            Text("ПРОДЪЛЖИ", color = Lyra.AmberLight, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
            Text(book.title, color = Color.White, fontFamily = Literata, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(chapter ?: book.author, color = Lyra.OnIndigoMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = Lyra.Amber, trackColor = Color.White.copy(alpha = .22f), drawStopIndicator = {}, gapSize = 0.dp)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${(fraction * 100).roundToInt()}% · остават ${remainingLabel((book.durationMs * (1 - fraction)).toLong())}",
                    Modifier.weight(1f), color = Lyra.OnIndigoMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.size(48.dp).clip(CircleShape).background(Lyra.Amber).clickable(onClick = onPlay), contentAlignment = Alignment.Center) {
                    Icon(LyraIcons.Play, "Продължи слушането на ${book.title}", tint = Lyra.Ink, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun InfoCard(icon: ImageVector, title: String, detail: String, action: String, onAction: () -> Unit, error: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surface).outlined(scheme.outlineVariant, 16.dp)
        .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(scheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (error) scheme.error else scheme.onSurface)
            Text(detail, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
        TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action, fontSize = 14.sp) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookRow(book: Book, checked: Boolean, selecting: Boolean, playback: ReaderState, model: ReaderViewModel,
                    onVoice: (Book) -> Unit, onRemove: (Set<String>) -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val char = if (playback.bookId == book.id) playback.charOffset else book.charOffset
    val fraction = when {
        book.status == "FINISHED" -> 1f
        book.characters > 0 -> (char.toFloat() / book.characters).coerceIn(0f, 1f)
        else -> 0f
    }
    val meta = when {
        book.extraction != "READY" -> bookStatus(book)
        book.status == "NEW" -> "${book.format} · Нова"
        book.status == "FINISHED" -> "${book.format} · Изслушана"
        else -> "${book.format} · ${(fraction * 100).roundToInt()}%"
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (checked) scheme.primaryContainer else Color.Transparent)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (selecting) Checkbox(checked, null, Modifier.padding(start = 4.dp))
        BookCover(book.title, book.author, book.cover, Modifier.size(48.dp, 70.dp), titleSize = 9.sp, authorSize = 7.sp, padding = 5.dp)
        Column(Modifier.weight(1f)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (book.author.isNotBlank()) Text(book.author, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.width(64.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = scheme.primary, trackColor = scheme.outlineVariant, drawStopIndicator = {}, gapSize = 0.dp)
                Text(meta, style = MaterialTheme.typography.labelMedium,
                    color = if (book.extraction == "ERROR") scheme.error else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!selecting) Box {
            IconButton(onClick = { menu = true }) { Icon(LyraIcons.More, "Още действия за ${book.title}", tint = scheme.onSurfaceVariant) }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Двигател и глас") }, onClick = { menu = false; onVoice(book) })
                DropdownMenuItem(text = { Text(if (book.status == "FINISHED") "Върни в библиотеката" else "Маркирай като изслушана") },
                    onClick = { menu = false; model.mark(book, book.status != "FINISHED") })
                DropdownMenuItem(text = { Text("Изтрий от приложението") }, onClick = { menu = false; onRemove(setOf(book.id)) })
            }
        }
    }
}
