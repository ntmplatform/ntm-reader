package bg.krasimira.reader.ui

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.Book
import bg.krasimira.reader.ReaderState
import bg.krasimira.reader.ReaderViewModel
import bg.krasimira.reader.bookStatus
import bg.krasimira.reader.duration
import bg.krasimira.reader.ui.theme.Literata
import bg.krasimira.reader.ui.theme.Lyra

/** Full-screen player; always drawn in the dark scheme by the caller. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerScreen(model: ReaderViewModel, book: Book, playback: ReaderState, onClose: () -> Unit, onPlay: () -> Unit,
                          onRemove: () -> Unit, onVoice: () -> Unit, onText: () -> Unit) {
    val context = LocalContext.current
    val same = playback.bookId == book.id
    val current = if (same) playback else ReaderState()
    val list = remember(book.chapters) { chapters(book) }
    val char = if (same) current.charOffset else book.charOffset
    val index = chapterIndex(list, char)
    val chapter = list.getOrNull(index)?.title
    var menu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf("") }
    var dragging by remember { mutableStateOf(false) }
    var slider by remember { mutableFloatStateOf(0f) }
    val ready = book.extraction == "READY"
    val length = (if (current.duration > 0) current.duration else book.durationMs).coerceAtLeast(1)
    val position = if (same && current.active) current.position else book.durationMs * book.charOffset / book.characters.coerceAtLeast(1)
    val speed = if (same && current.active) current.speed else book.speed
    fun jump(offset: Int) = if (current.active) model.player("jump", value = offset.toLong()) else model.player("open", book.id, offset.toLong())

    Column(Modifier.fillMaxSize().background(Lyra.Night).systemBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(LyraIcons.ChevronDown, "Затвори плейъра", Modifier.size(26.dp), tint = Color.White) }
            Text(chapter.orEmpty(), Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 13.sp, color = Lyra.NightMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box {
                IconButton(onClick = { menu = true }) { Icon(LyraIcons.More, "Още действия", tint = Color.White) }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    if (ready) DropdownMenuItem(text = { Text("Офлайн звук") }, onClick = { menu = false; model.offline(book) })
                    DropdownMenuItem(text = { Text(if (book.status == "FINISHED") "Върни в библиотеката" else "Маркирай като изслушана") },
                        onClick = { menu = false; model.mark(book, book.status != "FINISHED") })
                    if (current.active) DropdownMenuItem(text = { Text("Спри") }, onClick = { menu = false; model.player("stop") })
                    DropdownMenuItem(text = { Text("Изтрий") }, onClick = { menu = false; onRemove() })
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) {
                BookCover(book.title, book.author, book.cover, Modifier.size(236.dp, 336.dp).shadow(24.dp, RoundedCornerShape(14.dp)),
                    radius = 14.dp, titleSize = 36.sp, authorSize = 14.sp, padding = 24.dp)
            }
            Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 24.dp)) {
                Text(book.title, fontFamily = Literata, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(listOf(book.author, chapter.orEmpty()).filter(String::isNotBlank).joinToString(" · "), Modifier.padding(top = 4.dp),
                    fontSize = 15.sp, color = Lyra.NightMuted)
            }
            if (ready) {
                Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 12.dp)) {
                    Slider(value = if (dragging) slider else (position.toFloat() / length).coerceIn(0f, 1f),
                        onValueChange = { dragging = true; slider = it }, onValueChangeFinished = {
                            if (current.active) model.player("seek", value = (slider * length).toLong())
                            dragging = false
                        }, enabled = current.active, modifier = Modifier.semantics { contentDescription = "Позиция в книгата" },
                        thumb = { Box(Modifier.size(16.dp).clip(CircleShape).background(if (current.active) Lyra.Amber else Lyra.NightMuted)) },
                        track = { state ->
                            val span = (state.valueRange.endInclusive - state.valueRange.start).takeIf { it > 0f } ?: 1f
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Lyra.NightVariant)) {
                                Box(Modifier.fillMaxWidth(((state.value - state.valueRange.start) / span).coerceIn(0f, 1f)).height(4.dp)
                                    .background(if (current.active) Lyra.Amber else Lyra.NightMuted))
                            }
                        })
                    Row(Modifier.fillMaxWidth()) {
                        Text(duration(position), Modifier.weight(1f), fontSize = 12.sp, color = Lyra.NightMuted)
                        Text("−" + duration(length - position), fontSize = 12.sp, color = Lyra.NightMuted)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    val previous = list.getOrNull(index - 1)
                    val next = list.getOrNull(index + 1)
                    RoundIcon(LyraIcons.PreviousChapter, "Предишна глава", 48.dp, 24.dp, previous != null) { previous?.let { jump(it.offset) } }
                    SkipButton(LyraIcons.Replay, "Назад 10 секунди", current.active) { model.player("skip", value = -10000) }
                    Box(Modifier.size(80.dp).clip(CircleShape).background(Lyra.Amber)
                        .clickable(enabled = !current.pending, role = Role.Button) {
                            if (!current.active) onPlay() else model.player(if (current.playing) "pause" else "play")
                        }, contentAlignment = Alignment.Center) {
                        if (current.pending) CircularProgressIndicator(Modifier.size(36.dp).semantics { contentDescription = "Подготвя се" }, color = Lyra.Night, strokeWidth = 3.dp)
                        else Icon(if (current.active && current.playing) LyraIcons.Pause else LyraIcons.Play,
                            if (current.active && current.playing) "Пауза" else "Пусни", tint = Lyra.Night, modifier = Modifier.size(30.dp))
                    }
                    SkipButton(LyraIcons.Forward, "Напред 10 секунди", current.active) { model.player("skip", value = 10000) }
                    RoundIcon(LyraIcons.NextChapter, "Следваща глава", 48.dp, 24.dp, next != null) { next?.let { jump(it.offset) } }
                }
            }
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!ready && book.extraction != "ERROR" && book.extraction != "OCR_REQUIRED") NoticeCard(bookStatus(book))
                if (book.problem.isNotBlank()) NoticeCard(book.problem, error = true)
                if (current.issue.isNotBlank()) NoticeCard(current.issue, error = true,
                    action = if (current.issue.contains("езиковите данни", true)) "Инсталирай" else null) {
                    runCatching { context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                }
                if (book.extraction == "OCR_REQUIRED") NoticeCard("За книгата е нужен OCR.", action = "Изтегли (около 6 MB)") { model.installOcr() }
                if (book.extraction == "ERROR") NoticeCard("Книгата не можа да се подготви.", error = true, action = "Опитай отново") {
                    model.app.library.queueExtraction(book.id)
                }
            }
        }
        if (ready) Row(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(20.dp)).background(Lyra.NightSurface)
            .padding(horizontal = 4.dp, vertical = 8.dp)) {
            ToolButton(null, speedLabel(speed), "Скорост", false) { sheet = "speed" }
            ToolButton(LyraIcons.Moon, null, if (current.timerMs > 0) remainingLabel(current.timerMs) else "Таймер", current.timerMs > 0) { sheet = "timer" }
            ToolButton(LyraIcons.Chapters, null, "Глави", false) { sheet = "chapters" }
            ToolButton(LyraIcons.Voice, null, "Глас", false, onVoice)
            ToolButton(LyraIcons.Text, null, "Текст", false, onText)
        }
    }
    when (sheet) {
        "speed" -> SpeedSheet(speed, { value ->
            if (current.active) model.player("speed", speed = value) else model.setSpeed(book, value)
        }) { sheet = "" }
        "timer" -> TimerSheet(current.active, current.timerMs, { model.player("timer", value = it) }, { model.player("extend") }) { sheet = "" }
        "chapters" -> ChaptersSheet(list, index, { jump(it.offset); sheet = "" }) { sheet = "" }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, size: Dp, iconSize: Dp, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(iconSize), tint = if (enabled) Color.White else Lyra.NightVariant)
    }
}

@Composable
private fun SkipButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        val tint = if (enabled) Color.White else Lyra.NightVariant
        Icon(icon, label, Modifier.size(34.dp), tint = tint)
        Text("10", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = tint, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun RowScope.ToolButton(icon: ImageVector?, value: String?, label: String, accent: Boolean, onClick: () -> Unit) {
    Column(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = if (accent) Lyra.AmberLight else Color.White)
        if (value != null) Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(label, fontSize = 11.sp, color = if (accent) Lyra.AmberLight else Lyra.NightMuted, maxLines = 1)
    }
}
