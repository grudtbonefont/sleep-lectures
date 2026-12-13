package com.grudtbonefont.sleeplectures

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.security.MessageDigest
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

    /** Версия скачанных файлов лекции: hash + время изменения файла (меняется при перекачке). */
    fun localVersion(key: String): String {
        val f = audioFile(key)
        if (!f.exists()) return ""
        return (sp.getString(key, "") ?: "") + "@" + f.lastModified()
    }

    /**
     * Лекцию нужно (пере)скачать, если её нет, если hash в списке изменился
     * или если файлы на устройстве не совпадают с hash (например, раньше скачалась старая версия из кэша CDN).
     */
    fun needsUpdate(l: RemoteLecture): Boolean {
        if (!isDownloaded(l.key)) return true
        if (sp.getString(l.key, null) != l.hash) return true
        if (l.hash.isEmpty()) return false
        return try {
            sha1Of(listOf("audio.mp3", "text.txt", "timings.json").map { File(dir(l.key), it) }) != l.hash
        } catch (e: Exception) { true }
    }

    suspend fun fetchIndex(): LectureIndex = withContext(Dispatchers.IO) {
        val bust = System.currentTimeMillis().toString()
        val bytes = try {
            httpGet(listOf(BASE_URL + "index.json?t=" + bust, API_URL + "index.json?t=" + bust), null) {}
        } catch (e: IOException) {
            // запасной источник, если raw.githubusercontent недоступен
            httpGet(listOf(API_URL + "index.json?t=" + bust), null) {}
        }
        val txt = String(bytes, Charsets.UTF_8)
        val idx = parseIndex(txt)
        indexFile.writeText(txt)
        idx
    }

    /**
     * Скачивает три файла лекции и проверяет их контрольную сумму (hash из index.json).
     * Если CDN отдал старую версию файла, пробует другие адреса / запасной источник.
     * Старые файлы заменяются новыми только после успешной проверки.
     * onProgress получает число скачанных байт в рамках лекции.
     */
    suspend fun download(l: RemoteLecture, onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val target = dir(l.key)
        val tmp = File(root, l.key + ".part")
        val v = URLEncoder.encode(l.hash.ifEmpty { System.currentTimeMillis().toString() }, "UTF-8")
        val bust = System.currentTimeMillis().toString()
        var lastError: Exception? = null
        val plans = listOf(
            { path: String -> listOf(BASE_URL + path + "?v=" + v, API_URL + path + "?v=" + v) },
            { path: String -> listOf(BASE_URL + path + "?v=" + v + "-" + bust) },
            { path: String -> listOf(API_URL + path + "?v=" + v + "-" + bust) },
        )
        for (plan in plans) {
            tmp.deleteRecursively()
            tmp.mkdirs()
            try {
                var done = 0L
                for ((remote, name) in listOf(l.text to "text.txt", l.timings to "timings.json", l.audio to "audio.mp3")) {
                    val base = done
                    httpGet(plan(remote), File(tmp, name)) { n -> onProgress(base + n) }
                    done += File(tmp, name).length()
                }
                val h = sha1Of(listOf("audio.mp3", "text.txt", "timings.json").map { File(tmp, it) })
                if (l.hash.isNotEmpty() && h != l.hash) throw StaleException("сервер отдал устаревшую версию")
                // заменяем каталог: старый переименовываем и удаляем уже после переключения
                target.parentFile?.mkdirs()
                val old = File(root, l.key + ".old")
                old.deleteRecursively()
                if (target.exists() && !target.renameTo(old)) target.deleteRecursively()
                if (!tmp.renameTo(target)) throw IOException("Не удалось сохранить файлы")
                old.deleteRecursively()
                sp.edit().putString(l.key, l.hash).apply()
                return@withContext
            } catch (e: Exception) {
                lastError = e
            }
        }
        tmp.deleteRecursively()
        throw lastError ?: IOException("Не удалось скачать лекцию")
    }

    private class StaleException(msg: String) : IOException(msg)

    private fun sha1Of(files: List<File>): String {
        val md = MessageDigest.getInstance("SHA-1")
        for (f in files) f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { String.format("%02x", it.toInt() and 0xff) }
    }

    fun delete(key: String) {
        dir(key).deleteRecursively()
        sp.edit().remove(key).apply()
    }

    fun loadContent(key: String): LectureContent? = try {
        val d = dir(key)
        LectureContent(key, File(d, "text.txt").readText(), parseTimings(File(d, "timings.json").readText()))
    } catch (e: Exception) { null }

    /** Пробует адреса по очереди; возвращает содержимое, если out == null. */
    private fun httpGet(urls: List<String>, out: File?, progress: (Long) -> Unit): ByteArray {
        var err: Exception? = null
        for (u in urls) {
            try {
                return httpGetOne(u, out, progress) ?: ByteArray(0)
            } catch (e: Exception) {
                err = e
            }
        }
        throw err ?: IOException("Нет адреса")
    }

    private fun httpGetOne(url: String, out: File?, progress: (Long) -> Unit): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
        c.setRequestProperty("Pragma", "no-cache")
        if (url.startsWith(API_URL)) c.setRequestProperty("Accept", "application/vnd.github.raw")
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
        const val API_URL = "https://api.github.com/repos/grudtbonefont/sleep-lectures/contents/lectures/"
    }
}
