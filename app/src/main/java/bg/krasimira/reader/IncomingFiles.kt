package bg.krasimira.reader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.room.*
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

@Entity(tableName = "seen_files")
internal data class SeenFile(
    @PrimaryKey val uri: String,
    val tree: String,
    val name: String,
    val size: Long,
    val modified: Long,
    val hash: String = "",
    val state: String = "OFFERED",
    val seenAt: Long = System.currentTimeMillis(),
)

@Dao
internal interface SeenFilesDao {
    @Query("SELECT * FROM seen_files") suspend fun all(): List<SeenFile>
    @Query("SELECT * FROM seen_files WHERE state = 'OFFERED' ORDER BY seenAt DESC, name") fun offered(): Flow<List<SeenFile>>
    @Upsert suspend fun save(files: List<SeenFile>)
    @Query("UPDATE seen_files SET state = :state, hash = :hash WHERE uri = :uri") suspend fun decide(uri: String, state: String, hash: String = "")
    @Query("DELETE FROM seen_files WHERE tree = :tree") suspend fun forget(tree: String)
    @Query("DELETE FROM seen_files WHERE state = 'OFFERED' AND tree = :tree AND uri NOT IN (:present)")
    suspend fun vanished(tree: String, present: List<String>)
}

internal val SEEN_FILES_MIGRATION = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `seen_files` (`uri` TEXT NOT NULL, `tree` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`size` INTEGER NOT NULL, `modified` INTEGER NOT NULL, `hash` TEXT NOT NULL, `state` TEXT NOT NULL, " +
            "`seenAt` INTEGER NOT NULL, PRIMARY KEY(`uri`))")
    }
}

/** Copies files handed over by other apps or found in the watched folder into the library. */
internal class IncomingFiles(private val context: Context) {
    private val app get() = context.app

    suspend fun import(uri: Uri, progress: (Long, Long) -> Unit = { _, _ -> }): LibraryRepository.Imported = withContext(Dispatchers.IO) {
        require(Incoming.acceptableUri(uri.toString())) { "Файлът не може да бъде прочетен от това място." }
        val resolver = context.contentResolver
        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        var size = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    if (!it.isNull(0)) name = it.getString(0)
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
        }
        val limitMb = app.settings.all()["maxImportMb"]?.toLongOrNull() ?: 500
        val limit = limitMb * 1_000_000
        require(size <= limit) { "Файлът е по-голям от $limitMb MB. Ограничението се променя от „Настройки“." }
        val folder = File(context.cacheDir, "incoming").apply { mkdirs() }
        require(size < 0 || size + 8_000_000 < folder.usableSpace) { "Недостатъчно свободно място." }
        val staging = File(folder, UUID.randomUUID().toString() + ".part")
        try {
            var bytes = 0L
            val head = java.io.ByteArrayOutputStream()
            (resolver.openInputStream(uri) ?: error("Файлът не може да се отвори.")).use { input ->
                staging.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        require(bytes <= limit) { "Файлът е по-голям от $limitMb MB. Ограничението се променя от „Настройки“." }
                        require(folder.usableSpace > 8_000_000) { "Недостатъчно свободно място." }
                        if (head.size() < 4096) head.write(buffer, 0, minOf(count, 4096 - head.size()))
                        output.write(buffer, 0, count)
                        progress(bytes, size)
                    }
                }
            }
            require(bytes > 0) { "Файлът е празен." }
            val extension = BookFiles.decide(name, head.toByteArray()) {
                ZipFile(staging).use { zip -> zip.entries().asSequence().take(5000).map { it.name }.toList() }
            }
            staging.inputStream().use {
                app.library.import(BookFiles.safeName(name, extension), bytes, it, LibraryRepository.Metadata())
            }
        } finally { staging.delete() }
    }

    fun lowSpace() = File(context.filesDir, "library").apply { mkdirs() }.usableSpace < 300_000_000
}

/** Scans user-chosen document trees; never imports on its own. */
internal class FolderWatcher(private val context: Context) {
    private val app get() = context.app
    private val dao get() = app.database.seen()
    private val lock = Mutex()

    fun trees(prefs: Map<String, String>) = prefs["watchTrees"].orEmpty().lines().map(String::trim).filter(String::isNotBlank)

    fun permitted(tree: String) = context.contentResolver.persistedUriPermissions.any { it.uri.toString() == tree && it.isReadPermission }

    /** Returns the number of newly offered files and the folders that are no longer reachable. */
    suspend fun scan(): Pair<Int, List<String>> = lock.withLock {
        withContext(Dispatchers.IO) {
            val prefs = app.settings.all()
            val trees = trees(prefs)
            if (trees.isEmpty()) return@withContext 0 to emptyList()
            val nested = prefs["watchSubfolders"] == "1"
            val seen = dao.all().associateBy { it.uri }
            val result = FolderWatch.scan(trees, ::permitted, { list(it, nested) }, seen) { delay(3000) }
            val now = System.currentTimeMillis()
            dao.save(result.fresh.map { SeenFile(it.uri, it.tree, it.name, it.size, it.modified, seenAt = now) })
            for (tree in trees - result.broken.toSet()) {
                dao.vanished(tree, result.present.filter { it.startsWith("$tree/") }.ifEmpty { listOf("") })
            }
            result.fresh.size to result.broken
        }
    }

    private fun list(tree: String, nested: Boolean): List<FolderDoc> {
        val root = Uri.parse(tree)
        val top = children(root, DocumentsContract.getTreeDocumentId(root))
        return top + if (nested) top.filter { it.directory }.flatMap { children(root, it.documentId) } else emptyList()
    }

    private fun children(tree: Uri, parent: String): List<FolderDoc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val cursor = context.contentResolver.query(uri, columns, null, null, null) ?: throw FolderUnavailable(tree.toString())
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val id = it.getString(0) ?: continue
                    add(FolderDoc(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), tree.toString(),
                        it.getString(1).orEmpty(), if (it.isNull(2)) 0 else it.getLong(2), if (it.isNull(3)) 0 else it.getLong(3),
                        it.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR, id))
                }
            }
        }
    }

    suspend fun add(tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val current = trees(app.settings.all())
        val updated = (current.filterNot { it == tree.toString() } + tree.toString()).takeLast(FolderWatch.MAX_FOLDERS)
        for (dropped in current - updated.toSet()) remove(dropped, false)
        app.settings.set("watchTrees", updated.joinToString("\n"))
        schedule(context, true)
    }

    suspend fun remove(tree: String, save: Boolean = true) {
        runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        dao.forget(tree)
        if (save) {
            val left = trees(app.settings.all()) - tree
            app.settings.set("watchTrees", left.joinToString("\n"))
            schedule(context, left.isNotEmpty())
        }
    }

    companion object {
        private const val WORK = "watch-folder"
        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) { manager.cancelUniqueWork(WORK); return }
            val request = PeriodicWorkRequestBuilder<FolderScanWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

class FolderScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val (found, _) = app.watcher.scan()
        if (found > 0 && app.settings.all()["watchNotify"] != "0" && (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                applicationContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)) {
            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("watch", "Нови файлове в Изтегляния", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(applicationContext, 1, Intent(applicationContext, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(7301, NotificationCompat.Builder(applicationContext, "watch").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(APP_TITLE).setContentText("Намерени са $found нови книги в Изтегляния")
                .setContentIntent(open).setAutoCancel(true).build())
        }
        return Result.success()
    }
}
