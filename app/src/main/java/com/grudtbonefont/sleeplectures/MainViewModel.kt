package com.grudtbonefont.sleeplectures

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UpdateUi(val running: Boolean = false, val progress: Float = 0f, val label: String = "", val message: String = "")
data class PlayerUi(
    val connected: Boolean = false,
    val playing: Boolean = false,
    val active: Boolean = false,
    val index: Int = -1,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val currentKey: String? = null,
)
data class NoiseUi(val on: Boolean = false, val type: String = AppPrefs.NOISE_RAIN, val volume: Float = 0.4f)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = AppPrefs(app)
    val repo = LectureRepository(app)

    val index = MutableStateFlow(repo.cachedIndex())
    val downloadVersion = MutableStateFlow(0)
    val update = MutableStateFlow(UpdateUi())
    val queue = MutableStateFlow(prefs.queue)
    val player = MutableStateFlow(PlayerUi())
    val speed = MutableStateFlow(prefs.speed)
    val noise = MutableStateFlow(NoiseUi(false, prefs.noiseType, prefs.noiseVolume))
    val content = MutableStateFlow<LectureContent?>(null)
    val expanded = MutableStateFlow<Set<String>>(emptySet())

    private var controller: MediaController? = null
    private var noiseController: MediaController? = null
    private val futures = mutableListOf<ListenableFuture<MediaController>>()
    private var lastSave = 0L

    init {
        index.value?.subjects?.let { s -> expanded.value = s.map { it.id }.toSet() }
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val f1 = MediaController.Builder(app, token).buildAsync()
        val f2 = MediaController.Builder(app, token)
            .setConnectionHints(Bundle().apply { putBoolean(PlaybackService.HINT_NOISE, true) }).buildAsync()
        futures += f1; futures += f2
        val exec = ContextCompat.getMainExecutor(app)
        f1.addListener({ runCatching { f1.get() }.getOrNull()?.let { controller = it; onConnected(it) } }, exec)
        f2.addListener({ noiseController = runCatching { f2.get() }.getOrNull() }, exec)
        viewModelScope.launch { pollLoop() }
    }

    private fun onConnected(c: MediaController) {
        c.setPlaybackSpeed(prefs.speed)
        c.repeatMode = Player.REPEAT_MODE_ALL
        syncPlayer(restore = true)
    }

    private fun mediaItem(e: QueueEntry): MediaItem {
        val title = titleOf(e.key)
        return MediaItem.Builder()
            // версия файла в mediaId: после перекачки лекции элемент считается новым и открывается заново
            .setMediaId("q|" + e.uid + "|" + e.key + "|" + repo.localVersion(e.key))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(subjectOf(e.key))
                .setDisplayTitle(title).build())
            .build()
    }

    fun lecture(key: String): RemoteLecture? = index.value?.lectures?.firstOrNull { it.key == key }
    fun titleOf(key: String) = lecture(key)?.title ?: key.substringAfter('/')
    fun subjectOf(key: String) = lecture(key)?.subject ?: key.substringBefore('/')

    private fun syncPlayer(restore: Boolean) {
        val c = controller ?: return
        val items = queue.value.map { mediaItem(it) }
        val have = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        val want = items.map { it.mediaId }
        if (have == want) return
        if (want.isEmpty()) { stopCmd(c); c.clearMediaItems(); return }
        val idx = if (restore) prefs.queueIndex.coerceIn(0, want.size - 1) else c.currentMediaItemIndex.coerceIn(0, want.size - 1)
        var pos = if (restore) prefs.queuePosition else c.currentPosition
        // если сменилась версия файла текущей лекции (новая озвучка) — начинаем её сначала
        if (!restore && have.getOrNull(idx) != want.getOrNull(idx)) pos = 0L
        val wasIdle = c.playbackState == Player.STATE_IDLE
        c.setMediaItems(items, idx, pos)
        if (!wasIdle || restore) c.prepare()
    }

    /** После скачивания новых версий лекций пересобираем очередь в плеере, чтобы открылись новые файлы. */
    private fun reloadUpdated(keys: Set<String>) {
        if (keys.isEmpty()) return
        for (k in keys) if (content.value?.key == k) content.value = null
        val k = content.value?.key ?: player.value.currentKey
        if (k != null && k in keys) {
            loadingKey = null
            viewModelScope.launch {
                val c = withContext(Dispatchers.IO) { repo.loadContent(k) }
                content.value = c ?: LectureContent(k, "", Timings(0, emptyList(), emptyList()))
            }
        }
        if (queue.value.any { it.key in keys }) syncPlayer(restore = false)
    }

    private suspend fun pollLoop() {
        while (true) {
            val c = controller
            if (c != null) {
                val idx = c.currentMediaItemIndex
                val key = c.currentMediaItem?.mediaId?.split("|")?.getOrNull(2)
                val ui = PlayerUi(
                    connected = true,
                    playing = c.isPlaying,
                    active = c.playWhenReady && c.playbackState != Player.STATE_IDLE,
                    index = if (c.mediaItemCount > 0) idx else -1,
                    positionMs = c.currentPosition,
                    durationMs = c.duration.takeIf { it > 0 } ?: (key?.let { lecture(it)?.durationMs } ?: 0L),
                    currentKey = key,
                )
                player.value = ui
                if (key != content.value?.key) loadContent(key)
                val now = System.currentTimeMillis()
                if (ui.playing && now - lastSave > 3000 && ui.index >= 0) {
                    lastSave = now
                    prefs.queueIndex = ui.index
                    prefs.queuePosition = ui.positionMs
                }
            }
            noiseController?.let { n ->
                val on = n.playWhenReady && n.playbackState != Player.STATE_IDLE
                if (on != noise.value.on) noise.value = noise.value.copy(on = on)
            }
            delay(if (player.value.playing) 50 else 250)
        }
    }

    private var loadingKey: String? = null
    private fun loadContent(key: String?) {
        if (key == null) { content.value = null; return }
        if (loadingKey == key) return
        loadingKey = key
        viewModelScope.launch {
            val c = withContext(Dispatchers.IO) { repo.loadContent(key) }
            content.value = c ?: LectureContent(key, "", Timings(0, emptyList(), emptyList()))
            loadingKey = null
        }
    }

    // ------------------------------------------------ библиотека
    fun refresh() {
        if (update.value.running) return
        viewModelScope.launch {
            update.value = UpdateUi(true, 0f, "Загрузка списка лекций…")
            try {
                val idx = repo.fetchIndex()
                index.value = idx
                expanded.value = expanded.value + idx.subjects.map { it.id }
                val before = idx.lectures.associate { it.key to repo.localVersion(it.key) }
                val todo = idx.lectures.filter { repo.needsUpdate(it) }
                val total = todo.sumOf { it.sizeBytes }.coerceAtLeast(1)
                var done = 0L
                todo.forEachIndexed { i, l ->
                    val label = "Скачивание " + (i + 1) + " из " + todo.size + ": " + l.title
                    update.value = UpdateUi(true, done.toFloat() / total, label)
                    val base = done
                    repo.download(l) { n -> update.value = UpdateUi(true, ((base + n).toFloat() / total).coerceAtMost(1f), label) }
                    done += l.sizeBytes
                    downloadVersion.value++
                    if (content.value?.key == l.key) loadContent(l.key)
                }
                reloadUpdated(idx.lectures.filter { before[it.key] != repo.localVersion(it.key) }.map { it.key }.toSet())
                update.value = UpdateUi(false, 1f, "", if (todo.isEmpty()) "Всё актуально" else "Скачано лекций: " + todo.size)
            } catch (e: Exception) {
                update.value = UpdateUi(false, 0f, "", "Ошибка загрузки: " + (e.message ?: e.javaClass.simpleName) +
                        ". Проверьте интернет (может понадобиться VPN для GitHub).")
            }
            downloadVersion.value++
        }
    }

    fun downloadOne(l: RemoteLecture) {
        if (update.value.running) return
        viewModelScope.launch {
            val label = "Скачивание: " + l.title
            update.value = UpdateUi(true, 0f, label)
            try {
                val before = repo.localVersion(l.key)
                repo.download(l) { n -> update.value = UpdateUi(true, (n.toFloat() / l.sizeBytes.coerceAtLeast(1)).coerceAtMost(1f), label) }
                if (before != repo.localVersion(l.key)) reloadUpdated(setOf(l.key))
                update.value = UpdateUi(false, 1f, "", "Скачано: " + l.title)
            } catch (e: Exception) {
                update.value = UpdateUi(false, 0f, "", "Ошибка: " + (e.message ?: ""))
            }
            downloadVersion.value++
        }
    }

    fun deleteLecture(l: RemoteLecture) {
        val positions = queue.value.withIndex().filter { it.value.key == l.key }.map { it.index }
        positions.reversed().forEach { removeAt(it) }
        repo.delete(l.key)
        downloadVersion.value++
    }

    // ------------------------------------------------ очередь
    private fun saveQueue() { prefs.queue = queue.value }

    fun addToQueue(l: RemoteLecture): Boolean {
        if (!repo.isDownloaded(l.key)) return false
        val e = QueueEntry(prefs.nextUid(), l.key)
        queue.value = queue.value + e
        saveQueue()
        controller?.let { c ->
            c.addMediaItem(mediaItem(e))
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
        } ?: syncPlayer(false)
        return true
    }

    fun removeAt(i: Int) {
        if (i !in queue.value.indices) return
        queue.value = queue.value.toMutableList().also { it.removeAt(i) }
        saveQueue()
        controller?.let { c -> if (i < c.mediaItemCount) c.removeMediaItem(i); syncPlayer(false) }
    }

    fun move(i: Int, delta: Int) {
        val j = i + delta
        val q = queue.value.toMutableList()
        if (i !in q.indices || j !in q.indices) return
        val t = q[i]; q[i] = q[j]; q[j] = t
        queue.value = q
        saveQueue()
        controller?.let { c -> c.moveMediaItem(i, j); syncPlayer(false) }
    }

    fun clearQueue() {
        queue.value = emptyList()
        saveQueue()
        controller?.let { stopCmd(it); it.clearMediaItems() }
    }

    // ------------------------------------------------ плеер
    private fun ensurePrepared(c: MediaController) {
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    fun playIndex(i: Int) {
        val c = controller ?: return
        if (i !in 0 until c.mediaItemCount) return
        c.seekTo(i, 0)
        ensurePrepared(c)
        c.play()
    }

    fun playPause() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        if (c.playWhenReady && c.playbackState != Player.STATE_IDLE) pauseCmd(c) else { ensurePrepared(c); c.play() }
    }

    fun stop() {
        val c = controller ?: return
        prefs.queueIndex = c.currentMediaItemIndex
        prefs.queuePosition = c.currentPosition
        stopCmd(c)
    }

    private fun pauseCmd(c: MediaController) {
        c.sendCustomCommand(SessionCommand(PlaybackService.ACTION_PAUSE, Bundle.EMPTY), Bundle.EMPTY)
    }

    private fun stopCmd(c: MediaController) {
        c.sendCustomCommand(SessionCommand(PlaybackService.ACTION_STOP, Bundle.EMPTY), Bundle.EMPTY)
    }

    fun next() { controller?.let { if (it.mediaItemCount > 0) it.seekToNextMediaItem() } }
    fun prev() {
        controller?.let { c ->
            if (c.mediaItemCount == 0) return
            if (c.currentPosition > 3000) c.seekTo(0) else c.seekToPreviousMediaItem()
        }
    }
    fun seekBy(ms: Long) {
        controller?.let { c ->
            val d = c.duration
            var p = c.currentPosition + ms
            if (d > 0) p = p.coerceAtMost(d - 500)
            c.seekTo(p.coerceAtLeast(0))
        }
    }
    fun seekTo(ms: Long) { controller?.seekTo(ms.coerceAtLeast(0)) }

    fun setSpeed(v: Float) {
        val s = (Math.round(v * 20f) / 20f).coerceIn(0.5f, 2.0f)
        speed.value = s
        prefs.speed = s
        controller?.setPlaybackSpeed(s)
    }

    // ------------------------------------------------ фоновый шум
    private fun startNoise(type: String) {
        val n = noiseController ?: return
        n.setMediaItem(
            MediaItem.Builder().setMediaId("noise|$type")
                .setMediaMetadata(MediaMetadata.Builder().setTitle("Фоновый шум").setArtist(AppPrefs.noiseName(type)).build())
                .build()
        )
        n.repeatMode = Player.REPEAT_MODE_ONE
        n.volume = noise.value.volume
        n.prepare()
        n.play()
    }

    fun setNoiseOn(on: Boolean) {
        val n = noiseController ?: return
        if (on) startNoise(noise.value.type) else { stopCmd(n); n.clearMediaItems() }
        noise.value = noise.value.copy(on = on)
    }

    fun setNoiseType(t: String) {
        prefs.noiseType = t
        noise.value = noise.value.copy(type = t)
        if (noise.value.on) startNoise(t)
    }

    fun setNoiseVolume(v: Float) {
        val vol = v.coerceIn(0f, 1f)
        prefs.noiseVolume = vol
        noise.value = noise.value.copy(volume = vol)
        noiseController?.volume = vol
    }

    override fun onCleared() {
        futures.forEach { MediaController.releaseFuture(it) }
        super.onCleared()
    }
}
