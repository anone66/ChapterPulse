package com.chapterpulse.player.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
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

data class PlaybackFailureEvent(
    val trackId: String?,
    val trackTitle: String?,
    val message: String,
)

/**
 * 播放器状态桥接控制器：
 * - 连接后台 Media3 MediaSessionService（通过 RequestMetadata 正确传递 URI 跨 Binder IPC）；
 * - 驱动高频（250ms）歌词同步进度流与断点续播落盘；
 * - 精准执行定时关闭状态机（含「等待当前章节播放完毕后再暂停」与音量柔和淡出）；
 * - 捕获所有 PlaybackException 与底层异常，永不闪退，并回调标记不可播放章节。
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

    private val _failures = MutableSharedFlow<PlaybackFailureEvent>(extraBufferCapacity = 8)
    val failures: SharedFlow<PlaybackFailureEvent> = _failures.asSharedFlow()

    fun connect() {
        if (controller != null) return
        scope.launch {
            ensureConnected()
        }
    }

    private suspend fun ensureConnected(): MediaController? {
        controller?.let { return it }
        return runCatching {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val mediaController = MediaController.Builder(context, token).buildAsync().await()
            controller = mediaController
            attachListener(mediaController)
            syncFromController(mediaController)
            startTicker()
            mediaController
        }.onFailure { err ->
            _notices.tryEmit("播放服务连接失败：${err.localizedMessage ?: "请重试"}")
        }.getOrNull()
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

                override fun onPlayerError(error: PlaybackException) {
                    val failedTrack = _snapshot.value.currentTrack
                    runCatching { mc.stop() }
                    _snapshot.update { it.copy(isPlaying = false) }
                    val reason = when (error.errorCode) {
                        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
                        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                        -> "文件不存在或权限已失效"
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                        PlaybackException.ERROR_CODE_DECODING_FAILED,
                        -> "音频格式不受支持或文件已损坏"
                        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                        -> "音频输出通道初始化失败，请尝试重新连接耳机或关闭音效"
                        else -> error.localizedMessage ?: "未知播放错误 (${error.errorCodeName})"
                    }
                    val titlePrefix = failedTrack?.title?.let { "「$it」" } ?: "当前章节"
                    val msg = "${titlePrefix}无法播放：$reason"
                    _failures.tryEmit(
                        PlaybackFailureEvent(
                            trackId = failedTrack?.id,
                            trackTitle = failedTrack?.title,
                            message = msg,
                        ),
                    )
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
                val pos = runCatching { mc.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                val dur = runCatching {
                    mc.duration.takeIf { it > 0L }
                }.getOrNull() ?: _snapshot.value.currentTrack?.durationMs ?: 0L
                val isPlaying = runCatching { mc.isPlaying }.getOrDefault(false)

                if (isPlaying && sleepTimerController.state.isActive) {
                    when (val action = sleepTimerController.onTick(intervalMs)) {
                        is SleepTimerAction.FadeVolume -> {
                            runCatching { mc.volume = action.volumeMultiplier }
                        }
                        SleepTimerAction.PauseNow -> {
                            runCatching {
                                mc.pause()
                                mc.volume = 1.0f
                            }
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
                        isPlaying = runCatching { mc.isPlaying }.getOrDefault(false),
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
        scope.launch {
            val mc = ensureConnected() ?: return@launch
            val mediaItems = tracks.map { track ->
                val uri = Uri.parse(track.uriString)
                MediaItem.Builder()
                    .setMediaId(track.id)
                    .setUri(uri)
                    .setRequestMetadata(
                        MediaItem.RequestMetadata.Builder()
                            .setMediaUri(uri)
                            .build(),
                    )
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

            runCatching {
                // Prefer direct in-process ExoPlayer on main thread to avoid Binder 1MB
                // TransactionTooLargeException when loading large multi-hundred chapter queues.
                val targetPlayer: Player = PlaybackService.activePlayer ?: mc
                targetPlayer.volume = 1.0f
                targetPlayer.repeatMode = toExoRepeatMode(playMode)
                targetPlayer.setPlaybackSpeed(playbackSpeed)
                targetPlayer.setMediaItems(mediaItems, startIndex, startPositionMs.coerceAtLeast(0L))
                targetPlayer.prepare()
                targetPlayer.play()
            }.onFailure { err ->
                val target = tracks[startIndex]
                _snapshot.update { it.copy(isPlaying = false) }
                _failures.tryEmit(
                    PlaybackFailureEvent(
                        trackId = target.id,
                        trackTitle = target.title,
                        message = "「${target.title}」无法播放：${err.localizedMessage ?: "音频加载失败"}",
                    ),
                )
            }
        }
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        runCatching {
            if (mc.isPlaying) {
                mc.pause()
                persistCurrentProgress()
            } else {
                if (mc.playbackState == Player.STATE_ENDED || mc.playbackState == Player.STATE_IDLE) {
                    mc.prepare()
                    if (mc.playbackState == Player.STATE_ENDED) {
                        mc.seekTo(0L)
                    }
                }
                mc.volume = 1.0f
                mc.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val mc = controller ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        runCatching { mc.seekTo(clamped) }
        _snapshot.update { it.copy(positionMs = clamped) }
    }

    fun seekBy(deltaMs: Long) {
        val mc = controller ?: return
        val duration = runCatching { mc.duration.takeIf { it > 0L } }.getOrNull() ?: _snapshot.value.durationMs
        val current = runCatching { mc.currentPosition }.getOrDefault(_snapshot.value.positionMs)
        val target = (current + deltaMs).coerceIn(0L, duration.coerceAtLeast(0L))
        seekTo(target)
    }

    fun nextTrack() {
        val mc = controller ?: return
        runCatching {
            if (mc.hasNextMediaItem()) {
                mc.seekToNextMediaItem()
                mc.play()
            }
        }
    }

    fun previousTrack() {
        val mc = controller ?: return
        runCatching {
            if (mc.currentPosition > 4_000L || !mc.hasPreviousMediaItem()) {
                mc.seekTo(0L)
            } else {
                mc.seekToPreviousMediaItem()
                mc.play()
            }
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val mc = controller ?: return
        if (index in _snapshot.value.queue.indices) {
            runCatching {
                mc.seekTo(index, 0L)
                mc.play()
            }
        }
    }

    fun setPlayMode(mode: PlayMode) {
        runCatching { controller?.repeatMode = toExoRepeatMode(mode) }
        _snapshot.update { it.copy(playMode = mode) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.5f)
        runCatching { controller?.setPlaybackSpeed(clamped) }
        _snapshot.update { it.copy(playbackSpeed = clamped) }
    }

    fun startSleepCountdown(minutes: Int, finishCurrentChapter: Boolean) {
        val state = sleepTimerController.startCountdown(
            durationMs = minutes.coerceAtLeast(1) * 60_000L,
            finishCurrentChapter = finishCurrentChapter,
        )
        runCatching { controller?.volume = 1.0f }
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun startSleepAfterCurrentChapter() {
        val state = sleepTimerController.startAfterCurrentChapter()
        runCatching { controller?.volume = 1.0f }
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun setSleepFinishCurrentChapter(enabled: Boolean) {
        val state = sleepTimerController.setFinishCurrentChapter(enabled)
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun cancelSleepTimer() {
        val state = sleepTimerController.cancel()
        runCatching { controller?.volume = 1.0f }
        _snapshot.update { it.copy(sleepTimer = state) }
    }

    fun syncPreferences(playMode: PlayMode, speed: Float, finishCurrentChapter: Boolean) {
        sleepTimerController.setFinishCurrentChapter(finishCurrentChapter)
        controller?.let { mc ->
            runCatching {
                mc.repeatMode = toExoRepeatMode(playMode)
                mc.setPlaybackSpeed(speed)
            }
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
        val currentIdx = runCatching { mc.currentMediaItemIndex }.getOrDefault(-1)
        val duration = runCatching { mc.duration.takeIf { it > 0L } }.getOrNull()
            ?: _snapshot.value.queue.getOrNull(currentIdx)?.durationMs
            ?: 0L
        _snapshot.update { state ->
            state.copy(
                currentIndex = if (currentIdx in state.queue.indices) currentIdx else state.currentIndex,
                isPlaying = runCatching { mc.isPlaying }.getOrDefault(false),
                positionMs = runCatching { mc.currentPosition.coerceAtLeast(0L) }.getOrDefault(state.positionMs),
                durationMs = duration,
                playbackSpeed = runCatching { mc.playbackParameters.speed }.getOrDefault(state.playbackSpeed),
                playMode = runCatching { fromExoRepeatMode(mc.repeatMode) }.getOrDefault(state.playMode),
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
        runCatching { controller?.release() }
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
