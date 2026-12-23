package com.chapterpulse.player.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.chapterpulse.player.MainActivity
import com.chapterpulse.player.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 基于 AndroidX Media3 的原生后台播放服务：
 * - 自动托管前台通知栏、锁屏控件、蓝牙与耳机线控；
 * - 完整实现 MediaSession.Callback.onAddMediaItems，还原经 Binder IPC 传输的音频 URI；
 * - 拔出/断开耳机自动暂停（HandleAudioBecomingNoisy）；
 * - 惰性安全绑定原生 AudioEffectManager 音效链。
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    companion object {
        @Volatile
        internal var activePlayer: ExoPlayer? = null
            private set
    }

    private var mediaSession: MediaSession? = null
    private val audioEffectManager = AudioEffectManager()
    private val serviceExceptionHandler = CoroutineExceptionHandler { _, _ ->
        // Guard background DSP coroutines so non-fatal audio effect issues never crash playback
    }
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + serviceExceptionHandler,
    )

    override fun onCreate() {
        super.onCreate()

        // Use a dedicated monochrome vector icon for notification compatibility across Android 8-15 OEMs
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(R.drawable.ic_notification_music)
        }
        setMediaNotificationProvider(notificationProvider)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        activePlayer = player

        player.addListener(
            object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId > 0) {
                        serviceScope.launch(Dispatchers.Default) {
                            runCatching { audioEffectManager.attachToSession(audioSessionId) }
                        }
                    }
                }
            },
        )

        val initialSessionId = player.audioSessionId
        if (initialSessionId != C.AUDIO_SESSION_ID_UNSET && initialSessionId > 0) {
            serviceScope.launch(Dispatchers.Default) {
                runCatching { audioEffectManager.attachToSession(initialSessionId) }
            }
        }

        serviceScope.launch(Dispatchers.Default) {
            AudioEffectBridge.config.collectLatest { config ->
                runCatching { audioEffectManager.applyConfig(config) }
            }
        }

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val sessionCallback = object : MediaSession.Callback {
            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>,
            ): ListenableFuture<MutableList<MediaItem>> {
                val resolved = mediaItems.map { item ->
                    val uri = item.localConfiguration?.uri
                        ?: item.requestMetadata.mediaUri
                        ?: item.mediaId
                            .takeIf { it.startsWith("content://") || it.startsWith("file://") }
                            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                    if (uri != null) {
                        item.buildUpon().setUri(uri).build()
                    } else {
                        item
                    }
                }.toMutableList()
                return Futures.immediateFuture(resolved)
            }
        }

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityIntent)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        activePlayer = null
        serviceScope.cancel()
        audioEffectManager.release()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
