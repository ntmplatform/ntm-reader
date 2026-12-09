package bg.krasimira.reader.ui

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import bg.krasimira.reader.ReaderViewModel
import bg.krasimira.reader.ui.theme.Lyra
import kotlinx.coroutines.CancellationException

private data class VoiceOption(val engine: String, val voice: String, val name: String, val detail: String)

/**
 * Voice picker for one book or, with [forBook] false, for the default voice.
 * [onDone] receives the engine, the voice and whether it should also become the default.
 */
@Composable
internal fun VoiceSheet(model: ReaderViewModel, title: String, engine: String, voice: String, forBook: Boolean,
                        onPaid: () -> Unit, onDismiss: () -> Unit, onDone: (String, String, Boolean) -> Unit) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(engine.ifBlank { "bgmtts" } to voice) }
    var makeDefault by remember { mutableStateOf(!forBook) }
    var local by remember { mutableStateOf(emptyList<VoiceOption>()) }
    var online by remember { mutableStateOf(emptyList<VoiceOption>()) }
    var systemMissing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        suspend fun load(id: String) = try { model.voices(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        val piper = model.app.speech.piper
        local = load("bgmtts").map { VoiceOption("bgmtts", it.id, voiceName("bgmtts", it.id), if (it.id == "woman") "Препоръчан · вграден" else "Вграден") } +
            load("piper").map { VoiceOption("piper", it.id, voiceName("piper", it.id), if (piper.installed(it.id)) "Изтеглен · без интернет" else "Изисква еднократно изтегляне") }
        val paid = buildList {
            for (id in listOf("azure", "google", "elevenlabs", "custom")) {
                val keyed = model.savedSecret(id).isNotBlank() && (id != "custom" || model.prefs.value["customUrl"].orEmpty().isNotBlank())
                if (keyed) addAll(load(id).map { VoiceOption(id, it.id, it.name, model.app.speech.options[id].orEmpty()) })
            }
        }
        val system = load("system")
        systemMissing = system.isEmpty()
        online = load("edge").map { VoiceOption("edge", it.id, voiceName("edge", it.id), if ("Borislav" in it.id) "Microsoft · мъжки" else "Microsoft · женски") } +
            system.map { VoiceOption("system", it.id, "Системен глас", if ("онлайн" in it.name || "network" in it.id) "Google · онлайн" else "Google · от телефона, без интернет") } + paid
        if (selected.second.isBlank()) (local + online).firstOrNull { it.engine == selected.first }?.let { selected = it.engine to it.voice }
    }

    LyraSheet(title, onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text("Натиснете ▶, за да чуете пример", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SectionLabel("В телефона · без интернет", Modifier.padding(top = 16.dp, bottom = 4.dp))
            if (local.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            for (option in local) VoiceRow(option, selected == option.engine to option.voice, { selected = option.engine to option.voice }) {
                model.preview(option.engine, option.voice)
            }
            SectionLabel("Онлайн · безплатно", Modifier.padding(top = 14.dp, bottom = 4.dp))
            for (option in online) VoiceRow(option, selected == option.engine to option.voice, { selected = option.engine to option.voice }) {
                model.preview(option.engine, option.voice)
            }
            if (systemMissing) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable {
                runCatching { context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
            }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Системен глас", style = MaterialTheme.typography.titleSmall)
                    Text("Няма български глас — докоснете, за да го инсталирате", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val dashed = MaterialTheme.colorScheme.outline
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).drawBehind {
                drawRoundRect(dashed, cornerRadius = CornerRadius(14.dp.toPx()),
                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
            }.clickable(onClick = onPaid).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Платени гласове с ваш ключ", style = MaterialTheme.typography.bodyMedium)
                    Text("Azure · Google Chirp 3 HD · ElevenLabs · Собствен API", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(LyraIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        if (forBook) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { makeDefault = !makeDefault },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(makeDefault, null)
            Text("Използвай за всички нови книги", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
        }
        Button(onClick = {
            if (selected.first == "piper" && !model.app.speech.piper.installed(selected.second)) confirm = true
            else onDone(selected.first, selected.second, makeDefault)
        }, enabled = selected.second.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp)) {
            Text("Готово", style = MaterialTheme.typography.titleMedium)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Изтегляне на офлайн глас") },
        text = { Text("Моделът и данните са около 70 MB. След изтеглянето гласът работи без интернет.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            model.installVoice(selected.second)
            onDone(selected.first, selected.second, makeDefault)
        }) { Text("Изтегли") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отказ") } })
}

@Composable
private fun VoiceRow(option: VoiceOption, selected: Boolean, onSelect: () -> Unit, onPreview: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(14.dp))
        .background(if (selected) scheme.primaryContainer else Lyra.Indigo.copy(alpha = 0f))
        .clickable(role = Role.RadioButton, onClick = onSelect).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, null, Modifier.padding(horizontal = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(option.name, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            Text(option.detail, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
        IconButton(onClick = onPreview) {
            Icon(LyraIcons.Play, "Чуй пример: ${option.name}", tint = scheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}
