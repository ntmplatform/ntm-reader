package bg.krasimira.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bg.krasimira.reader.Chapter
import bg.krasimira.reader.Incoming
import bg.krasimira.reader.SeenFile
import bg.krasimira.reader.ui.theme.Lyra
import java.util.Locale

/** Modal bottom sheet with the 28 dp top corners and a Literata title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { Box(Modifier.padding(top = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Lyra.Handle)) }) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text(title, Modifier.padding(top = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmall)
            content()
        }
    }
}

private val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeedSheet(speed: Float, onSpeed: (Float) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableFloatStateOf(speed) }
    LyraSheet("Скорост · ${speedLabel(value)}", onDismiss) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in speeds) PillChip(speedLabel(option), kotlin.math.abs(option - value) < .01f) { value = option; onSpeed(option) }
        }
        Slider(value, { value = it }, onValueChangeFinished = { onSpeed(value) }, valueRange = .75f..2f, steps = 9,
            modifier = Modifier.padding(top = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimerSheet(active: Boolean, timerMs: Long, onTimer: (Long) -> Unit, onExtend: () -> Unit, onDismiss: () -> Unit) {
    LyraSheet(if (timerMs > 0) "Таймер · ${remainingLabel(timerMs)}" else "Таймер", onDismiss) {
        if (!active) Text("Пуснете книгата, за да включите таймер.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (minutes in listOf(5, 10, 15, 30, 45, 60)) PillChip("$minutes мин", false) {
                if (active) { onTimer(minutes.toLong()); onDismiss() }
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (timerMs > 0) OutlinedButton(onClick = onExtend, modifier = Modifier.heightIn(min = 48.dp)) { Text("+5 мин") }
            if (timerMs > 0) TextButton(onClick = { onTimer(0); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Изключи") }
        }
    }
}

@Composable
internal fun ChaptersSheet(chapters: List<Chapter>, current: Int, onChapter: (Chapter) -> Unit, onDismiss: () -> Unit) {
    LyraSheet("Глави", onDismiss) {
        if (chapters.isEmpty()) Text("В книгата няма означени глави.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        val list = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
        LazyColumn(Modifier.heightIn(max = 480.dp), state = list) {
            itemsIndexed(chapters) { index, chapter ->
                val selected = index == current
                Text(chapter.title, Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .clickable { onChapter(chapter) }.padding(horizontal = 12.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** The files offered by the watched folder: tick, add or skip. */
@Composable
internal fun WatchedSheet(files: List<SeenFile>, onAdd: (Set<String>) -> Unit, onSkip: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember(files) { mutableStateOf(files.take(Incoming.LIMIT).map { it.uri }.toSet()) }
    LyraSheet("Нови файлове (${files.size})", onDismiss) {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(files, key = { _, file -> file.uri }) { _, file ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable {
                    chosen = if (file.uri in chosen) chosen - file.uri else chosen + file.uri
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(file.uri in chosen, null, Modifier.padding(horizontal = 12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(if (file.size < 1_000_000) "${(file.size + 999) / 1000} KB" else "${"%.1f".format(Locale.US, file.size / 1_000_000.0)} MB",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (chosen.size > Incoming.LIMIT) Text("Изберете до ${Incoming.LIMIT} файла наведнъж.", color = MaterialTheme.colorScheme.error)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onAdd(chosen); onDismiss() }, enabled = chosen.size in 1..Incoming.LIMIT,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Добави избраните") }
            TextButton(onClick = { onSkip(chosen.ifEmpty { files.map { it.uri }.toSet() }); onDismiss() },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Пропусни") }
        }
    }
}
