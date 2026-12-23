package com.chapterpulse.player

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chapterpulse.player.ui.MainViewModel
import com.chapterpulse.player.ui.components.FolderManagerSheet
import com.chapterpulse.player.ui.components.MiniPlayerBar
import com.chapterpulse.player.ui.components.QueueSheet
import com.chapterpulse.player.ui.components.SleepTimerSheet
import com.chapterpulse.player.ui.components.SoundEffectSheet
import com.chapterpulse.player.ui.components.SpeedControlSheet
import com.chapterpulse.player.ui.components.UpdateSheet
import com.chapterpulse.player.ui.screens.LibraryScreen
import com.chapterpulse.player.ui.screens.NowPlayingScreen
import com.chapterpulse.player.ui.theme.ChapterPulseTheme
import com.chapterpulse.player.ui.theme.isDarkThemeFor
import com.chapterpulse.player.util.CrashReportManager
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Optional notification permission for Android 13+ media controls */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        setContent {
            val viewModel: MainViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = isDarkThemeFor(uiState.preferences.themeMode)

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
                onDispose {}
            }

            ChapterPulseTheme(themeMode = uiState.preferences.themeMode) {
                ChapterPulseRoot(viewModel = viewModel)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun ChapterPulseRoot(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    var lastCrashReport by remember { mutableStateOf(CrashReportManager.consumeLastCrash(context)) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showEffectSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showFolderSheet by remember { mutableStateOf(false) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            viewModel.onFolderSelected(uri)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.notices.collectLatest { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    BackHandler(enabled = uiState.isPlayerExpanded) {
        viewModel.setPlayerExpanded(false)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            LibraryScreen(
                uiState = uiState,
                onPickFolder = { folderPickerLauncher.launch(null) },
                onManageFolders = { showFolderSheet = true },
                onRefreshLibrary = { viewModel.refreshLibrary() },
                onSelectBook = viewModel::selectBookFilter,
                onUpdateSearchQuery = viewModel::updateSearchQuery,
                onCycleSortOrder = viewModel::cycleSortOrder,
                onCycleThemeMode = viewModel::cycleThemeMode,
                onCheckUpdates = viewModel::openUpdateSheetAndCheck,
                onPlayTrack = { track -> viewModel.playTrack(track, expandPlayer = false) },
                onResumeLastPlayed = viewModel::resumeLastPlayed,
            )

            // Floating Google-style Mini Player Bar
            val activeTrack = uiState.playback.currentTrack
            AnimatedVisibility(
                visible = activeTrack != null && !uiState.isPlayerExpanded,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
            ) {
                if (activeTrack != null) {
                    MiniPlayerBar(
                        track = activeTrack,
                        isPlaying = uiState.playback.isPlaying,
                        positionMs = uiState.playback.positionMs,
                        durationMs = uiState.playback.durationMs,
                        activeLyricText = uiState.activeLyricText,
                        sleepBadge = uiState.playback.sleepTimer.formatCompactBadge(),
                        onOpenPlayer = { viewModel.setPlayerExpanded(true) },
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onNextTrack = viewModel::nextTrack,
                    )
                }
            }
        }
    }

    // Full-screen Now Playing & Synced Lyrics overlay
    AnimatedVisibility(
        visible = uiState.isPlayerExpanded && uiState.playback.currentTrack != null,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        NowPlayingScreen(
            uiState = uiState,
            onCollapse = { viewModel.setPlayerExpanded(false) },
            onTogglePlayPause = viewModel::togglePlayPause,
            onSeekTo = viewModel::seekTo,
            onSeekBy = viewModel::seekBy,
            onPreviousTrack = viewModel::previousTrack,
            onNextTrack = viewModel::nextTrack,
            onCyclePlayMode = viewModel::cyclePlayMode,
            onOpenSpeedSheet = { showSpeedSheet = true },
            onOpenSleepSheet = { showSleepSheet = true },
            onOpenEffectSheet = { showEffectSheet = true },
            onOpenQueueSheet = { showQueueSheet = true },
            onAdjustLyricFontScale = viewModel::adjustLyricFontScale,
            onAdjustLyricOffset = viewModel::adjustLyricOffset,
            onResetLyricOffset = viewModel::resetLyricOffset,
        )
    }

    if (showSleepSheet) {
        SleepTimerSheet(
            sleepState = uiState.playback.sleepTimer,
            onSelectMinutes = viewModel::startSleepCountdown,
            onSelectAfterChapter = viewModel::startSleepAfterCurrentChapter,
            onToggleFinishCurrentChapter = viewModel::setSleepFinishCurrentChapter,
            onCancelTimer = viewModel::cancelSleepTimer,
            onDismiss = { showSleepSheet = false },
        )
    }

    if (showEffectSheet) {
        SoundEffectSheet(
            config = uiState.preferences.audioEffectConfig,
            onToggleEnabled = viewModel::toggleAudioEffects,
            onSelectPreset = viewModel::selectSoundEffectPreset,
            onUpdateBand = viewModel::updateCustomEqBand,
            onUpdateBass = viewModel::updateBassBoost,
            onUpdateVirtualizer = viewModel::updateVirtualizer,
            onUpdateLoudness = viewModel::updateLoudnessGain,
            onDismiss = { showEffectSheet = false },
        )
    }

    if (showSpeedSheet) {
        SpeedControlSheet(
            currentSpeed = uiState.playback.playbackSpeed,
            onSelectSpeed = viewModel::setPlaybackSpeed,
            onDismiss = { showSpeedSheet = false },
        )
    }

    if (showQueueSheet) {
        QueueSheet(
            queue = uiState.playback.queue,
            currentIndex = uiState.playback.currentIndex,
            unplayableTrackIds = uiState.unplayableTrackIds,
            playMode = uiState.playback.playMode,
            onCyclePlayMode = viewModel::cyclePlayMode,
            onSelectIndex = viewModel::jumpToQueueIndex,
            onDismiss = { showQueueSheet = false },
        )
    }

    if (showFolderSheet) {
        FolderManagerSheet(
            folderUris = uiState.preferences.folderUris,
            onAddFolder = { folderPickerLauncher.launch(null) },
            onRemoveFolder = viewModel::removeFolder,
            onDismiss = { showFolderSheet = false },
        )
    }

    if (uiState.update.showUpdateSheet) {
        UpdateSheet(
            updateState = uiState.update,
            autoCheckEnabled = uiState.preferences.autoCheckUpdates,
            onToggleAutoCheck = viewModel::toggleAutoCheckUpdates,
            onManualCheck = { viewModel.checkForUpdates(manual = true) },
            onStartDownload = viewModel::startDownloadUpdate,
            onCancelDownload = viewModel::cancelDownloadUpdate,
            onInstallDownloaded = viewModel::installDownloadedApk,
            onIgnoreVersion = viewModel::ignoreUpdateVersion,
            onOpenInBrowser = viewModel::openUrlInBrowser,
            onDismiss = viewModel::dismissUpdateSheet,
        )
    }

    val crashText = lastCrashReport
    if (crashText != null) {
        AlertDialog(
            onDismissRequest = { lastCrashReport = null },
            title = { Text("检测到上次异常退出") },
            text = {
                Text(
                    text = crashText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(crashText))
                        lastCrashReport = null
                    },
                ) {
                    Text("复制日志并关闭")
                }
            },
            dismissButton = {
                TextButton(onClick = { lastCrashReport = null }) {
                    Text("关闭")
                }
            },
        )
    }
}
