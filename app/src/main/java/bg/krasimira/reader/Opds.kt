package bg.krasimira.reader

import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object Opds {
    const val ROOT = "https://chitanka.info/catalog.opds"
    const val AGENT = "NTMReader/" + BuildConfig.VERSION_NAME + " (Android; OPDS reader)"
    const val COPYRIGHT = "Книгите се предоставят от chitanka.info. Отговорността за спазване на авторските права е на потребителя."

    data class Link(val url: String, val rel: String, val type: String)
    data class Author(val name: String, val url: String?)
    data class Entry(
        val id: String, val title: String, val authors: List<Author>, val year: String,
        val language: String, val links: List<Link>,
    ) {
        val acquisition get() = links.filter { it.rel.startsWith("http://opds-spec.org/acquisition") || it.rel.startsWith("https://opds-spec.org/acquisition") }
        val cover get() = links.firstOrNull { it.rel.endsWith("/image/thumbnail") }?.url
            ?: links.firstOrNull { it.rel.endsWith("/image") }?.url
        val navigation get() = links.firstOrNull { it.type.contains("atom+xml") }?.url
    }
    data class Feed(val title: String, val entries: List<Entry>, val links: List<Link>) {
        val next get() = links.firstOrNull { it.rel == "next" }?.url
        val search get() = links.firstOrNull { it.rel == "search" }
        val suggestion get() = links.firstOrNull { it.rel == "suggestions" }?.url
    }

    /** Catalog list stored in the "catalogs" setting, one URL per line; never empty. */
    fun catalogs(prefs: Map<String, String>): List<String> =
        (prefs["catalogs"] ?: ROOT).lineSequence().map(String::trim).filter(String::isNotBlank).distinct().toList().ifEmpty { listOf(ROOT) }

    /** Name shown for a catalog: the feed title saved when it was added, otherwise the host. */
    fun catalogName(prefs: Map<String, String>, url: String): String =
        prefs["catalogTitle:$url"]?.takeIf(String::isNotBlank) ?: if (url == ROOT) "Читанка" else runCatching { URI(url).host }.getOrNull() ?: url

    /** Accepts what a person types ("example.org/opds", "https://…") and returns a usable HTTPS URL, or null. */
    fun catalogUrl(input: String): String? {
        val text = input.trim().replace(" ", "%20")
        if (text.isEmpty() || text.startsWith("http://", true)) return null
        val withScheme = if (text.contains("://")) text else "https://$text"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || uri.host.isNullOrBlank() || !uri.host.contains('.')) return null
        return uri.toString()
    }

    fun resolve(base: String, link: String): String? = runCatching {
        if (link.isBlank()) return null
        URI(base).resolve(link.replace(" ", "%20")).toString().takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }.getOrNull()

    private fun parser(stream: InputStream) = XmlPullParserFactory.newInstance().newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(stream, null)
        nextTag()
    }

    private fun XmlPullParser.children(action: (String) -> Unit) {
        val parent = depth
        while (true) {
            when (next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.END_TAG -> if (depth == parent) return
                XmlPullParser.START_TAG -> if (depth == parent + 1) action(name)
            }
        }
    }

    private fun XmlPullParser.link(base: String): Link? {
        val target = resolve(base, getAttributeValue(null, "href").orEmpty()) ?: return null
        return Link(target, getAttributeValue(null, "rel").orEmpty(), getAttributeValue(null, "type").orEmpty())
    }

    fun parse(stream: InputStream, source: String): Feed {
        val xml = parser(stream)
        require(xml.name == "feed") { "Адресът не върна OPDS каталог." }
        var title = ""
        val entries = mutableListOf<Entry>()
        val links = mutableListOf<Link>()
        xml.children { field ->
            when (field) {
                "title" -> title = xml.nextText()
                "link" -> xml.link(source)?.let(links::add)
                "entry" -> entries += entry(xml, source)
            }
        }
        return Feed(title, entries.distinctBy { it.id }, links)
    }

    private fun entry(xml: XmlPullParser, source: String): Entry {
        var title = ""
        var id = ""
        var year = ""
        var language = ""
        val links = mutableListOf<Link>()
        val authors = mutableListOf<Author>()
        xml.children { field ->
            when (field) {
                "title" -> title = xml.nextText()
                "id" -> id = xml.nextText().trim()
                "issued", "published" -> year = xml.nextText().take(4)
                "language" -> language = xml.nextText()
                "link" -> xml.link(source)?.let(links::add)
                "author" -> {
                    var name = ""
                    var url: String? = null
                    xml.children { part ->
                        if (part == "name") name = xml.nextText()
                        if (part == "uri") url = resolve(source, xml.nextText())
                    }
                    if (name.isNotBlank()) authors += Author(name, url)
                }
            }
        }
        return Entry(id.ifBlank { links.firstOrNull()?.url ?: "$source#$title" }, title, authors, year, language, links)
    }

    fun searchTemplates(stream: InputStream, source: String): Pair<String?, String?> {
        val xml = parser(stream)
        var search: String? = null
        var suggestions: String? = null
        xml.children { name ->
            if (name == "Url") {
                val type = xml.getAttributeValue(null, "type").orEmpty()
                val raw = xml.getAttributeValue(null, "template").orEmpty()
                val url = resolve(source, raw.replace("{", "%7B").replace("}", "%7D"))
                    ?.replace("%7B", "{", true)?.replace("%7D", "}", true)
                if (type.contains("atom+xml")) search = url
                if (type.contains("suggestions") || type.contains("json")) suggestions = url
            }
        }
        return search to suggestions
    }

    fun query(template: String, query: String) =
        template.replace("{searchTerms}", URLEncoder.encode(query, "UTF-8"))

    fun isChitanka(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        return host == "chitanka.info" || host?.endsWith(".chitanka.info") == true
    }

    private val chitankaFilePath = Regex("(/(?:book|text)/[0-9]+)(?:\\.(?:epub|fb2\\.zip|txt\\.zip))?")

    fun bookPage(entry: Entry, downloadUrl: String): String? {
        if (isChitanka(downloadUrl)) {
            val path = URI(downloadUrl).path.orEmpty()
            val page = chitankaFilePath.matchEntire(path)?.groupValues?.get(1)
            if (page != null) return "https://chitanka.info$page"
        }
        return entry.links.firstOrNull {
            it.rel == "alternate" && it.type.startsWith("text/html") && it.url.startsWith("https://")
        }?.url
    }

    fun format(link: Link): String? {
        val path = URI(link.url).path.lowercase()
        return when {
            path.endsWith(".epub") || link.type.contains("epub") -> "EPUB"
            path.endsWith(".fb2.zip") || path.endsWith(".fb2") || link.type.contains("fictionbook") -> "FB2"
            path.endsWith(".txt.zip") || path.endsWith(".txt") -> "TXT"
            else -> null
        }
    }

    fun preferred(entry: Entry, preference: String = "EPUB"): Link? {
        val order = (listOf(preference) + listOf("EPUB", "FB2", "TXT")).distinct()
        return order.firstNotNullOfOrNull { format -> entry.acquisition.firstOrNull { format(it) == format } }
    }

    fun retryAfter(header: String?, attempts: Int, now: Long = System.currentTimeMillis()): Long {
        val seconds = header?.toLongOrNull() ?: runCatching {
            (ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now) / 1000
        }.getOrNull() ?: (60L shl attempts.coerceIn(0, 4)).coerceAtMost(900)
        return seconds.coerceIn(1, (Long.MAX_VALUE - now) / 1000)
    }

    fun validDownload(url: String, contentType: String, prefix: ByteArray): Boolean {
        if (prefix.isEmpty() || contentType.contains("html", ignoreCase = true)) return false
        if (prefix.decodeToString().trimStart().startsWith("<html", ignoreCase = true) ||
            prefix.decodeToString().trimStart().startsWith("<!doctype html", ignoreCase = true)) return false
        val path = URI(url).path.lowercase()
        val type = contentType.substringBefore(';').trim().lowercase()
        val knownBinary = type.isEmpty() || type in setOf("application/octet-stream", "application/zip",
            "application/x-zip-compressed", "application/epub+zip", "application/x-fictionbook+xml",
            "application/x-fictionbook", "binary/octet-stream")
        return if (path.endsWith(".zip") || path.endsWith(".epub")) knownBinary && prefix.size >= 4 &&
            prefix[0] == 80.toByte() && prefix[1] == 75.toByte() && prefix[2] == 3.toByte() && prefix[3] == 4.toByte()
        else if (path.endsWith(".txt")) type.isEmpty() || type.startsWith("text/") || knownBinary
        else path.endsWith(".fb2") && (knownBinary || type.endsWith("xml"))
    }
}

