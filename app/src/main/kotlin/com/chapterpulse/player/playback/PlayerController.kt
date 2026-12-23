package com.chapterpulse.player.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.chapterpulse.core.model.PlayMode
import com.chapterpulse.core.model.SleepTimerState
import com.chapterpulse.core.timer.SleepTimerAction
import com.chapterpulse.core.timer.SleepTimerController
import com.chapterpulse.player.data.AudioTrack
import com.chapterpulse.player.data.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackSnapshot(
    val queue: List<AudioTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val playMode: PlayMode = PlayMode.SEQUENTIAL,
    val sleepTimer: SleepTimerState = SleepTimerState(),
) {
    val currentTrack: AudioTrack?
        get() = queue.getOrNull(currentIndex)
}

/**
 * 播放器状态桥接控制器：
 * - 连接后台 Media3 MediaSessionService；
 * - 驱动高频（250ms）歌词同步进度流与断点续播落盘；
 * - 精准执行定时关闭状态机（含「等待当前章节播放完毕后再暂停」与音量柔和淡出）。
 */
class PlayerController(
    private val context: Context,
    private val preferencesRepository: PreferencesRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var tickerJob: Job? = null
    private val sleepTimerController = SleepTimerController(fadeOutDurationMs = 3_000L)

    private var lastSavedTickMs = 0L

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    fun connect() {
        if (controller != null) return
        scope.launch {
            runCatching {
                val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
                val mediaController = MediaController.Builder(context, token).buildAsync().await()
                controller = mediaController
                attachListener(mediaController)
                syncFromController(mediaController)
                startTicker()
            }
        }
    }

    private fun attachListener(mc: MediaController) {
        mc.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncFromController(mc)
                    if (!isPlaying) {
                        persistCurrentProgress()
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    syncFromController(mc)
                    if (playbackState == Player.STATE_ENDED) {
                        handleNaturalTrackEnd(mc, autoAdvancedToNext = false)
                    }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    syncFromController(mc)
                    val isNaturalEnd = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                    if (isNaturalEnd) {
                        handleNaturalTrackEnd(mc, autoAdvancedToNext = true)
                    } else {
                        persistCurrentProgress()
                    }
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    syncFromController(mc)
                }

                override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                    syncFromController(mc)
                }
            },
        )
    }

    private fun handleNaturalTrackEnd(mc: MediaController, autoAdvancedToNext: Boolean) {
        if (sleepTimerController.onTrackCompleted()) {
            mc.pause()
            if (autoAdvancedToNext) {
                mc.seekTo(0L)
            }
            mc.volume = 1.0f
            _snapshot.update {
                it.copy(
                    isPlaying = false,
                    positionMs = if (autoAdvancedToNext) 0L else mc.currentPosition.coerceAtLeast(0L),
                    sleepTimer = sleepTimerController.state,
                )
            }
            persistCurrentProgress()
            _notices.tryEmit("定时关闭已生效：本章已播放完毕并自动暂停")
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            val intervalMs = 250L
            while (isActive) {
                delay(intervalMs)
                val mc = controller ?: continue
                val pos = mc.currentPosition.coerceAtLeast(0L)
                val dur = mc.duration.takeIf { it > 0L } ?: _snapshot.value.currentTrack?.durationMs ?: 0L
                val isPlaying = mc.isPlaying

                if (isPlaying && sleepTimerController.state.isActive) {
                    when (val action = sleepTimerController.onTick(intervalMs)) {
                        is SleepTimerAction.FadeVolume -> {
                            mc.volume = action.volumeMultiplier
                        }
                        SleepTimerAction.PauseNow -> {
                            mc.pause()
                            mc.volume = 1.0f
                            persistCurrentProgress()
                            _notices.tryEmit("定时关闭时间已到，已自动暂停播放")
                        }
                        SleepTimerAction.EnteredWaitForChapterEnd -> {
                            _notices.tryEmit("定时时间已到，将在本章播放完毕后自动暂停")
                        }
                        SleepTimerAction.None -> Unit
                    }
                }

                _snapshot.update {
                    it.copy(
                        isPlaying = mc.isPlaying,
                        positionMs = pos,
                        durationMs = dur,
                        sleepTimer = sleepTimerController.state,
                    )
                }

                if (isPlaying) {
                    lastSavedTickMs += intervalMs
                    if (lastSavedTickMs >= 5_000L) {
                        lastSavedTickMs = 0L
                        persistCurrentProgress()
                    }
                }
            }
        }
    }

    fun playQueue(
        tracks: List<AudioTrack>,
        startIndex: Int,
        startPositionMs: Long = 0L,
        playMode: PlayMode = _snapshot.value.playMode,
        playbackSpeed: Float = _snapshot.value.playbackSpeed,
    ) {
        if (tracks.isEmpty() || startIndex !in tracks.indices) return
        val mc = controller ?: run {
            connect()
            return
        }

        val mediaItems = tracks.map { track ->
            MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(Uri.parse(track.uriString))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setAlbumTitle(track.bookTitle)
                        .setArtist(track.author)
                        .build(),
                )
                .build()
        }

        _snapshot.update {
            it.copy(
                queue = tracks,
                currentIndex = startIndex,
                positionMs = startPositionMs,
                durationMs = tracks[startIndex].durationMs,
                playMode = playMode,
                playbackSpeed = playbackSpeed,
            )
        }

        mc.volume = 1.0f
        mc.repeatMode = toExoRepeatMode(playMode)
        mc.setPlaybackSpeed(playbackSpeed)
        mc.setMediaItems(mediaItems, startIndex, startPositionMs.coerceAtLeast(0L))
        mc.prepare()
        mc.play()
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) {
            mc.pause()
            persistCurrentProgress()
        } else {
            if (mc.playbackState == Player.STATE_ENDED) {
                mc.seekTo(0L)
            }
            mc.volume = 1.0f
            mc.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val mc = controller ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        mc.seekTo(clamped)
        _snapshot.update { it.copy(positionMs = clamped) }
    }

    fun seekBy(deltaMs: Long) {
        val mc = controller ?: return
        val duration = mc.duration.takeIf { it > 0L } ?: _snapshot.value.durationMs
        val target = (mc.currentPosition + deltaMs).coerceIn(0L, duration.coerceAtLeast(0L))
        seekTo(target)
    }

    fun nextTrack() {
        val mc = controller ?: return
        if (mc.hasNextMediaItem()) {
            mc.seekToNextMediaItem()
            mc.play()
        }
    }

    fun previousTrack() {
        val mc = controller ?: return
        if (mc.currentPosition > 4_000L || !mc.hasPreviousMediaItem()) {
            mc.seekTo(0L)
        } else {
            mc.seekToPreviousMediaItem()
            mc.play()
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val mc = controller ?: return
        if (index in _snapshot.value.queue.indices) {
            mc.seekTo(index, 0L)
            mc.play()
        }
    }

    fun setPlayMode(mode: PlayMode) {
        controller?.repeatMode = toExoRepeatMode(mode)
        _snapshot.update { it.copy(playMode = mode) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.5f)
        controller?.setPlaybackSpeed(clamped)
        _snapshot.update { it.copy(playbackSpeed = clamped) }
    }

    fun startSleepCountdown(minutes: Int, finishCurrentChapter: Boolean) {
        val state = sleepTimerController.startCountdown(
            durationMs = minutes.coerceAtLeast(1) * 60_000L,
            finishCurrentChapter = finishCurrentChapter,
        )
        controller?.volume = 1.0f
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun startSleepAfterCurrentChapter() {
        val state = sleepTimerController.startAfterCurrentChapter()
        controller?.volume = 1.0f
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun setSleepFinishCurrentChapter(enabled: Boolean) {
        val state = sleepTimerController.setFinishCurrentChapter(enabled)
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun cancelSleepTimer() {
        val state = sleepTimerController.cancel()
        controller?.volume = 1.0f
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun syncPreferences(playMode: PlayMode, speed: Float, finishCurrentChapter: Boolean) {
        sleepTimerController.setFinishCurrentChapter(finishCurrentChapter)
        controller?.let { mc ->
            mc.repeatMode = toExoRepeatMode(playMode)
            mc.setPlaybackSpeed(speed)
        }
        _snapshot.update {
            it.copy(
                playMode = playMode,
                playbackSpeed = speed,
                sleepTimer = sleepTimerController.state,
            )
        }
    }

    private fun syncFromController(mc: MediaController) {
        val currentIdx = mc.currentMediaItemIndex
        val duration = mc.duration.takeIf { it > 0L }
            ?: _snapshot.value.queue.getOrNull(currentIdx)?.durationMs
            ?: 0L
        _snapshot.update { state ->
            state.copy(
                currentIndex = if (currentIdx in state.queue.indices) currentIdx else state.currentIndex,
                isPlaying = mc.isPlaying,
                positionMs = mc.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                playbackSpeed = mc.playbackParameters.speed,
                playMode = fromExoRepeatMode(mc.repeatMode),
                sleepTimer = sleepTimerController.state,
            )
        }
    }

    private fun persistCurrentProgress() {
        val snap = _snapshot.value
        val track = snap.currentTrack ?: return
        scope.launch(Dispatchers.IO) {
            preferencesRepository.savePlaybackProgress(track, snap.positionMs)
        }
    }

    fun release() {
        persistCurrentProgress()
        tickerJob?.cancel()
        controller?.release()
        controller = null
        scope.cancel()
    }

    private fun toExoRepeatMode(mode: PlayMode): Int = when (mode) {
        PlayMode.SEQUENTIAL -> Player.REPEAT_MODE_OFF
        PlayMode.REPEAT_ALL -> Player.REPEAT_MODE_ALL
        PlayMode.REPEAT_ONE -> Player.REPEAT_MODE_ONE
    }

    private fun fromExoRepeatMode(repeatMode: Int): PlayMode = when (repeatMode) {
        Player.REPEAT_MODE_ALL -> PlayMode.REPEAT_ALL
        Player.REPEAT_MODE_ONE -> PlayMode.REPEAT_ONE
        else -> PlayMode.SEQUENTIAL
    }
}
