package bg.krasimira.reader

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import androidx.work.*
import com.google.crypto.tink.Aead
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AeadKeyTemplates
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

@Entity(indices = [Index(value = ["hash"], unique = true), Index(value = ["urn"], unique = true)])
internal data class Book(
    @PrimaryKey val id: String,
    val title: String,
    val original: String,
    val hash: String,
    val localPath: String,
    val format: String,
    val author: String = "",
    val cover: String = "",
    val urn: String? = null,
    val extraction: String = "PENDING",
    val problem: String = "",
    val characters: Int = 0,
    val chapters: String = "[]",
    val engine: String = "",
    val voice: String = "",
    val speed: Float = 1f,
    val charOffset: Int = 0,
    val chunkIndex: Int = 0,
    val offsetMs: Long = 0,
    val durationMs: Long = 0,
    val status: String = "NEW",
    val lastPlayedAt: Long = 0,
    val addedAt: Long = System.currentTimeMillis(),
)

@Dao
internal interface BooksDao {
    @Query("SELECT * FROM Book ORDER BY lastPlayedAt DESC, addedAt DESC") fun observe(): Flow<List<Book>>
    @Query("SELECT * FROM Book WHERE id = :id") suspend fun get(id: String): Book?
    @Query("SELECT * FROM Book WHERE hash = :hash OR urn = :urn LIMIT 1") suspend fun duplicate(hash: String, urn: String?): Book?
    @Query("SELECT * FROM Book WHERE urn = :urn LIMIT 1") suspend fun byUrn(urn: String): Book?
    @Insert suspend fun insert(book: Book)
    @Query("DELETE FROM Book WHERE id = :id") suspend fun delete(id: String)
    @Query("UPDATE Book SET extraction = :state, problem = :problem WHERE id = :id")
    suspend fun extraction(id: String, state: String, problem: String = "")
    @Query("UPDATE Book SET extraction = 'READY', problem = '', title = :title, author = :author, characters = :characters, chapters = :chapters, durationMs = :duration WHERE id = :id")
    suspend fun prepared(id: String, title: String, author: String, characters: Int, chapters: String, duration: Long)
    @Query("UPDATE Book SET charOffset = :offset, chunkIndex = :index, offsetMs = :ms, durationMs = :duration, status = :state, lastPlayedAt = :played WHERE id = :id")
    suspend fun position(id: String, offset: Int, index: Int, ms: Long, duration: Long, state: String, played: Long)
    @Query("UPDATE Book SET engine = :engine, voice = :voice, speed = :speed WHERE id = :id")
    suspend fun voice(id: String, engine: String, voice: String, speed: Float)
    @Query("UPDATE Book SET status = :status WHERE id = :id") suspend fun status(id: String, status: String)
}

@Database(entities = [Book::class, SeenFile::class], version = 2, exportSchema = false)
internal abstract class LibraryDb : RoomDatabase() {
    abstract fun books(): BooksDao
    abstract fun seen(): SeenFilesDao
}

internal const val APP_TITLE = "NTM Reader " + BuildConfig.VERSION_NAME

private val Context.settingsStore by preferencesDataStore("krasimira")
internal class Settings(private val context: Context) {
    private val defaults = mapOf("engine" to "bgmtts", "voice" to "woman", "theme" to "system",
        "speed" to "1", "cacheMb" to "1024", "prefetch" to "5", "pauseMs" to "600",
        "catalogs" to Opds.ROOT, "format" to "EPUB", "dictionary" to "", "elevenModel" to "eleven_multilingual_v2",
        "maxImportMb" to "500", "watchTrees" to "", "watchSubfolders" to "0", "watchNotify" to "1")
    val values: Flow<Map<String, String>> = context.settingsStore.data.map { pref ->
        defaults + pref.asMap().mapNotNull { (k, v) -> (v as? String)?.let { k.name to it } }.toMap()
    }
    suspend fun all() = values.first()
    suspend fun set(key: String, value: String) {
        context.settingsStore.edit { it[stringPreferencesKey(key)] = value }
    }
}

internal class SecretStore(private val context: Context) {
    private val store by lazy { context.getSharedPreferences("krasimira_secrets", Context.MODE_PRIVATE) }
    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder().withSharedPref(context, "keyset", "krasimira_keys")
            .withKeyTemplate(AeadKeyTemplates.AES256_GCM)
            .withMasterKeyUri("android-keystore://krasimira_master").build().keysetHandle
            .getPrimitive(com.google.crypto.tink.RegistryConfiguration.get(), Aead::class.java)
    }
    fun get(key: String): String = store.getString(key, null)?.let {
        aead.decrypt(android.util.Base64.decode(it, android.util.Base64.NO_WRAP), key.toByteArray()).decodeToString()
    }.orEmpty()
    fun set(key: String, value: String) {
        if (value.isBlank()) store.edit().remove(key).apply()
        else store.edit().putString(key, android.util.Base64.encodeToString(
            aead.encrypt(value.toByteArray(), key.toByteArray()), android.util.Base64.NO_WRAP)).apply()
    }
}

