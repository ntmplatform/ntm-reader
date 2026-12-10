package bg.krasimira.reader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import okhttp3.Response
import java.io.File
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object CatalogQueue {
    const val TAG = "catalog-download"
    private val lock = Mutex()
    data class Source(val url: String, val id: String, val title: String, val author: String, val cover: String)

    suspend fun add(context: Context, source: Source): UUID = lock.withLock {
        val manager = WorkManager.getInstance(context)
        val current = manager.getWorkInfosByTagFlow(TAG).first().filter { !it.state.isFinished }
        val tag = urnTag(source.id)
        current.firstOrNull { tag in it.tags }?.let { return@withLock it.id }
        require(current.size < 10) { "Опашката вече съдържа 10 книги." }
        val download = OneTimeWorkRequestBuilder<CatalogDownloadWorker>().addTag(TAG)
            .addTag(tag).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("url" to source.url, "urn" to source.id, "title" to source.title,
                "author" to source.author, "cover" to source.cover)).build()
        manager.enqueueUniqueWork(tag, ExistingWorkPolicy.KEEP, download).await()
        manager.getWorkInfosForUniqueWorkFlow(tag).first().firstOrNull { !it.state.isFinished }?.id ?: download.id
    }

    fun urnTag(urn: String): String = "catalog:" + MessageDigest.getInstance("SHA-256")
        .digest(urn.toByteArray()).joinToString("") { "%02x".format(it) }
}

class CatalogDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app get() = applicationContext.app
    private val title get() = inputData.getString("title").orEmpty().ifBlank { "Книга" }
    private val urn get() = inputData.getString("urn").orEmpty()
    private val gateKey get() = "opds-wait:${CatalogQueue.urnTag(urn)}"

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val url = inputData.getString("url") ?: return@withContext Result.failure()
        val previous = app.library.dao.byUrn(urn)
        if (previous != null) return@withContext Result.success(workDataOf("book" to previous.id, "duplicate" to true))
        val notBefore = app.settings.all()[gateKey]?.toLongOrNull() ?: 0L
        if (System.currentTimeMillis() < notBefore) return@withContext Result.retry()
        val directory = File(app.filesDir, "catalog-staging").apply { mkdirs() }
        val staging = File(directory, CatalogQueue.urnTag(urn).substringAfter(':') + ".download")
        val tag = File(staging.path + ".etag")
        val earlier = staging.length()
        var completed = false
        try {
            setForeground(notification(0, 0))
            val scope = currentCoroutineContext()
            val resume = tag.takeIf { it.isFile }?.readText().orEmpty().takeIf { earlier > 0 && it.startsWith('"') }
            app.opds.get(url, attempts = runAttemptCount, download = true, range = if (resume != null) earlier else null,
                ifRange = resume) { response ->
                val partial = response.code == 206
                require(!partial || earlier > 0 && response.header("Content-Range")?.startsWith("bytes $earlier-") == true) {
                    "Невалидно продължение на изтеглянето."
                }
                response.header("ETag")?.let(tag::writeText)
                val body = requireNotNull(response.body)
                if (body.contentType()?.toString().orEmpty().contains("html", true) ||
                    (!partial && !Opds.validDownload(response.request.url.toString(), body.contentType()?.toString().orEmpty(),
                        response.peekBody(1024).bytes()))) error("Изтегленият файл не е валидна книга.")
                var received = if (partial) earlier else 0L
                val total = body.contentLength().takeIf { it > 0 }?.plus(received) ?: -1
                require(total <= directory.usableSpace - 8_000_000) { "Недостатъчно свободно място." }
                val input = body.byteStream()
                var reported = 0L
                java.io.FileOutputStream(staging, partial).buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        scope.ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        require(directory.usableSpace > 8_000_000) { "Недостатъчно свободно място." }
                        output.write(buffer, 0, size)
                        received += size
                        if (received - reported >= 512 * 1024) {
                            reported = received
                            setProgressAsync(workDataOf("done" to received, "total" to total))
                            setForegroundAsync(notification(received, total))
                        }
                    }
                }
            }
            val name = URI(url).path.substringAfterLast('/').ifBlank { "Книга.epub" }
            val result = staging.inputStream().buffered().use {
                val probe = ByteArray(1024)
                var length = 0
                while (length < probe.size) {
                    val count = it.read(probe, length, probe.size - length)
                    if (count < 0) break
                    length += count
                }
                val magic = probe.copyOf(length)
                require(Opds.validDownload(url, "", magic)) { "Изтегленият файл не е валидна книга." }
                if (name.endsWith(".zip") || name.endsWith(".epub")) java.util.zip.ZipFile(staging).use { zip ->
                    require(zip.size() > 0) { "Архивът на книгата е празен." }
                }
                staging.inputStream().use { input ->
                    app.library.import(name, staging.length(), input, LibraryRepository.Metadata(
                        urn, title, inputData.getString("author").orEmpty(), inputData.getString("cover").orEmpty()))
                }
            }
            completed = true
            app.settings.set(gateKey, "")
            Result.success(workDataOf("book" to result.book.id, "duplicate" to result.duplicate))
        } catch (e: CancellationException) { throw e }
        catch (e: OpdsFailure) {
            when (e.kind) {
                OpdsFailure.Kind.CHALLENGE -> Result.failure(workDataOf("challenge" to e.url, "reason" to e.message))
                OpdsFailure.Kind.RATE_LIMIT -> {
                    app.settings.set(gateKey, (System.currentTimeMillis() + e.retrySeconds * 1000).toString())
                    setProgress(workDataOf("reason" to e.message))
                    Result.retry()
                }
                OpdsFailure.Kind.OFFLINE -> Result.retry()
                OpdsFailure.Kind.INVALID -> {
                    completed = true
                    Result.failure(workDataOf("reason" to e.message))
                }
            }
        } catch (e: Exception) {
            completed = true
            Result.failure(workDataOf("reason" to (e.message ?: "Неуспешно изтегляне.").take(200)))
        } finally {
            if (completed) { staging.delete(); tag.delete() }
        }
    }

    private fun notification(done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("catalog", "Изтегляне на книги", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(applicationContext, 0, Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
        val builder = NotificationCompat.Builder(applicationContext, "catalog").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(APP_TITLE).setContentText("Изтегляне: $title").setProgress(100, percent, total <= 0)
            .setOngoing(true).setContentIntent(open).addAction(0, "Отказ", cancel).setOnlyAlertOnce(true)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ForegroundInfo(id.hashCode(), builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id.hashCode(), builder.build())
    }
}
