package bg.krasimira.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.Book
import bg.krasimira.reader.Chapter
import bg.krasimira.reader.LibraryRepository
import java.util.Locale

/** "1,0×", "1,25×": Bulgarian decimal comma, at least one decimal. */
internal fun speedLabel(speed: Float): String {
    val text = String.format(Locale.US, "%.2f", speed).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it }
    return text.replace('.', ',') + "×"
}

/** "10 ч 30 мин" or "25 мин". */
internal fun remainingLabel(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0) + 59_999) / 60_000
    return if (minutes >= 60) "${minutes / 60} ч ${minutes % 60} мин" else "$minutes мин"
}

internal fun voiceName(engine: String, voice: String): String = when (engine) {
    "bgmtts", "" -> if (voice == "man") "Глас БГ — Мъжки" else "Глас БГ — Женски"
    "edge" -> if ("Borislav" in voice) "Борислав" else "Калина"
    "piper" -> if ("coqui" in voice) "Coqui CV" else "Piper — Димитър"
    "system" -> "Системен глас"
    "azure" -> "Azure"
    "google" -> "Google Chirp 3 HD"
    "elevenlabs" -> "ElevenLabs"
    else -> "Собствен API"
}

internal fun chapters(book: Book): List<Chapter> = runCatching { LibraryRepository.chapters(book) }.getOrDefault(emptyList())

/** Index of the chapter that contains [offset], or -1 before the first one. */
internal fun chapterIndex(chapters: List<Chapter>, offset: Int) = chapters.indexOfLast { it.offset <= offset }

internal fun folderName(tree: String): String = runCatching {
    android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(tree))
        .substringAfter(':').ifBlank { "Вътрешна памет" }.let { if (it.equals("Download", true)) "Изтегляния" else it }
}.getOrDefault(tree)

/** Upper-case section caption used in lists, settings and sheets. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(Locale.forLanguageTag("bg")), modifier, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Pill chip with a 48 dp touch area and a 36 dp visual body. */
@Composable
internal fun PillChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.height(36.dp).clip(RoundedCornerShape(18.dp))
            .background(if (selected) scheme.onBackground else scheme.surface)
            .then(if (selected) Modifier else Modifier.outlined(scheme.outline, 18.dp))
            .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (selected) scheme.background else scheme.onSurface)
        }
    }
}

internal fun Modifier.outlined(color: Color, radius: Dp) = border(1.dp, color, RoundedCornerShape(radius))

/** A dark, rounded information card (problems, extraction state) used in the player and the library. */
@Composable
internal fun NoticeCard(text: String, error: Boolean = false, action: String? = null, onAction: () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surface).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
            color = if (error) scheme.error else scheme.onSurface)
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}