class KrasimiraApp : Application() {
    internal val database by lazy { Room.databaseBuilder(this, LibraryDb::class.java, "krasimira.db")
        .addMigrations(SEEN_FILES_MIGRATION).build() }
    internal val settings by lazy { Settings(this) }
    internal val secrets by lazy { SecretStore(this) }
    internal val sleepResume by lazy { SleepResumeStore(PrefsSleepResumeStorage(this)) }
    internal val library by lazy { LibraryRepository(this, database.books()) }
    internal val speech by lazy { SpeechEngines(this) }
    internal val cache by lazy { SpeechCache(this) }
    internal val playback = kotlinx.coroutines.flow.MutableStateFlow(ReaderState())
    internal val opds by lazy { OpdsClient(File(cacheDir, "opds"), WebViewCookies()) }
    internal val incoming by lazy { IncomingFiles(this) }
    internal val watcher by lazy { FolderWatcher(this) }
    internal val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    internal val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build() }
}

internal val Context.app: KrasimiraApp get() = applicationContext as KrasimiraApp

internal class LibraryRepository(private val context: Context, val dao: BooksDao) {
    private val root = File(context.filesDir, "library")
    private val mutex = Mutex()
    val books = dao.observe()
    fun directory(id: String) = File(root, id)
    fun textFile(id: String) = File(directory(id), "extracted.txt")
    fun audioDir(id: String) = File(context.cacheDir, "audio/$id")

    data class Imported(val book: Book, val duplicate: Boolean)
    data class Metadata(val urn: String? = null, val title: String = "", val author: String = "", val cover: String = "")

    suspend fun fromUri(uri: Uri, progress: (Long, Long) -> Unit): Imported = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "Книга.txt"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0) ?: name
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
        val stream = resolver.openInputStream(uri) ?: error("Файлът не може да се отвори.")
        stream.use { import(name, size, it, Metadata(), progress) }
    }

    suspend fun import(name: String, size: Long, source: InputStream, metadata: Metadata,
                       progress: (Long, Long) -> Unit = { _, _ -> }): Imported = withContext(Dispatchers.IO) {
        mutex.withLock {
            metadata.urn?.let { dao.byUrn(it) }?.let { return@withLock Imported(it, true) }
            val safe = name.substringAfterLast('/').substringAfterLast('\\').filterNot(Char::isISOControl).trim()
                .take(180).takeUnless { it in setOf("", ".", "..", "extracted.txt") } ?: "Книга.txt"
            val id = UUID.randomUUID().toString()
            val folder = directory(id).apply { mkdirs() }
            val original = File(folder, safe)
            var committed = false
            try {
                require(size < 0 || size + 8_000_000 < folder.usableSpace) { "Недостатъчно свободно място." }
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                original.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        require(folder.usableSpace > 4_000_000) { "Недостатъчно свободно място." }
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        bytes += count
                        progress(bytes, size)
                    }
                }
                require(bytes > 0) { "Файлът е празен." }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                dao.duplicate(hash, metadata.urn)?.let { return@withLock Imported(it, true) }
                val format = when {
                    safe.endsWith(".fb2.zip", true) -> "FB2"
                    safe.endsWith(".txt.zip", true) -> "TXT"
                    else -> safe.substringAfterLast('.').uppercase()
                }
                val book = Book(id, metadata.title.ifBlank { safe.removeSuffix(".zip").substringBeforeLast('.') }, safe, hash,
                    original.absolutePath, format, metadata.author, metadata.cover, metadata.urn)
                dao.insert(book)
                committed = true
                queueExtraction(id)
                Imported(book, false)
            } finally {
                if (!committed) folder.deleteRecursively()
            }
        }
    }

    fun queueExtraction(id: String) {
        val request = OneTimeWorkRequestBuilder<ExtractionWorker>().setInputData(workDataOf("id" to id))
            .addTag("book:$id").build()
        WorkManager.getInstance(context).enqueueUniqueWork("extract:$id", ExistingWorkPolicy.REPLACE, request)
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            WorkManager.getInstance(context).cancelAllWorkByTag("book:$id").await()
            dao.delete(id)
            directory(id).deleteRecursively()
            audioDir(id).deleteRecursively()
        }
    }

    companion object {
        fun encodeChapters(chapters: List<Chapter>) = buildJsonArray {
            chapters.forEach { add(buildJsonObject { put("title", it.title); put("offset", it.offset) }) }
        }.toString()
        fun chapters(book: Book): List<Chapter> = Json.parseToJsonElement(book.chapters).jsonArray.map {
            Chapter(it.jsonObject.getValue("title").jsonPrimitive.content, it.jsonObject.getValue("offset").jsonPrimitive.int)
        }
    }
}

class ExtractionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val repo = applicationContext.app.library
        val book = repo.dao.get(id) ?: return@withContext Result.failure()
        repo.dao.extraction(id, "PENDING")
        try {
            val file = File(book.localPath)
            val extracted = AndroidExtraction(applicationContext).extract(file, File(repo.directory(id), "ocr")) { done, total ->
                setProgress(workDataOf("done" to done, "total" to total))
            }
            require(extracted.text.isNotBlank()) { "Във файла няма текст за четене." }
            val output = repo.textFile(id)
            val temporary = File(output.parentFile, "extracted.tmp")
            temporary.writeText(extracted.text)
            check(temporary.renameTo(output)) { "Извлеченият текст не може да бъде записан." }
            repo.dao.prepared(id, extracted.title ?: book.title, extracted.author ?: book.author, extracted.text.length,
                LibraryRepository.encodeChapters(extracted.chapters), extracted.text.length * 1000L / 14)
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: OcrDataMissing) {
            repo.dao.extraction(id, "OCR_REQUIRED", error.message.orEmpty())
            Result.failure()
        } catch (failure: Exception) {
            repo.dao.extraction(id, "ERROR", failure.message ?: "Файлът не може да бъде прочетен.")
            Result.failure()
        }
    }
}
