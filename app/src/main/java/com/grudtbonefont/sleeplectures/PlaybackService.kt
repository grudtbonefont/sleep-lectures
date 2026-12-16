package com.grudtbonefont.sleeplectures

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File

/**
 * Плеер, который игнорирует паузу/остановку «снаружи» (наушники Bluetooth, система, чужие контроллеры).
 * Пауза и Стоп из самого приложения идут через команды ACTION_PAUSE / ACTION_STOP и разрешены.
 */
class GuardedPlayer(player: Player) : ForwardingPlayer(player) {
    private var allowPause = false

    private inline fun allowed(block: () -> Unit) {
        allowPause = true
        try { block() } finally { allowPause = false }
    }

    fun userPause() = allowed { super.pause() }
    fun userStop() = allowed { super.pause(); super.stop() }

    override fun pause() {
        if (allowPause) super.pause()
    }

    override fun stop() {
        if (allowPause) super.stop()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (!playWhenReady && !allowPause) return
        super.setPlayWhenReady(playWhenReady)
    }
}

class PlaybackService : MediaSessionService() {
    private lateinit var lectureExo: ExoPlayer
    private lateinit var noiseExo: ExoPlayer
    private lateinit var lecturePlayer: GuardedPlayer
    private lateinit var noisePlayer: GuardedPlayer
    private lateinit var lectureSession: MediaSession
    private lateinit var noiseSession: MediaSession
    private var lectureRetries = 0
    private var noiseRetries = 0
    private val handler = Handler(Looper.getMainLooper())
    private var noisyReceiver: BroadcastReceiver? = null

