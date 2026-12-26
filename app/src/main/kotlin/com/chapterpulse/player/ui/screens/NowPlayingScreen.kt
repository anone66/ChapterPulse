package com.chapterpulse.player.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapterpulse.core.lyrics.LyricAutoFollowState
import com.chapterpulse.core.model.LyricLine
import com.chapterpulse.core.model.PlayMode
import com.chapterpulse.core.model.SleepTimerMode
import com.chapterpulse.player.data.AudioTrack
import com.chapterpulse.player.ui.MainUiState
import com.chapterpulse.player.ui.formatDuration
import com.chapterpulse.player.ui.formatSpeed
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun NowPlayingScreen(
    uiState: MainUiState,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPreviousTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepSheet: () -> Unit,
    onOpenEffectSheet: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onAdjustLyricFontScale: (Float) -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = uiState.playback.currentTrack ?: return
    var showFullLyrics by rememberSaveable { mutableStateOf(false) }

    val durationMs = uiState.playback.durationMs.coerceAtLeast(1L)
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val displayPositionMs = if (isDraggingSlider) {
        (dragFraction * durationMs).toLong()
    } else {
        uiState.playback.positionMs
    }
    val sliderValue = if (isDraggingSlider) {
        dragFraction
    } else {
        (uiState.playback.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.surfaceContainerLow,
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.background,
        ),
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        // 1. Clean Google Material 3 Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onCollapse) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起播放器",
                    modifier = Modifier.size(28.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = track.bookTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = uiState.currentLyrics.source.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Surface(
                onClick = { showFullLyrics = !showFullLyrics },
                shape = RoundedCornerShape(999.dp),
                color = if (showFullLyrics) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (showFullLyrics) Icons.Rounded.AutoStories else Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = if (showFullLyrics) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (showFullLyrics) "封面" else "歌词",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (showFullLyrics) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }

        // Sleep timer status pill if active
        if (uiState.playback.sleepTimer.isActive) {
            val sleep = uiState.playback.sleepTimer
            val bannerText = when (sleep.mode) {
                SleepTimerMode.COUNTDOWN -> {
                    val suffix = if (sleep.finishCurrentChapter) " · 归零后等本章播完" else ""
                    "定时关闭 ${sleep.formatCompactBadge()}$suffix"
                }
                SleepTimerMode.WAIT_FOR_CHAPTER_END -> "定时已到 · 将在本章播放完毕后自动暂停"
                SleepTimerMode.AFTER_CURRENT_CHAPTER -> "定时关闭 · 本章播放完毕后自动暂停"
                SleepTimerMode.OFF -> ""
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    onClick = onOpenSleepSheet,
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }
        }

        // 2. Main Visual Stage: Standard Cover + Lyric Preview OR Full-Screen Immersive Lyrics
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AnimatedContent(
                targetState = showFullLyrics,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "player_stage_transition",
            ) { fullLyricsMode ->
                if (!fullLyricsMode) {
                    StandardArtworkStage(
                        track = track,
                        chapterOrder = uiState.playback.currentIndex + 1,
                        totalChapters = uiState.playback.queue.size,
                        lyrics = uiState.currentLyrics.lines,
                        activeIndex = uiState.activeLyricIndex,
                        onOpenFullLyrics = { showFullLyrics = true },
                    )
                } else {
                    ImmersiveLyricsStage(
                        trackId = track.id,
                        lines = uiState.currentLyrics.lines,
                        activeIndex = uiState.activeLyricIndex,
                        fontScale = uiState.preferences.lyricFontScale,
                        offsetMs = uiState.preferences.lyricOffsetMs,
                        onSeekToLine = onSeekTo,
                        onAdjustFontScale = onAdjustLyricFontScale,
                        onAdjustOffset = onAdjustLyricOffset,
                        onResetOffset = onResetLyricOffset,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3. Progress Slider & Timestamps
        Slider(
            value = sliderValue,
            onValueChange = { fraction ->
                isDraggingSlider = true
                dragFraction = fraction
            },
            onValueChangeFinished = {
                val target = (dragFraction * durationMs).toLong()
                isDraggingSlider = false
                onSeekTo(target)
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDuration(displayPositionMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatDuration(durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 4. Symmetrical 5-Button Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IconButton(
                onClick = { onSeekBy(-10_000L) },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Replay10,
                    contentDescription = "快退 10 秒",
                    modifier = Modifier.size(26.dp),
                )
            }

            IconButton(
                onClick = onPreviousTrack,
                modifier = Modifier.size(52.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "上一章",
                    modifier = Modifier.size(34.dp),
                )
            }

            FilledIconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(22.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(
                    imageVector = if (uiState.playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (uiState.playback.isPlaying) "暂停" else "播放",
                    modifier = Modifier.size(36.dp),
                )
            }

            IconButton(
                onClick = onNextTrack,
                modifier = Modifier.size(52.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "下一章",
                    modifier = Modifier.size(34.dp),
                )
            }

            IconButton(
                onClick = { onSeekBy(30_000L) },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Forward30,
                    contentDescription = "快进 30 秒",
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Even 5-Item Utility Bar (PlayMode / Speed / Sleep / SoundEffect / Queue)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PlayerUtilityAction(
                icon = when (uiState.playback.playMode) {
                    PlayMode.SEQUENTIAL -> Icons.Rounded.ViewAgenda
                    PlayMode.REPEAT_ALL -> Icons.Rounded.Repeat
                    PlayMode.REPEAT_ONE -> Icons.Rounded.RepeatOne
                },
                label = when (uiState.playback.playMode) {
                    PlayMode.SEQUENTIAL -> "顺序"
                    PlayMode.REPEAT_ALL -> "循环"
                    PlayMode.REPEAT_ONE -> "单章"
                },
                highlighted = uiState.playback.playMode != PlayMode.SEQUENTIAL,
                onClick = onCyclePlayMode,
                modifier = Modifier.weight(1f),
            )

            PlayerUtilityAction(
                icon = Icons.Rounded.Speed,
                label = formatSpeed(uiState.playback.playbackSpeed),
                highlighted = uiState.playback.playbackSpeed != 1.0f,
                onClick = onOpenSpeedSheet,
                modifier = Modifier.weight(1f),
            )

            PlayerUtilityAction(
                icon = Icons.Rounded.Bedtime,
                label = uiState.playback.sleepTimer.formatCompactBadge().ifEmpty { "定时" },
                highlighted = uiState.playback.sleepTimer.isActive,
                onClick = onOpenSleepSheet,
                modifier = Modifier.weight(1f),
            )

            PlayerUtilityAction(
                icon = Icons.Rounded.Equalizer,
                label = uiState.currentEffectPresetName.take(4),
                highlighted = uiState.preferences.audioEffectConfig.enabled &&
                    uiState.preferences.audioEffectConfig.presetId != "flat",
                onClick = onOpenEffectSheet,
                modifier = Modifier.weight(1f),
            )

            PlayerUtilityAction(
                icon = Icons.Rounded.QueueMusic,
                label = "目录",
                highlighted = false,
                onClick = onOpenQueueSheet,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StandardArtworkStage(
    track: AudioTrack,
    chapterOrder: Int,
    totalChapters: Int,
    lyrics: List<LyricLine>,
    activeIndex: Int,
    onOpenFullLyrics: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val artworkSize = minOf(maxWidth * 0.66f, maxHeight * 0.44f).coerceIn(116.dp, 250.dp)
        val compactStage = maxHeight < 360.dp

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            // Refined Google Material 3 Tonal Artwork Card (dynamically scaled for all screen ratios)
            val cardGradient = Brush.linearGradient(
                colors = listOf(
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.secondaryContainer,
                ),
            )
            Box(
                modifier = Modifier
                    .size(artworkSize)
                    .clip(RoundedCornerShape(if (compactStage) 22.dp else 30.dp))
                    .background(cardGradient)
                    .clickable(onClick = onOpenFullLyrics)
                    .padding(if (compactStage) 16.dp else 22.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        ) {
                            Text(
                                text = "第 $chapterOrder / ${totalChapters.coerceAtLeast(1)} 章",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = track.bookTitle,
                            style = if (compactStage) {
                                MaterialTheme.typography.titleLarge
                            } else {
                                MaterialTheme.typography.headlineSmall
                            },
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = track.author,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

        // Chapter Title
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${track.bookTitle} · ${track.author}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 3-line Focused Synced Lyrics Preview Card (tap to expand full lyrics)
        Surface(
            onClick = onOpenFullLyrics,
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (lyrics.isEmpty()) {
                    Text(
                        text = "当前章节暂无同步歌词（支持同名 .lrc / .srt 或内嵌歌词）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    val safeIdx = activeIndex.coerceAtLeast(0)
                    val prevLine = if (activeIndex > 0) lyrics.getOrNull(activeIndex - 1) else null
                    val curLine = lyrics.getOrNull(safeIdx)
                    val nextLine = lyrics.getOrNull(safeIdx + 1)

                    if (prevLine != null) {
                        Text(
                            text = prevLine.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (curLine != null) {
                        LyricLineContent(
                            line = curLine,
                            isActive = true,
                            fontScale = 1.0f,
                            centered = true,
                        )
                    }
                    if (nextLine != null) {
                        Text(
                            text = nextLine.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun ImmersiveLyricsStage(
    trackId: String,
    lines: List<LyricLine>,
    activeIndex: Int,
    fontScale: Float,
    offsetMs: Long,
    onSeekToLine: (Long) -> Unit,
    onAdjustFontScale: (Float) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
) {
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var followState by remember(trackId) { mutableStateOf(LyricAutoFollowState()) }
    var autoScrollJob by remember { mutableStateOf<Job?>(null) }

    fun handleManualScroll() {
        val canScroll = listState.canScrollForward || listState.canScrollBackward
        val next = followState.onManualScroll(canScroll)
        if (next != followState) {
            followState = next
            autoScrollJob?.cancel()
            autoScrollJob = null
        }
    }

    val userScrollDetector = remember(listState, trackId) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    handleManualScroll()
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(listState, trackId) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                handleManualScroll()
            }
        }
    }

    LaunchedEffect(trackId, lines, activeIndex, followState.recenterRequestId) {
        val targetIndex = followState.resolveAutoScrollTarget(activeIndex, lines.size)
        if (targetIndex == null) {
            autoScrollJob?.cancel()
            autoScrollJob = null
            return@LaunchedEffect
        }
        autoScrollJob?.cancel()
        autoScrollJob = coroutineScope.launch {
            listState.animateScrollToItem(index = targetIndex)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Subtle compact adjustment strip (font size & timing offset)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "A-",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onAdjustFontScale((fontScale - 0.1f).coerceAtLeast(0.8f)) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        text = "${(fontScale * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "A+",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onAdjustFontScale((fontScale + 0.1f).coerceAtMost(1.5f)) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "-0.5s",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onAdjustOffset(-500L) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        text = if (offsetMs == 0L) "同步" else "%+.1fs".format(offsetMs / 1000f),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (offsetMs == 0L) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onResetOffset)
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                    Text(
                        text = "+0.5s",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onAdjustOffset(500L) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (lines.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无歌词内容\n请确认音频同目录存在同名 .lrc / .srt 文件\n或音频包含内嵌同步歌词",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(userScrollDetector),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 72.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(lines, key = { idx, line -> "${idx}_${line.startMs}" }) { index, line ->
                        val isActive = index == activeIndex
                        Surface(
                            onClick = {
                                followState = followState.onLineSelected(
                                    selectedIndex = index,
                                    activeIndex = activeIndex,
                                )
                                onSeekToLine(line.startMs)
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                LyricLineContent(
                                    line = line,
                                    isActive = isActive,
                                    fontScale = fontScale,
                                    centered = false,
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = !followState.isAutoFollowEnabled,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 12.dp, end = 4.dp),
                ) {
                    Surface(
                        onClick = {
                            followState = followState.onRecenterRequested()
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MyLocation,
                                contentDescription = "回到当前播放句",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "回到当前句",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricLineContent(
    line: LyricLine,
    isActive: Boolean,
    fontScale: Float,
    centered: Boolean,
) {
    val fontSize = ((if (isActive) 18f else 15f) * fontScale).sp
    val lineHeight = ((if (isActive) 28f else 23f) * fontScale).sp
    val textColor = if (isActive) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    }

    if (line.speaker != null) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
            ) {
                Text(
                    text = line.speaker!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(
                text = line.content,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = textColor,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
        }
    } else {
        Text(
            text = line.content,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PlayerUtilityAction(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (highlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
