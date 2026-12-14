package app.lanotify.adv.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetch-once, disk-backed cache for LaMetric icon previews.
 *
 * Lookup order: memory → disk (`cacheDir/lametric-icons/`) → network
 * (downloaded once, written atomically via a temp file, then reused offline).
 * Failures are not cached, so a later attempt retries the download.
 */
class IconCache(context: Context) {

    private val cacheDir: File = File(context.applicationContext.cacheDir, "lametric-icons")
        .apply { mkdirs() }

    private val memory = ConcurrentHashMap<String, Bitmap>()

    suspend fun load(rawCode: String?): Bitmap? {
        val code = IconUrls.normalizedCode(rawCode) ?: return null
        memory[code]?.let { return it }
        return withContext(Dispatchers.IO) {
            synchronized(lockFor(code)) {
                memory[code]?.let { return@synchronized it }
                val fromDisk = decodeFile(cacheFile(code))
                if (fromDisk != null) {
                    memory[code] = fromDisk
                    return@synchronized fromDisk
                }
                val downloaded = download(code)
                if (downloaded != null) memory[code] = downloaded
                downloaded
            }
        }
    }

    private val locks = ConcurrentHashMap<String, Any>()
    private fun lockFor(code: String): Any = locks.computeIfAbsent(code) { Any() }

    private fun cacheFile(code: String): File = File(cacheDir, "$code.png")

    private fun decodeFile(file: File): Bitmap? {
        if (!file.isFile || file.length() == 0L) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    private fun download(code: String): Bitmap? {
        val url = IconUrls.previewUrl(code) ?: return null
        var connection: HttpURLConnection? = null
        val tmp = File(cacheDir, "$code.png.tmp-${System.nanoTime()}")
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LANotifyAdv/0.1 Android")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = connection.inputStream.use { input ->
                val data = input.readBytes()
                if (data.size > MAX_BYTES) throw IllegalStateException("icon too large: ${data.size}")
                data
            }
            tmp.writeBytes(bytes)
            val target = cacheFile(code)
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) return null
            }
            BitmapFactory.decodeFile(target.absolutePath)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
            connection?.disconnect()
        }
    }

    private companion object {
        const val MAX_BYTES = 512 * 1024
    }
}
