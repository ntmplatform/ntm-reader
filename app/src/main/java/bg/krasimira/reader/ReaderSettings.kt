package bg.krasimira.reader

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bg.krasimira.reader.ui.AppLogo
import bg.krasimira.reader.ui.LyraIcons
import bg.krasimira.reader.ui.LyraSheet
import bg.krasimira.reader.ui.SectionLabel
import bg.krasimira.reader.ui.folderName
import bg.krasimira.reader.ui.speedLabel
import bg.krasimira.reader.ui.theme.Lyra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal const val DEVELOPER_WEBSITE_URL = "https://ntmplatform.com/"
internal const val PRIVACY_URL = "https://ntmplatform.com/bg/ntm-reader/poveritelnost/"

/** Grouped settings; each row opens a sheet or dialog with the existing controls. */
@Composable
internal fun SettingsScreen(model: ReaderViewModel, prefs: Map<String, String>, chooseFolder: () -> Unit, onVoice: () -> Unit,
                            onAbout: () -> Unit, paidRequest: Boolean, onPaidShown: () -> Unit) {
    var open by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("") }
    var ocrReady by remember { mutableStateOf(false) }
    var keys by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    LaunchedEffect(paidRequest) { if (paidRequest) { open = "paid"; onPaidShown() } }
    LaunchedEffect(open, provider) {
        ocrReady = withContext(Dispatchers.IO) { AndroidExtraction(model.app).ocrInstalled() }
        keys = listOf("azure", "google", "elevenlabs", "custom").count { model.savedSecret(it).isNotBlank() }
    }
    val trees = model.app.watcher.trees(prefs)
    val catalogs = Opds.catalogs(prefs)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Настройки", Modifier.padding(start = 4.dp, top = 28.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineLarge)
        SettingsGroup("Слушане") {
            SettingsRow("Глас по подразбиране", bg.krasimira.reader.ui.voiceName(prefs["engine"].orEmpty(), prefs["voice"].orEmpty())
                .substringBefore(" —"), first = true, onClick = onVoice)
            SettingsRow("Скорост и паузи", "${speedLabel(prefs["speed"]?.toFloatOrNull() ?: 1f)} · ${prefs["pauseMs"] ?: "600"} ms") { open = "reading" }
            SettingsRow("Речник за произношение", "") { open = "dictionary" }
        }
        SettingsGroup("Библиотека") {
            SettingsRow("Следени папки", trees.firstOrNull()?.let(::folderName) ?: "Изкл.", first = true) { open = "folders" }
            SettingsRow("Офлайн звук", "${prefs["cacheMb"] ?: "1024"} MB") { open = "cache" }
            SettingsRow("Сканирани книги (OCR)", if (ocrReady) "Изтеглено" else "Не е изтеглено") { open = "ocr" }
        }
        SettingsGroup("Онлайн") {
            SettingsRow("Каталози", if (catalogs.size == 1) Opds.catalogName(prefs, catalogs[0]) else "${catalogs.size}", first = true) { open = "catalog" }
            SettingsRow("Платени гласове и ключове", if (keys == 0) "Изкл." else "$keys") { open = "paid" }
        }
        SettingsGroup("Общи") {
            SettingsRow("Тема", when (prefs["theme"]) { "light" -> "Светла"; "dark" -> "Тъмна"; else -> "Системна" }, first = true) { open = "theme" }
            SettingsRow("За NTM Reader и поверителност", "", onClick = onAbout)
        }
    }

    when (open) {
        "reading" -> LyraSheet("Скорост и паузи", { open = "" }) {
            SettingSlider("Скорост по подразбиране", prefs["speed"]?.toFloatOrNull() ?: 1f, .75f..2f, 9,
                { speedLabel(it) }) { model.set("speed", it.toString()) }
            SettingSlider("Пауза между абзаци", prefs["pauseMs"]?.toFloatOrNull() ?: 600f, 0f..2000f, 19,
                { "${it.roundToInt()} ms" }) { model.set("pauseMs", it.roundToInt().toString()) }
        }
        "cache" -> LyraSheet("Офлайн звук", { open = "" }) {
            Text("Звукът се пази в телефона, за да не се синтезира отново. Офлайн звук за цяла книга се подготвя от менюто в плейъра.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SettingSlider("Размер на кеша", prefs["cacheMb"]?.toFloatOrNull() ?: 1024f, 128f..4096f, 30,
                { "${it.roundToInt()} MB" }) { model.set("cacheMb", it.roundToInt().toString()) }
            SettingSlider("Подготвени откъси напред", prefs["prefetch"]?.toFloatOrNull() ?: 5f, 5f..15f, 9,
                { it.roundToInt().toString() }) { model.set("prefetch", it.roundToInt().toString()) }
        }
        "folders" -> LyraSheet("Следени папки", { open = "" }) {
            Text("Приложението само предлага новите файлове. Копира ги в библиотеката едва след вашия избор.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
                Text(FolderWatch.ANDROID_11_HINT, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (tree in trees) Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(folderName(tree), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { model.removeFolder(tree) }) { Text("Премахни") }
            }
            if (trees.size < FolderWatch.MAX_FOLDERS) OutlinedButton(onClick = chooseFolder, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) {
                Text(if (trees.isEmpty()) "Избери папка" else "Добави още папка")
            }
            if (trees.isNotEmpty()) {
                SwitchRow("Проверявай и подпапките (едно ниво)", prefs["watchSubfolders"] == "1") { model.set("watchSubfolders", if (it) "1" else "0") }
                SwitchRow("Известие за нови книги", prefs["watchNotify"] != "0") { model.set("watchNotify", if (it) "1" else "0") }
                TextButton(onClick = { model.scanFolders(true) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Провери сега") }
            }
            SettingSlider("Максимален размер на файл", prefs["maxImportMb"]?.toFloatOrNull() ?: 500f, 50f..2000f, 38,
                { "${it.roundToInt()} MB" }) { model.set("maxImportMb", it.roundToInt().toString()) }
        }
        "paid" -> LyraSheet("Платени гласове и ключове", { open = "" }) {
            Text("Ключовете се пазят шифровани в телефона. При синтез текстът се изпраща на избрания доставчик.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(top = 12.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.background)) {
                listOf("azure" to "Azure", "google" to "Google Chirp 3 HD", "elevenlabs" to "ElevenLabs", "custom" to "Собствен API")
                    .forEachIndexed { i, (id, name) -> SettingsRow(name, "", first = i == 0) { provider = id } }
                SettingsRow("Инсталирай данни за системен глас", "") {
                    runCatching { context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                        .onFailure { model.error.value = "Отворете системните настройки за преобразуване на текст в говор." }
                }
            }
        }
        "dictionary" -> {
            var value by remember { mutableStateOf(prefs["dictionary"].orEmpty()) }
            AlertDialog(onDismissRequest = { open = "" }, title = { Text("Речник за произношение") },
                text = { Column {
                    Text("По една замяна на ред, например БАН=Българска академия на науките.")
                    Text("За „Глас БГ“ използвайте + пред ударената гласна, например муз+ика. [жена] и [мъж] сменят гласа.")
                    OutlinedTextField(value, { value = it }, label = { Text("Замени") }, minLines = 4, maxLines = 8)
                } }, confirmButton = { TextButton(onClick = { model.set("dictionary", value); open = "" }) { Text("Запази") } },
                dismissButton = { TextButton(onClick = { open = "" }) { Text("Отказ") } })
        }
        "catalog" -> CatalogsSheet(model, prefs) { open = "" }
        "ocr" -> AlertDialog(onDismissRequest = { open = "" }, title = { Text("Езикови данни за OCR") },
            text = { Text(if (ocrReady) "Българският и английският са готови за офлайн разпознаване." else
                "За сканирани PDF, CBZ и CBR се изтеглят около 6 MB с данни за български и английски.") },
            confirmButton = { TextButton(onClick = { if (!ocrReady) model.installOcr(); open = "" }) {
                Text(if (ocrReady) "Затвори" else "Изтегли")
            } }, dismissButton = { if (!ocrReady) TextButton(onClick = { open = "" }) { Text("Отказ") } })
        "theme" -> AlertDialog(onDismissRequest = { open = "" }, title = { Text("Тема") },
            text = { Column { for ((key, title) in listOf("system" to "Системна", "light" to "Светла", "dark" to "Тъмна")) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { model.set("theme", key); open = "" },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = (prefs["theme"] ?: "system") == key, onClick = null, modifier = Modifier.padding(end = 12.dp))
                    Text(title)
                }
            } } }, confirmButton = { TextButton(onClick = { open = "" }) { Text("Затвори") } })
    }
    if (provider.isNotBlank()) ApiDialog(model, prefs, provider) { provider = "" }
}

