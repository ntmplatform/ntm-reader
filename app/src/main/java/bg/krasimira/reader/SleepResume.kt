package bg.krasimira.reader

import android.content.Context

internal data class SleepResume(
    val bookId: String,
    val charOffset: Int,
    val chunkIndex: Int,
    val offsetMs: Long,
    val positionMs: Long,
    val durationMs: Long,
    val stoppedAt: Long,
) {
    fun encode(): String = listOf(bookId, charOffset, chunkIndex, offsetMs, positionMs, durationMs, stoppedAt).joinToString("\n")

    companion object {
        fun decode(raw: String?): SleepResume? {
            val parts = raw?.split("\n") ?: return null
            if (parts.size != 7 || parts[0].isBlank()) return null
            val numbers = parts.drop(1).map { it.toLongOrNull() ?: return null }
            if (numbers.any { it < 0 } || numbers[0] > Int.MAX_VALUE || numbers[1] > Int.MAX_VALUE) return null
            return SleepResume(parts[0], numbers[0].toInt(), numbers[1].toInt(), numbers[2], numbers[3], numbers[4], numbers[5])
        }
    }
}

internal interface SleepResumeStorage {
    fun read(): String?
    fun write(raw: String)
    fun clear()
}

internal class SleepResumeStore(private val storage: SleepResumeStorage) {
    fun save(event: SleepResume) = storage.write(event.encode())
    fun load(): SleepResume? = SleepResume.decode(storage.read())
    fun clear() = storage.clear()
}

internal class PrefsSleepResumeStorage(context: Context) : SleepResumeStorage {
    private val prefs = context.getSharedPreferences("krasimira_sleep", Context.MODE_PRIVATE)
    override fun read(): String? = prefs.getString(KEY, null)
    override fun write(raw: String) { prefs.edit().putString(KEY, raw).commit() }
    override fun clear() { if (prefs.contains(KEY)) prefs.edit().remove(KEY).commit() }
    private companion object { const val KEY = "event" }
}