    private val stopCommand = SessionCommand(ACTION_STOP, Bundle.EMPTY)
    private val pauseCommand = SessionCommand(ACTION_PAUSE, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        val prefs = AppPrefs(this)

        // MUSIC (а не SPEECH): на звуки уведомлений ExoPlayer только приглушает звук, а не ставит на паузу.
        // Во время звонка — пауза и автоматическое продолжение после него.
        val lectureAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        lectureExo = ExoPlayer.Builder(this)
            .setAudioAttributes(lectureAttrs, true)
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        lecturePlayer = GuardedPlayer(lectureExo)
        lecturePlayer.repeatMode = Player.REPEAT_MODE_ALL
        lecturePlayer.setPlaybackSpeed(prefs.speed)
        lecturePlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Не перескакиваем на другую лекцию: показываем ошибку и пробуем продолжить этот же файл
                val path = lecturePlayer.currentMediaItem?.localConfiguration?.uri?.path
                val missing = path != null && !File(path).exists()
                showError(
                    if (missing) "Файл лекции не найден. Скачайте лекцию заново в библиотеке."
                    else "Ошибка воспроизведения: " + error.errorCodeName
                )
                if (!missing && lectureRetries < 3 && lecturePlayer.playWhenReady) {
                    lectureRetries++
                    handler.postDelayed({
                        if (lecturePlayer.playbackState == Player.STATE_IDLE && lecturePlayer.mediaItemCount > 0) {
                            lecturePlayer.prepare()
                            lecturePlayer.play()
                        }
                    }, 1000)
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) lectureRetries = 0
            }
        })

        noiseExo = ExoPlayer.Builder(this)
            .setAudioAttributes(lectureAttrs, false) // шум не забирает аудиофокус у лекции
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        noisePlayer = GuardedPlayer(noiseExo)
        noisePlayer.repeatMode = Player.REPEAT_MODE_ONE
        noisePlayer.volume = prefs.noiseVolume
        noisePlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                showError("Ошибка фонового шума: " + error.errorCodeName)
                if (noiseRetries < 3 && noisePlayer.playWhenReady) {
                    noiseRetries++
                    handler.postDelayed({
                        if (noisePlayer.playbackState == Player.STATE_IDLE && noisePlayer.mediaItemCount > 0) {
                            noisePlayer.prepare()
                            noisePlayer.play()
                        }
                    }, 1000)
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) noiseRetries = 0
            }
        })

        // Подключение/отключение наушников: продолжаем играть (приложение для сна).
        noisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) handler.postDelayed({ resumeIfIntended() }, 300)
            }
        }
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))

        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cb = Callback()
        lectureSession = MediaSession.Builder(this, lecturePlayer)
            .setId("lectures").setCallback(cb).setSessionActivity(pi).build()
        noiseSession = MediaSession.Builder(this, noisePlayer)
            .setId("noise").setCallback(cb).setSessionActivity(pi).build()

        val stopButton = CommandButton.Builder()
            .setDisplayName("Стоп")
            .setIconResId(R.drawable.ic_stop)
            .setSessionCommand(stopCommand)
            .build()
        lectureSession.setCustomLayout(ImmutableList.of(stopButton))
        noiseSession.setCustomLayout(ImmutableList.of(stopButton))

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationIdProvider { session -> if (session.id == "noise") 1002 else 1001 }
                .build()
        )
    }

    private fun showError(msg: String) {
        handler.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }
    }

    /** Если плеер должен играть, но оказался на паузе/остановлен не пользователем — продолжаем. */
    private fun resumeIfIntended() {
        for (p in listOf(lecturePlayer, noisePlayer)) {
            if (p.mediaItemCount == 0) continue
            if (p.playbackState == Player.STATE_IDLE && p.playWhenReady) p.prepare()
            if (p.playWhenReady && !p.isPlaying && p.playbackState != Player.STATE_ENDED) p.play()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession =
        if (controllerInfo.connectionHints.getBoolean(HINT_NOISE, false)) noiseSession else lectureSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Приложение смахнули из недавних: продолжаем играть, если что-то играет.
        if (!lecturePlayer.playWhenReady && !noisePlayer.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        noisyReceiver?.let { runCatching { unregisterReceiver(it) } }
        lectureSession.release()
        noiseSession.release()
        lecturePlayer.release()
        noisePlayer.release()
        super.onDestroy()
    }

    private fun resolve(item: MediaItem): MediaItem {
        val id = item.mediaId
        val uri: Uri = when {
            id.startsWith("noise|") -> {
                val res = when (id.substringAfter("noise|")) {
                    AppPrefs.NOISE_WHITE -> R.raw.noise_white
                    AppPrefs.NOISE_BROWN -> R.raw.noise_brown
                    else -> R.raw.noise_rain
                }
                Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                    .authority(packageName).path(res.toString()).build()
            }
            id.startsWith("q|") -> {
                // mediaId = "q|uid|subject/lecture|версия"; ключ — только третья часть
                val key = id.split("|").getOrNull(2) ?: return item
                Uri.fromFile(File(filesDir, "lectures/$key/audio.mp3"))
            }
            else -> item.localConfiguration?.uri ?: return item
        }
        return item.buildUpon().setUri(uri).build()
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(stopCommand).add(pauseCommand).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(cmds)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
            val p = session.player as? GuardedPlayer
            when (customCommand.customAction) {
                ACTION_STOP -> p?.userStop()
                ACTION_PAUSE -> p?.userPause()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Команды паузы/остановки от наушников (Bluetooth/AVRCP) и системы игнорируем: играет до «Стоп». */
        override fun onPlayerCommandRequest(
            session: MediaSession, controller: MediaSession.ControllerInfo, playerCommand: Int
        ): Int {
            if ((playerCommand == Player.COMMAND_PLAY_PAUSE || playerCommand == Player.COMMAND_STOP) &&
                controller.controllerVersion == MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION &&
                controller.packageName != packageName
            ) return SessionResult.RESULT_INFO_SKIPPED
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        override fun onMediaButtonEvent(
            session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent
        ): Boolean {
            @Suppress("DEPRECATION")
            val ke = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
            val p = session.player
            return when (ke.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> true
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK ->
                    p.playWhenReady && p.playbackState != Player.STATE_IDLE
                else -> false
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map { resolve(it) }.toMutableList())
    }

    companion object {
        const val ACTION_STOP = "sleeplectures.STOP"
        const val ACTION_PAUSE = "sleeplectures.PAUSE"
        const val HINT_NOISE = "noise"
    }
}