@Composable
private fun SettingsGroup(title: String, rows: @Composable ColumnScope.() -> Unit) {
    Column {
        SectionLabel(title, Modifier.padding(start = 4.dp, bottom = 6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface), content = rows)
    }
}

@Composable
private fun SettingsRow(label: String, value: String, first: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    if (!first) HorizontalDivider(color = if (scheme.surface == Lyra.NightSurface) Lyra.NightVariant else Lyra.Divider)
    Row(Modifier.fillMaxWidth().height(52.dp).clickable(onClick = onClick).padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
        Icon(LyraIcons.ChevronRight, null, Modifier.size(18.dp), tint = Lyra.Read)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, null)
    }
}

@Composable
private fun SettingSlider(label: String, current: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
                          display: (Float) -> String, onChange: (Float) -> Unit) {
    var value by remember(current) { mutableFloatStateOf(current.coerceIn(range.start, range.endInclusive)) }
    Row(Modifier.padding(top = 12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(display(value), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(value, { value = it }, onValueChangeFinished = { onChange(value) }, valueRange = range, steps = steps)
}

/** „За NTM Reader“: mark, version, description, voice notice, licences and the privacy policy. */
@Composable
internal fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var license by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { license = withContext(Dispatchers.IO) { context.assets.open("bgmtts/LICENSE").bufferedReader().use { it.readText() } } }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(scheme.background).systemBarsPadding()) {
        IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) { Icon(LyraIcons.Back, "Назад") }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppLogo(72.dp)
            Text("NTM Reader", style = MaterialTheme.typography.headlineLarge)
            Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Text("Четец на книги на български. Глас БГ работи локално, без интернет. За ударение сложете + пред гласната. [жена] и [мъж] сменят гласа.",
                style = MaterialTheme.typography.bodyLarge)
            Text("Не използвайте синтезираните гласове, за да се представяте за реални хора.", style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant)
            Text(Opds.COPYRIGHT, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surface)) {
                SettingsRow("Политика за поверителност", "", first = true) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL)))
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .clickable { runCatching { uriHandler.openUri(DEVELOPER_WEBSITE_URL) } }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Разработчик: NTM PLATFORM", style = MaterialTheme.typography.bodyMedium)
                        Text("ntmplatform.com", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    Icon(LyraIcons.ChevronRight, null, Modifier.size(18.dp), tint = Lyra.Read)
                }
                SettingsRow("chitanka.info", "") { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chitanka.info"))) }
            }
            SectionLabel("Лицензи", Modifier.padding(top = 8.dp))
            Text("Глас БГ (BRAIN++, monydochev/bgmtts) — MIT. Literata — SIL Open Font License 1.1. MuPDF — GNU AGPL 3.0. " +
                "PDFBox-Android, Tesseract4Android, tessdata_fast, Sherpa-ONNX — Apache 2.0. libmobi — LGPL v3. DjVuLibre — GPL. " +
                "eSpeak NG — GPL v3. Edge протокол по rany2/edge-tts — LGPL 3.0.", style = MaterialTheme.typography.bodySmall)
            Text(license, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

/** Online catalogs: the list with remove buttons, "Добави каталог" and the preferred download format. */
@Composable
private fun CatalogsSheet(model: ReaderViewModel, prefs: Map<String, String>, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val catalogs = Opds.catalogs(prefs)
    val checking by model.checkingCatalog.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    LyraSheet("Онлайн каталози", onDismiss) {
        Text("Книгите се търсят и свалят от тези OPDS каталози. Първият се отваря в раздел „Читанка“.",
            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        Column(Modifier.padding(top = 12.dp).clip(RoundedCornerShape(16.dp)).background(scheme.background)) {
            catalogs.forEachIndexed { index, url ->
                if (index > 0) HorizontalDivider(color = if (scheme.surface == Lyra.NightSurface) Lyra.NightVariant else Lyra.Divider)
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(Opds.catalogName(prefs, url), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(url.removePrefix("https://"), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (catalogs.size > 1) IconButton(onClick = { model.removeCatalog(url) }) {
                        Icon(LyraIcons.Delete, "Премахни каталога ${Opds.catalogName(prefs, url)}", tint = scheme.onSurfaceVariant)
                    }
                }
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { address = ""; adding = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(LyraIcons.Plus, null, Modifier.size(20.dp))
                Text("Добави каталог", Modifier.padding(start = 8.dp))
            }
            if (Opds.ROOT !in catalogs) OutlinedButton(onClick = { model.addCatalog(Opds.ROOT) {} }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Върни Читанка")
            }
        }
        Text("Предпочитан формат при сваляне", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (format in listOf("EPUB", "FB2", "TXT")) bg.krasimira.reader.ui.PillChip(format, (prefs["format"] ?: "EPUB") == format) {
                model.set("format", format)
            }
        }
    }
    if (adding) AlertDialog(onDismissRequest = { if (!checking) adding = false }, title = { Text("Нов каталог") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(address, { address = it }, singleLine = true, enabled = !checking,
                label = { Text("Адрес на каталога") }, placeholder = { Text("https://…") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { model.addCatalog(address) { adding = false } }))
            Text("Поставете адреса на OPDS каталога. Обикновено завършва на /opds, .opds или .xml. Може и без https:// — ще го добавим.",
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            if (checking) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Проверка на каталога…", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall)
            }
        } },
        confirmButton = { TextButton(onClick = { model.addCatalog(address) { adding = false } }, enabled = address.isNotBlank() && !checking) { Text("Добави") } },
        dismissButton = { TextButton(onClick = { adding = false }, enabled = !checking) { Text("Отказ") } })
}

@Composable
private fun ApiDialog(model: ReaderViewModel, prefs: Map<String, String>, id: String, dismiss: () -> Unit) {
    var secret by remember { mutableStateOf("") }
    var region by remember { mutableStateOf(prefs["azureRegion"].orEmpty()) }
    var url by remember { mutableStateOf(prefs["customUrl"].orEmpty()) }
    var header by remember { mutableStateOf(prefs["customHeader"] ?: "Authorization") }
    var body by remember { mutableStateOf(prefs["customBody"] ?: """{"text":"{text}","voice":"{voice}"}""") }
    var field by remember { mutableStateOf(prefs["customField"] ?: "audio") }
    var customVoice by remember { mutableStateOf(prefs["customVoice"].orEmpty()) }
    var base64 by remember { mutableStateOf(prefs["customResponse"] == "base64") }
    var eleven by remember { mutableStateOf(prefs["elevenModel"] == "eleven_v3") }
    var hydrated by remember { mutableStateOf(false) }
    LaunchedEffect(id) { secret = model.savedSecret(id); hydrated = true }
    fun settings() = when (id) {
        "azure" -> mapOf("azureRegion" to region.trim())
        "elevenlabs" -> mapOf("elevenModel" to if (eleven) "eleven_v3" else "eleven_multilingual_v2")
        "custom" -> mapOf("customUrl" to url.trim(), "customHeader" to header.trim(), "customBody" to body,
            "customVoice" to customVoice.trim(), "customResponse" to if (base64) "base64" else "raw", "customField" to field.trim())
        else -> emptyMap()
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(model.app.speech.options[id].orEmpty()) }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (id == "azure") OutlinedTextField(region, { region = it }, label = { Text("Регион") }, singleLine = true)
            if (id == "elevenlabs") Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(eleven, { eleven = it }); Text(if (eleven) "Eleven v3" else "Multilingual v2")
            }
            if (id == "custom") {
                OutlinedTextField(url, { url = it }, label = { Text("HTTPS адрес") }, singleLine = true)
                OutlinedTextField(header, { header = it }, label = { Text("Име на заглавката за достъп") }, singleLine = true)
                OutlinedTextField(customVoice, { customVoice = it }, label = { Text("Идентификатор на глас") }, singleLine = true)
                OutlinedTextField(body, { body = it }, label = { Text("JSON шаблон с {text} и {voice}") })
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(base64, { base64 = it }); Text("Аудио като Base64 в JSON") }
                if (base64) OutlinedTextField(field, { field = it }, label = { Text("Поле за аудиото") }, singleLine = true)
            }
            OutlinedTextField(secret, { secret = it }, label = { Text(if (id == "custom") "Стойност на заглавката" else "API ключ") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true)
            TextButton(onClick = { model.test(id, secret, settings()); dismiss() }, enabled = hydrated) { Text("Провери връзката") }
        }
    }, confirmButton = { TextButton(onClick = { model.setFields(settings()); model.secret(id, secret); dismiss() }, enabled = hydrated) { Text("Запази") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отказ") } })
}

