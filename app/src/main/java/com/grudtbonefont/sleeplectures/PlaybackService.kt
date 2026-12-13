package com.grudtbonefont.sleeplectures

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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

class PlaybackService : MediaSessionService() {
    private lateinit var lecturePlayer: ExoPlayer
    private lateinit var noisePlayer: ExoPlayer
    private lateinit var lectureSession: MediaSession
    private lateinit var noiseSession: MediaSession
    private var errorsInRow = 0

    private val stopCommand = SessionCommand(ACTION_STOP, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        val prefs = AppPrefs(this)

        // MUSIC (а не SPEECH): на звуки уведомлений ExoPlayer только приглушает звук, а не ставит на паузу.
        // Во время звонка — пауза и автоматическое продолжение после него.
        val lectureAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        lecturePlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(lectureAttrs, true)
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        lecturePlayer.repeatMode = Player.REPEAT_MODE_ALL
        lecturePlayer.setPlaybackSpeed(prefs.speed)
        lecturePlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Пропускаем битый файл и идём дальше по очереди
                errorsInRow++
                if (errorsInRow < lecturePlayer.mediaItemCount.coerceAtLeast(1) && lecturePlayer.mediaItemCount > 1) {
                    lecturePlayer.seekToNextMediaItem()
                    lecturePlayer.prepare()
                    lecturePlayer.play()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) errorsInRow = 0
            }
        })

        noisePlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(lectureAttrs, false) // шум не забирает аудиофокус у лекции
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        noisePlayer.repeatMode = Player.REPEAT_MODE_ONE
        noisePlayer.volume = prefs.noiseVolume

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

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession =
        if (controllerInfo.connectionHints.getBoolean(HINT_NOISE, false)) noiseSession else lectureSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Приложение смахнули из недавних: продолжаем играть, если что-то играет.
        if (!lecturePlayer.playWhenReady && !noisePlayer.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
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
                val key = id.split("|").drop(2).take(2).joinToString("|")
                Uri.fromFile(File(filesDir, "lectures/$key/audio.mp3"))
            }
            else -> item.localConfiguration?.uri ?: return item
        }
        return item.buildUpon().setUri(uri).build()
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(stopCommand).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(cmds)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_STOP) {
                session.player.pause()
                session.player.stop()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map { resolve(it) }.toMutableList())
    }

    companion object {
        const val ACTION_STOP = "sleeplectures.STOP"
        const val HINT_NOISE = "noise"
    }
}
