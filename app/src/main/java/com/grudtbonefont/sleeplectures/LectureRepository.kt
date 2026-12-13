package com.grudtbonefont.sleeplectures

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class LectureRepository(private val ctx: Context) {
    private val root = File(ctx.filesDir, "lectures")
    private val indexFile = File(ctx.filesDir, "index.json")
    private val sp = ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE)

    fun cachedIndex(): LectureIndex? =
        if (indexFile.exists()) runCatching { parseIndex(indexFile.readText()) }.getOrNull() else null

    fun dir(key: String) = File(root, key)
    fun audioFile(key: String) = File(dir(key), "audio.mp3")

    fun isDownloaded(key: String): Boolean {
        val d = dir(key)
        return File(d, "audio.mp3").exists() && File(d, "text.txt").exists() && File(d, "timings.json").exists()
    }

    fun needsUpdate(l: RemoteLecture) = !isDownloaded(l.key) || sp.getString(l.key, null) != l.hash

    suspend fun fetchIndex(): LectureIndex = withContext(Dispatchers.IO) {
        val bytes = httpGet(BASE_URL + "index.json?t=" + System.currentTimeMillis(), null) {}
        val txt = String(bytes!!, Charsets.UTF_8)
        val idx = parseIndex(txt)
        indexFile.writeText(txt)
        idx
    }

    /** Скачивает три файла лекции. onProgress получает число скачанных байт в рамках лекции. */
    suspend fun download(l: RemoteLecture, onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val target = dir(l.key)
        val tmp = File(root, l.key + ".part")
        tmp.deleteRecursively()
        tmp.mkdirs()
        var done = 0L
        for ((remote, name) in listOf(l.text to "text.txt", l.timings to "timings.json", l.audio to "audio.mp3")) {
            val base = done
            httpGet(BASE_URL + remote, File(tmp, name)) { n -> onProgress(base + n) }
            done += File(tmp, name).length()
        }
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!tmp.renameTo(target)) throw IOException("Не удалось сохранить файлы")
        sp.edit().putString(l.key, l.hash).apply()
    }

    fun delete(key: String) {
        dir(key).deleteRecursively()
        sp.edit().remove(key).apply()
    }

    fun loadContent(key: String): LectureContent? = try {
        val d = dir(key)
        LectureContent(key, File(d, "text.txt").readText(), parseTimings(File(d, "timings.json").readText()))
    } catch (e: Exception) { null }

    private fun httpGet(url: String, out: File?, progress: (Long) -> Unit): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP " + c.responseCode)
            c.inputStream.use { input ->
                if (out == null) return input.readBytes()
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        total += n
                        if (total - lastReport > 32 * 1024) { progress(total); lastReport = total }
                    }
                    progress(total)
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val BASE_URL = "https://raw.githubusercontent.com/grudtbonefont/sleep-lectures/main/lectures/"
    }
}
