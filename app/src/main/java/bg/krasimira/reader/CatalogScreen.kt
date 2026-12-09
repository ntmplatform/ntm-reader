package bg.krasimira.reader

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.ui.BookCover
import bg.krasimira.reader.ui.LyraIcons
import bg.krasimira.reader.ui.NoticeCard
import bg.krasimira.reader.ui.SectionLabel
import bg.krasimira.reader.ui.outlined
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.work.WorkInfo

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogScreen(model: ReaderViewModel, page: CatalogPage, prefs: Map<String, String>, notification: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val download by model.downloadState.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var choose by remember { mutableStateOf(false) }
    var showChallenge by rememberSaveable { mutableStateOf(false) }
    var copyright by rememberSaveable { mutableStateOf(prefs["seenChitanka"] != "yes") }
    val links = remember(prefs["catalogs"]) { Opds.catalogs(prefs) }
    val current = page.trail.firstOrNull()?.first ?: links.first()
    val chitanka = runCatching { java.net.URI(current).host.orEmpty().endsWith("chitanka.info") }.getOrDefault(false)
    val list = rememberLazyListState()
    val next = page.feed?.next
    LaunchedEffect(next, page.loading, page.issue) {
        if (next != null && !page.loading && page.issue.isBlank()) {
            snapshotFlow {
                val visible = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                val moved = list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0
                moved && visible >= list.layoutInfo.totalItemsCount - 3
            }.distinctUntilChanged().collect { atBottom ->
                if (atBottom) model.next()
            }
        }
    }
    val entries = page.feed?.entries.orEmpty()
    val root = page.trail.size <= 1
    val sections = if (root) entries.filter { it.acquisition.isEmpty() && it.navigation != null } else emptyList()
    val rows = entries - sections.toSet()
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item {
            Row(Modifier.padding(start = 4.dp, top = 28.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Opds.catalogName(prefs, current), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (links.size > 1) TextButton(onClick = { choose = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Каталози") }
            }
            Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp)).background(scheme.surface)
                .outlined(scheme.outlineVariant, 26.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(LyraIcons.Search, null, Modifier.size(20.dp), tint = scheme.onSurfaceVariant)
                BasicTextField(query, { query = it; model.hints(it) }, Modifier.weight(1f).semantics { contentDescription = "Търси в Читанка" },
                    singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { model.search(query) }),
                    decorationBox = { field ->
                        if (query.isEmpty()) Text("Заглавие или автор", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                        field()
                    })
            }
            // Chitanka suggests "Заглавие – Автор", but its book search matches the title only.
            page.hints.forEach { hint ->
                val title = hint.substringBefore(" – ").trim()
                TextButton(onClick = { query = title; model.search(title) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(hint) }
            }
            if (!root) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = model::backCatalog) { Icon(LyraIcons.Back, "Назад в каталога") }
                Text(page.trail.drop(1).joinToString(" / ") { it.second }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            if (page.issue.isNotBlank()) Column(Modifier.padding(top = 12.dp)) {
                NoticeCard(page.issue, error = true, action = if (page.challenge.isNotBlank()) "Отвори проверката" else "Опитай отново") {
                    if (page.challenge.isNotBlank()) showChallenge = true else model.retryCatalog()
                }
            }
            if (page.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            download?.takeIf { !it.state.isFinished }?.let {
                val done = it.progress.getLong("done", 0)
                val total = it.progress.getLong("total", 0)
                Column(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surface).padding(start = 14.dp, end = 4.dp, top = 8.dp)) {
                    if (total > 0) LinearProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(end = 10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(it.progress.getString("reason") ?: if (it.state == WorkInfo.State.RUNNING) "Изтегляне…" else "Книгата чака в опашката.",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = model::cancelDownload, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отказ") }
                    }
                }
            }
            if (sections.isNotEmpty()) FlowRow(Modifier.padding(top = 16.dp), maxItemsInEachRow = 2,
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sections.forEachIndexed { index, entry ->
                    val first = index == 0
                    Box(Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (first) scheme.primary else scheme.surface)
                        .clickable { model.navigate(requireNotNull(entry.navigation)) }.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart) {
                        Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (first) scheme.onPrimary else scheme.onSurface)
                    }
                }
            }
            if (rows.isNotEmpty() && page.feed != null) SectionLabel(page.feed.title, Modifier.padding(top = 20.dp, bottom = 4.dp))
            if (page.feed != null && entries.isEmpty() && !page.loading && page.issue.isBlank()) {
                val searched = page.trail.lastOrNull()?.first.orEmpty().contains("search")
                Text(if (searched) "Няма намерени книги. Търсенето в Читанка е по заглавие на книга — за автор отворете раздел „Автори“."
                    else "В този раздел няма книги.", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant)
            }
        }
        items(rows, key = { it.id }) { entry ->
            if (entry.acquisition.isEmpty() && entry.navigation != null) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { model.navigate(requireNotNull(entry.navigation)) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Icon(LyraIcons.ChevronRight, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                }
            } else {
                val formats = entry.acquisition.mapNotNull(Opds::format).distinct()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    BookCover(entry.title, entry.authors.firstOrNull()?.name.orEmpty(), entry.cover.orEmpty(), Modifier.size(48.dp, 66.dp),
                        titleSize = 9.sp, authorSize = 7.sp, padding = 5.dp)
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, style = MaterialTheme.typography.titleSmall)
                        entry.authors.forEach { author ->
                            val url = author.url
                            Text(author.name, style = MaterialTheme.typography.bodySmall,
                                color = if (url != null) scheme.primary else scheme.onSurfaceVariant,
                                modifier = if (url != null) Modifier.clickable { model.navigate(url) }.padding(vertical = 2.dp) else Modifier)
                        }
                        Text((listOf(entry.year, entry.language) + formats).filter(String::isNotBlank).joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = { notification(); model.enqueue(entry) }, enabled = formats.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = "Свали и слушай ${entry.title}" }) {
                        Icon(LyraIcons.Download, null, Modifier.size(16.dp))
                        Text("Слушай", Modifier.padding(start = 6.dp), fontSize = 13.sp)
                    }
                }
            }
        }
        item {
            if (next != null) TextButton(model::next, enabled = !page.loading, modifier = Modifier.heightIn(min = 48.dp)) { Text("Зареди още") }
            if (chitanka) Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Книгите се предоставят от ", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                Text("chitanka.info", style = MaterialTheme.typography.labelMedium, color = scheme.primary,
                    modifier = Modifier.heightIn(min = 48.dp).clickable {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chitanka.info")))
                    }.padding(vertical = 14.dp))
            }
        }
    }
    if (choose) AlertDialog(onDismissRequest = { choose = false }, title = { Text("Онлайн каталози") },
        text = { Column { links.forEach { url -> TextButton(onClick = { choose = false; model.root(url) }) {
            Text(Opds.catalogName(prefs, url))
        } } } }, confirmButton = { TextButton(onClick = { choose = false }) { Text("Затвори") } })
    if (copyright) AlertDialog(onDismissRequest = { copyright = false; model.set("seenChitanka", "yes") },
        title = { Text("Читанка") }, text = { Column {
            Text(Opds.COPYRIGHT)
            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chitanka.info"))) }) { Text("chitanka.info") }
        } }, confirmButton = { TextButton(onClick = { copyright = false; model.set("seenChitanka", "yes") }) { Text("Разбрах") } })
    if (showChallenge && page.challenge.isNotBlank()) ChallengeDialog(page.challenge, { showChallenge = false }) {
        showChallenge = false; model.retryCatalog()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ChallengeDialog(url: String, onDismiss: () -> Unit, retry: () -> Unit) {
    val context = LocalContext.current
    var webView by remember(url) { mutableStateOf<WebView?>(null) }
    var stalled by remember(url) { mutableStateOf(false) }
    val host = Uri.parse(url).host
    val isChitanka = host == "chitanka.info" || host?.endsWith(".chitanka.info") == true

    LaunchedEffect(webView, stalled) {
        val view = webView ?: return@LaunchedEffect
        if (!stalled) {
            delay(20_000)
            view.stopLoading()
            stalled = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Потвърждение от каталога") },
        text = {
            Column {
                if (stalled) {
                    Text("Каталогът не отговори навреме. Ако проверката е минала, натиснете „Обнови каталога“.")
                    if (isChitanka) TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chitanka.info/"))) }
                    }) { Text("Отвори Читанка в браузъра") }
                } else {
                    Text("Ако сайтът покаже, че проверката е минала, натиснете „Обнови каталога“.")
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(360.dp),
                        factory = { viewContext ->
                            WebView(viewContext).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                CookieManager.getInstance().setAcceptCookie(true)
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                        request.url.scheme != "https"

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (request.isForMainFrame) stalled = true
                                    }
                                }
                                webView = this
                                loadUrl(url)
                            }
                        },
                        onRelease = {
                            if (webView === it) webView = null
                            it.destroy()
                        }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = retry) { Text("Обнови каталога") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Затвори") } }
    )
}
