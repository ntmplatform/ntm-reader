package bg.krasimira.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.Book
import bg.krasimira.reader.BulgarianText
import bg.krasimira.reader.ReaderState
import bg.krasimira.reader.ReaderViewModel
import bg.krasimira.reader.duration
import bg.krasimira.reader.ui.theme.LocalDark
import bg.krasimira.reader.ui.theme.Literata
import bg.krasimira.reader.ui.theme.Lyra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val sizes = listOf(17, 19, 22)

/** The book text with the sentence being read highlighted; tapping a sentence continues from there. */
@Composable
internal fun ReadAlongScreen(model: ReaderViewModel, book: Book, playback: ReaderState, size: Int, onSize: (Int) -> Unit,
                             onBack: () -> Unit, onPlay: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDark.current
    val same = playback.bookId == book.id
    val current = if (same) playback else ReaderState()
    var fullText by remember(book.id) { mutableStateOf("") }
    LaunchedEffect(book.id, book.extraction, current.text.length) {
        fullText = current.text.ifBlank {
            withContext(Dispatchers.IO) { runCatching { model.app.library.textFile(book.id).readText() }.getOrDefault("") }
        }
    }
    val lines = remember(fullText) { BulgarianText.sentences(fullText) }
    val char = if (same) current.charOffset else book.charOffset
    val highlight = if (lines.isEmpty()) 0 else BulgarianText.locate(lines, char)
    val list = rememberLazyListState()
    LaunchedEffect(highlight, lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem((highlight - 1).coerceAtLeast(0)) }
    val chapterList = remember(book.chapters) { chapters(book) }
    val chapter = chapterList.getOrNull(chapterIndex(chapterList, char))?.title

    Column(Modifier.fillMaxSize().background(if (dark) scheme.background else scheme.surface).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onBack) { Icon(LyraIcons.Back, "Обратно към плейъра") }
            Column(Modifier.weight(1f)) {
                Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (chapter != null) Text(chapter, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "Размер на текста" }
                .clickable(role = Role.Button) { onSize(sizes[(sizes.indexOf(size) + 1) % sizes.size]) },
                contentAlignment = Alignment.Center) {
                Text("Аа", fontFamily = Literata, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(lines, key = { _, span -> span.start }) { index, span ->
                val active = index == highlight
                Text(span.text, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (active) (if (dark) Lyra.HighlightDark else Lyra.Highlight) else Color.Transparent)
                    .clickable {
                        if (current.active) model.player("jump", value = span.start.toLong())
                        else model.player("open", book.id, span.start.toLong().coerceAtLeast(1))
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                    fontFamily = Literata, fontSize = size.sp, lineHeight = 1.6.em,
                    color = when { active -> scheme.onSurface; index < highlight -> Lyra.Read; else -> scheme.onSurface })
            }
        }
        Text("Докоснете изречение, за да слушате оттам", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).clip(RoundedCornerShape(20.dp)).background(if (dark) Lyra.NightSurface else Lyra.Night).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { model.player("skip", value = -10000) }, enabled = current.active) {
                Icon(LyraIcons.Replay, "Назад 10 секунди", Modifier.size(26.dp), tint = if (current.active) Color.White else Lyra.NightVariant)
            }
            Box(Modifier.size(56.dp).clip(CircleShape).background(Lyra.Amber).clickable(enabled = !current.pending, role = Role.Button) {
                if (!current.active) onPlay() else model.player(if (current.playing) "pause" else "play")
            }, contentAlignment = Alignment.Center) {
                if (current.pending) CircularProgressIndicator(Modifier.size(26.dp).semantics { contentDescription = "Подготвя се" }, color = Lyra.Night, strokeWidth = 3.dp)
                else Icon(if (current.active && current.playing) LyraIcons.Pause else LyraIcons.Play,
                    if (current.active && current.playing) "Пауза" else "Пусни", Modifier.size(22.dp), tint = Lyra.Night)
            }
            IconButton(onClick = { model.player("skip", value = 10000) }, enabled = current.active) {
                Icon(LyraIcons.Forward, "Напред 10 секунди", Modifier.size(26.dp), tint = if (current.active) Color.White else Lyra.NightVariant)
            }
            Column(Modifier.weight(1f).padding(end = 8.dp), horizontalAlignment = Alignment.End) {
                val position = if (current.active) current.position else book.durationMs * book.charOffset / book.characters.coerceAtLeast(1)
                Text(duration(position), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text("${speedLabel(if (current.active) current.speed else book.speed)} · ${voiceName(book.engine, book.voice).substringBefore(" —")}",
                    fontSize = 11.sp, color = Lyra.NightMuted, maxLines = 1)
            }
        }
    }
}