internal class OpdsFailure(val kind: Kind, val url: String, val retrySeconds: Long = 0) : Exception(
    when (kind) {
        Kind.OFFLINE -> "Няма връзка с каталога."
        Kind.RATE_LIMIT -> "Читанка ограничава заявките — опитайте пак след малко."
        Kind.CHALLENGE -> "Каталогът изисква потвърждение в браузъра."
        Kind.INVALID -> "Каталогът върна неочакван отговор."
    },
) { enum class Kind { OFFLINE, RATE_LIMIT, CHALLENGE, INVALID } }

internal class OpdsClient(
    directory: File,
    cookies: CookieJar = CookieJar.NO_COOKIES,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private var lastDownload = 0L
    private val waitUntil = mutableMapOf<String, Long>()
    val client = OkHttpClient.Builder().cache(Cache(directory, 32L * 1024 * 1024))
        .cookieJar(cookies).connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val mislabeledFeed = response.isSuccessful && isCatalogXml(response)
            if (response.isSuccessful && (response.header("Content-Type").orEmpty().contains("xml") || mislabeledFeed) &&
                response.header("cf-mitigated") != "challenge" && chain.request().header("Cache-Control") != "no-store") {
                response.newBuilder().header("Cache-Control", "public, max-age=3600").build()
            } else response
        }.build()

    private fun isCatalogXml(response: Response): Boolean {
        if (!Opds.isChitanka(response.request.url.toString()) || !response.request.url.encodedPath.endsWith(".opds")) return false
        val content = response.peekBody(1024).string().trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        return (if (content.startsWith("<?xml")) content.substringAfter("?>").trimStart() else content)
            .let { it.startsWith("<feed ") || it.startsWith("<feed>") }
    }

    suspend fun feed(url: String, cached: Boolean = false): Opds.Feed =
        get(url, cached = cached) { response ->
            response.body?.byteStream()?.use { Opds.parse(it, response.request.url.toString()) }
                ?: throw OpdsFailure(OpdsFailure.Kind.INVALID, url)
        }

    suspend fun <T> get(url: String, attempts: Int = 0, cached: Boolean = false, download: Boolean = false,
                       range: Long? = null, ifRange: String? = null, block: (Response) -> T): T = lock.withLock {
        val host = URI(url).host
        if (!cached) {
            val remaining = (waitUntil[host] ?: 0L) - now()
            if (remaining > 0) throw OpdsFailure(OpdsFailure.Kind.RATE_LIMIT, url, (remaining + 999) / 1000)
            waitUntil.remove(host)
        }
        if (download) {
            delay((lastDownload + 2000L - now()).coerceAtLeast(0))
            lastDownload = now()
        }
        val request = Request.Builder().url(url).header("User-Agent", Opds.AGENT).apply {
            if (cached) cacheControl(okhttp3.CacheControl.FORCE_CACHE)
            if (download) header("Cache-Control", "no-store")
            if (range != null && ifRange != null) { header("Range", "bytes=$range-"); header("If-Range", ifRange) }
        }.build()
        try {
            val call = client.newCall(request)
            if (!download) call.timeout().timeout(15, TimeUnit.SECONDS)
            call.execute().use { response ->
                val type = response.header("Content-Type").orEmpty()
                if (response.header("cf-mitigated") == "challenge" || response.code in setOf(403, 503) &&
                        type.contains("html") && response.peekBody(8192).string().contains("cf-chl", true)) {
                    throw OpdsFailure(OpdsFailure.Kind.CHALLENGE, response.request.url.toString())
                }
                // Chitanka answers a search without hits with 404 and an empty Atom feed: that is "no results", not an error.
                val emptyFeed = response.code == 404 && !download && type.contains("xml")
                if (!response.isSuccessful && !emptyFeed) throw when (response.code) {
                    429, 503 -> {
                        val time = now()
                        val seconds = Opds.retryAfter(response.header("Retry-After"), attempts, time)
                        waitUntil[host] = time + seconds * 1000
                        OpdsFailure(OpdsFailure.Kind.RATE_LIMIT, url, seconds)
                    }
                    504 -> OpdsFailure(OpdsFailure.Kind.OFFLINE, url)
                    else -> OpdsFailure(OpdsFailure.Kind.INVALID, url)
                }
                block(response)
            }
        } catch (_: java.io.IOException) { throw OpdsFailure(OpdsFailure.Kind.OFFLINE, url) }
    }
}

internal class WebViewCookies : CookieJar {
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val manager = android.webkit.CookieManager.getInstance()
        cookies.forEach { manager.setCookie(url.toString(), it.toString()) }
    }
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        android.webkit.CookieManager.getInstance().getCookie(url.toString()).orEmpty().split(';')
            .mapNotNull { Cookie.parse(url, it.trim()) }
}
