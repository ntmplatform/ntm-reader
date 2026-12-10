package bg.krasimira.reader

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OpdsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun fixture(name: String) = requireNotNull(javaClass.classLoader?.getResourceAsStream("opds/$name"))
    private fun body(name: String) = fixture(name).bufferedReader().use { it.readText() }

    @Test
    fun rootAuthorAndPagedAcquisitionResolveAndDedupe() {
        val root = fixture("root.xml").use { Opds.parse(it, Opds.ROOT) }
        assertEquals("https://chitanka.info/new/books.opds", root.entries.first().navigation)
        assertEquals("https://chitanka.info/books/search.osd", root.search?.url)
        val author = fixture("author.xml").use { Opds.parse(it, "https://chitanka.info/person/primer.opds") }
        assertEquals("https://chitanka.info/person/books.opds", author.entries.first().navigation)
        val page = fixture("page.xml").use { Opds.parse(it, root.entries.first().navigation!!) }
        assertEquals("https://chitanka.info/new/books.opds/2", page.next)
        assertEquals(1, page.entries.size)
        val book = page.entries.single()
        assertEquals("urn:x-chitanka:book:25", book.id)
        assertEquals("https://assets2.chitanka.info/25.200.jpg", book.cover)
        assertEquals("https://chitanka.info/person/primer.opds", book.authors.single().url)
        assertEquals("2026", book.year)
        assertEquals("bg", book.language)
        assertEquals(4, book.acquisition.size)
        assertTrue(Opds.preferred(book)!!.url.endsWith(".epub"))
        assertTrue(Opds.preferred(book, "TXT")!!.url.endsWith(".txt.zip"))
        assertTrue(Opds.preferred(book, "FB2")!!.url.endsWith(".fb2.zip"))
    }

    @Test
    fun searchTemplatesAndQueryEncoding() {
        val (search, hint) = fixture("search.xml").use { Opds.searchTemplates(it, "https://chitanka.info/books/search.osd") }
        assertEquals("https://chitanka.info/books/search.opds?q=%D0%93%D0%BB%D0%B0%D1%81+%D0%91%D0%93", Opds.query(search!!, "Глас БГ"))
        assertEquals("https://chitanka.info/books/search.suggest?q={searchTerms}", hint)
    }

    @Test
    fun downstreamErrorsAndCacheNeverReachLiveCatalog() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/atom+xml").setBody(body("root.xml")))
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "73"))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/verify.opds"))
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Content-Type", "text/html").setHeader("cf-mitigated", "challenge"))
            var now = 1_000L
            val client = OpdsClient(folder.newFolder(), now = { now })
            val root = server.url("/catalog.opds").toString()
            assertEquals("Читанка", client.feed(root).title)
            assertEquals(Opds.AGENT, server.takeRequest().getHeader("User-Agent"))
            assertEquals("Читанка", client.feed(root, cached = true).title)
            val limit = runCatching { client.feed(server.url("/rate.opds").toString()) }.exceptionOrNull() as OpdsFailure
            assertEquals(OpdsFailure.Kind.RATE_LIMIT, limit.kind)
            assertEquals(73L, limit.retrySeconds)
            assertEquals(60L, Opds.retryAfter(null, 0))
            assertEquals(120L, Opds.retryAfter(null, 1))
            assertEquals(900L, Opds.retryAfter(null, 10))
            val blocked = runCatching { client.feed(root) }.exceptionOrNull() as OpdsFailure
            assertEquals(OpdsFailure.Kind.RATE_LIMIT, blocked.kind)
            assertEquals(2, server.requestCount)
            assertEquals("Читанка", client.feed(root, cached = true).title)
            assertEquals(2, server.requestCount)
            assertEquals(1200L, Opds.retryAfter("1200", 0))
            now += 73_000L
            val challenge = runCatching { client.feed(server.url("/challenge.opds").toString()) }.exceptionOrNull() as OpdsFailure
            assertEquals(OpdsFailure.Kind.CHALLENGE, challenge.kind)
            assertEquals(server.url("/verify.opds").toString(), challenge.url)
        }
    }

    @Test
    fun searchWithoutHitsIsAnEmptyFeedButMissingBookStaysAnError() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404).setHeader("Content-Type", "application/atom+xml")
                .setBody("""<?xml version="1.0" encoding="utf-8"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Търсене</title></feed>"""))
            server.enqueue(MockResponse().setResponseCode(404).setHeader("Content-Type", "text/html").setBody("<html></html>"))
            val client = OpdsClient(folder.newFolder())
            val empty = client.feed(server.url("/books/search.opds?q=Vazov").toString())
            assertTrue(empty.entries.isEmpty())
            val missing = runCatching { client.get(server.url("/book/1.epub").toString(), download = true) { } }.exceptionOrNull() as OpdsFailure
            assertEquals(OpdsFailure.Kind.INVALID, missing.kind)
        }
    }

    @Test
    fun catalogAddressesAreFriendlyButHttpsOnly() {
        assertEquals("https://example.org/opds", Opds.catalogUrl("  example.org/opds "))
        assertEquals("https://chitanka.info/catalog.opds", Opds.catalogUrl("https://chitanka.info/catalog.opds"))
        assertNull(Opds.catalogUrl("http://example.org/opds"))
        assertNull(Opds.catalogUrl("ftp://example.org/opds"))
        assertNull(Opds.catalogUrl("not a host"))
        assertNull(Opds.catalogUrl(""))
        val prefs = mapOf("catalogs" to "${Opds.ROOT}\n\nhttps://a.example/opds\n${Opds.ROOT}",
            "catalogTitle:https://a.example/opds" to "Моят каталог")
        assertEquals(listOf(Opds.ROOT, "https://a.example/opds"), Opds.catalogs(prefs))
        assertEquals(listOf(Opds.ROOT), Opds.catalogs(mapOf("catalogs" to " ")))
        assertEquals("Моят каталог", Opds.catalogName(prefs, "https://a.example/opds"))
        assertEquals("Читанка", Opds.catalogName(prefs, Opds.ROOT))
        assertEquals("b.example", Opds.catalogName(prefs, "https://b.example/feed.xml"))
    }

    @Test
    fun browserFallbackOpensTheBookPageInsteadOfTheDownload() {
        val entry = Opds.Entry("urn:x-chitanka:book:42", "Книга", emptyList(), "", "", emptyList())
        assertEquals("https://chitanka.info/book/42", Opds.bookPage(entry, "https://m3.chitanka.info/book/42.fb2.zip"))
        assertEquals("https://chitanka.info/text/52881", Opds.bookPage(entry, "https://chitanka.info/text/52881.epub"))
        assertNull(Opds.bookPage(entry, "https://notchitanka.info/book/42.epub"))
        val alternate = Opds.Link("https://example.org/books/some-book", "alternate", "text/html")
        assertEquals(alternate.url, Opds.bookPage(entry.copy(links = listOf(alternate)), "https://example.org/downloads/some-book.epub"))
    }

    @Test
    fun rejectsHtmlMasqueradingAsEpub() {
        val url = "https://catalog.example/book.epub"
        assertFalse(Opds.validDownload(url, "application/epub+zip", "<!DOCTYPE html>".toByteArray()))
        assertFalse(Opds.validDownload(url, "text/html", byteArrayOf(80, 75, 3, 4)))
        assertTrue(Opds.validDownload(url, "application/epub+zip", byteArrayOf(80, 75, 3, 4)))
    }
}
