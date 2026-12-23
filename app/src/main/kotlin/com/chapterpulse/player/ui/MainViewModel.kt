package com.chapterpulse.player.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chapterpulse.core.audio.SoundEffectPresets
import com.chapterpulse.core.chapter.ChapterSorter
import com.chapterpulse.core.lyrics.LyricSyncEngine
import com.chapterpulse.core.model.AudioEffectConfig
import com.chapterpulse.core.model.ChapterDescriptor
import com.chapterpulse.core.model.LyricSource
import com.chapterpulse.core.model.ParsedLyrics
import com.chapterpulse.core.model.PlayMode
import com.chapterpulse.core.model.SortOrder
import com.chapterpulse.core.update.ReleaseInfo
import com.chapterpulse.core.update.UpdateCheckResult
import com.chapterpulse.player.BuildConfig
import com.chapterpulse.player.ChapterPulseApp
import com.chapterpulse.player.data.AudioTrack
import com.chapterpulse.player.data.BookGroup
import com.chapterpulse.player.data.ThemeMode
import com.chapterpulse.player.data.UserPreferences
import com.chapterpulse.player.playback.AudioEffectBridge
import com.chapterpulse.player.playback.PlaybackSnapshot
import com.chapterpulse.player.update.AppUpdater
import com.chapterpulse.player.update.InstallLaunchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class UpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val releasesPageUrl: String = AppUpdater.RELEASES_PAGE_URL,
    val isChecking: Boolean = false,
    val availableRelease: ReleaseInfo? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val showUpdateSheet: Boolean = false,
)

data class MainUiState(
    val isScanning: Boolean = false,
    val allTracks: List<AudioTrack> = emptyList(),
    val bookGroups: List<BookGroup> = emptyList(),
    val selectedBookTitle: String? = null,
    val searchQuery: String = "",
    val displayedTracks: List<AudioTrack> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    val currentLyrics: ParsedLyrics = ParsedLyrics(emptyList(), LyricSource.NONE),
    val activeLyricIndex: Int = -1,
    val isPlayerExpanded: Boolean = false,
    val unplayableTrackIds: Set<String> = emptySet(),
    val update: UpdateUiState = UpdateUiState(),
) {
    val activeLyricText: String
        get() = currentLyrics.lines.getOrNull(activeLyricIndex)?.text.orEmpty()

    val currentEffectPresetName: String
        get() = if (!preferences.audioEffectConfig.enabled) {
            "音效关闭"
        } else {
            SoundEffectPresets.findById(preferences.audioEffectConfig.presetId)?.name ?: "自定义音效"
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ChapterPulseApp
    private val prefsRepo = app.preferencesRepository
    private val scanner = app.libraryScanner
    private val libraryCache = app.libraryCacheRepository
    private val lyricRepo = app.lyricRepository
    private val playerController = app.playerController
    private val appUpdater = app.appUpdater

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private var lastLoadedFolders: Set<String>? = null
    private var lastLoadedLyricTrackId: String? = null
    private var hasAutoCheckedUpdates = false
    private var downloadJob: Job? = null

    init {
        playerController.connect()
        observePreferences()
        observePlayback()
        viewModelScope.launch {
            playerController.notices.collectLatest { _notices.tryEmit(it) }
        }
        viewModelScope.launch {
            playerController.failures.collectLatest { event ->
                event.trackId?.let { failedId ->
                    _uiState.update { state ->
                        state.copy(unplayableTrackIds = state.unplayableTrackIds + failedId)
                    }
                }
                _notices.tryEmit(event.message)
            }
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            // Load cached tracks first so cold startup never re-scans directories unnecessarily
            val initialCache = libraryCache.load()
            if (initialCache.hasScannedOnce && initialCache.tracks.isNotEmpty()) {
                _uiState.update { state ->
                    recomputeLibraryViews(state.copy(allTracks = initialCache.tracks))
                }
            }

            prefsRepo.preferencesFlow.collectLatest { prefs ->
                AudioEffectBridge.update(prefs.audioEffectConfig)
                playerController.syncPreferences(
                    playMode = prefs.playMode,
                    speed = prefs.playbackSpeed,
                    finishCurrentChapter = prefs.sleepFinishCurrentChapter,
                )

                _uiState.update { state ->
                    val nextState = state.copy(preferences = prefs)
                    recomputeLibraryViews(nextState)
                }

                val previousFolders = lastLoadedFolders
                if (previousFolders == null) {
                    // First emission on app launch: use cached library if already scanned once for these folders
                    lastLoadedFolders = prefs.folderUris
                    val cacheMatches = initialCache.hasScannedOnce &&
                        initialCache.scannedFolders == prefs.folderUris
                    if (prefs.folderUris.isNotEmpty() && !cacheMatches) {
                        refreshLibrary(prefs.folderUris, showCompletionNotice = false)
                    } else if (prefs.folderUris.isEmpty()) {
                        _uiState.update { state ->
                            recomputeLibraryViews(state.copy(allTracks = emptyList(), unplayableTrackIds = emptySet()))
                        }
                    }
                } else if (prefs.folderUris != previousFolders) {
                    // User explicitly added or removed a directory -> scan once & update cache
                    lastLoadedFolders = prefs.folderUris
                    if (prefs.folderUris.isEmpty()) {
                        libraryCache.clear()
                        _uiState.update { state ->
                            recomputeLibraryViews(state.copy(allTracks = emptyList(), unplayableTrackIds = emptySet()))
                        }
                    } else {
                        refreshLibrary(prefs.folderUris, showCompletionNotice = true)
                    }
                }

                if (!hasAutoCheckedUpdates) {
                    hasAutoCheckedUpdates = true
                    val cooldownMs = 6L * 60L * 60L * 1000L
                    val elapsed = System.currentTimeMillis() - prefs.lastUpdateCheckMs
                    if (prefs.autoCheckUpdates && elapsed >= cooldownMs) {
                        checkForUpdates(manual = false)
                    }
                }
            }
        }
    }

    private fun observePlayback() {
        viewModelScope.launch {
            playerController.snapshot.collectLatest { snap ->
                val currentTrack = snap.currentTrack
                if (currentTrack != null && currentTrack.id != lastLoadedLyricTrackId) {
                    lastLoadedLyricTrackId = currentTrack.id
                    loadLyricsForTrack(currentTrack)
                } else if (currentTrack == null && lastLoadedLyricTrackId != null) {
                    lastLoadedLyricTrackId = null
                    _uiState.update {
                        it.copy(
                            currentLyrics = ParsedLyrics(emptyList(), LyricSource.NONE),
                            activeLyricIndex = -1,
                        )
                    }
                }

                _uiState.update { state ->
                    val activeIdx = LyricSyncEngine.findActiveLineIndex(
                        lines = state.currentLyrics.lines,
                        positionMs = snap.positionMs,
                        userOffsetMs = state.preferences.lyricOffsetMs,
                    )
                    state.copy(
                        playback = snap,
                        activeLyricIndex = activeIdx,
                    )
                }
            }
        }

        // Recompute active line immediately when user changes lyric timing offset
        viewModelScope.launch {
            _uiState.map { it.preferences.lyricOffsetMs }.distinctUntilChanged().collectLatest { offsetMs ->
                _uiState.update { state ->
                    state.copy(
                        activeLyricIndex = LyricSyncEngine.findActiveLineIndex(
                            lines = state.currentLyrics.lines,
                            positionMs = state.playback.positionMs,
                            userOffsetMs = offsetMs,
                        ),
                    )
                }
            }
        }
    }

    private fun loadLyricsForTrack(track: AudioTrack) {
        viewModelScope.launch {
            val lyrics = lyricRepo.loadLyrics(track)
            _uiState.update { state ->
                if (state.playback.currentTrack?.id != track.id) return@update state
                val activeIdx = LyricSyncEngine.findActiveLineIndex(
                    lines = lyrics.lines,
                    positionMs = state.playback.positionMs,
                    userOffsetMs = state.preferences.lyricOffsetMs,
                )
                state.copy(currentLyrics = lyrics, activeLyricIndex = activeIdx)
            }
        }
    }

    fun onFolderSelected(treeUri: Uri) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            app.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        viewModelScope.launch {
            prefsRepo.addFolderUri(treeUri.toString())
        }
    }

    fun removeFolder(uriString: String) {
        viewModelScope.launch {
            prefsRepo.removeFolderUri(uriString)
        }
    }

    fun refreshLibrary(
        folders: Set<String> = _uiState.value.preferences.folderUris,
        showCompletionNotice: Boolean = true,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true) }
            lyricRepo.clearCache()
            val tracks = scanner.scanFolders(folders)
            libraryCache.save(folders, tracks)
            _uiState.update { state ->
                val next = state.copy(
                    isScanning = false,
                    allTracks = tracks,
                    unplayableTrackIds = emptySet(),
                )
                recomputeLibraryViews(next)
            }
            if (showCompletionNotice) {
                _notices.tryEmit("扫描完成：共发现 ${tracks.size} 个章节")
            }
        }
    }

    fun selectBookFilter(bookTitle: String?) {
        _uiState.update { state ->
            recomputeLibraryViews(state.copy(selectedBookTitle = bookTitle))
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { state ->
            recomputeLibraryViews(state.copy(searchQuery = query))
        }
    }

    fun cycleSortOrder() {
        val current = _uiState.value.preferences.sortOrder
        val next = when (current) {
            SortOrder.CHAPTER_ASC -> SortOrder.CHAPTER_DESC
            SortOrder.CHAPTER_DESC -> SortOrder.FILE_NAME_ASC
            SortOrder.FILE_NAME_ASC -> SortOrder.CHAPTER_ASC
        }
        viewModelScope.launch {
            prefsRepo.setSortOrder(next)
        }
    }

    fun playTrack(track: AudioTrack, expandPlayer: Boolean = false) {
        val state = _uiState.value
        if (track.id in state.unplayableTrackIds) {
            _notices.tryEmit("「${track.title}」当前不可播放，请点击刷新按钮重新扫描目录")
            return
        }

        val sameBookTracks = sortTracks(
            state.allTracks.filter { it.bookTitle == track.bookTitle },
            state.preferences.sortOrder,
        )
        val queue = if (sameBookTracks.isNotEmpty()) sameBookTracks else state.displayedTracks
        val startIndex = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)

        viewModelScope.launch {
            if (!isTrackReadable(track)) {
                markTrackUnplayable(track)
                return@launch
            }
            val savedPos = prefsRepo.getSavedPositionForTrack(track.uriString, track.bookTitle)
            // Resume if saved position is meaningful (> 3s and not at the very end)
            val resumePos = if (savedPos in 3_000L until (track.durationMs - 4_000L).coerceAtLeast(3_001L)) {
                savedPos
            } else {
                0L
            }
            playerController.playQueue(
                tracks = queue,
                startIndex = startIndex,
                startPositionMs = resumePos,
                playMode = state.preferences.playMode,
                playbackSpeed = state.preferences.playbackSpeed,
            )
            if (expandPlayer) {
                _uiState.update { it.copy(isPlayerExpanded = true) }
            }
        }
    }

    fun resumeLastPlayed() {
        val state = _uiState.value
        val saved = state.preferences.lastProgress ?: return
        val target = state.allTracks.firstOrNull { it.uriString == saved.trackUri } ?: return
        if (target.id in state.unplayableTrackIds) {
            _notices.tryEmit("「${target.title}」当前不可播放，请点击刷新按钮重新扫描目录")
            return
        }
        val bookQueue = sortTracks(
            state.allTracks.filter { it.bookTitle == target.bookTitle },
            state.preferences.sortOrder,
        )
        val startIndex = bookQueue.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
        viewModelScope.launch {
            if (!isTrackReadable(target)) {
                markTrackUnplayable(target)
                return@launch
            }
            playerController.playQueue(
                tracks = bookQueue,
                startIndex = startIndex,
                startPositionMs = saved.positionMs,
                playMode = state.preferences.playMode,
                playbackSpeed = state.preferences.playbackSpeed,
            )
            _uiState.update { it.copy(isPlayerExpanded = true) }
        }
    }

    private suspend fun isTrackReadable(track: AudioTrack): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(track.uriString)
            app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    private fun markTrackUnplayable(track: AudioTrack) {
        _uiState.update { state ->
            state.copy(unplayableTrackIds = state.unplayableTrackIds + track.id)
        }
        _notices.tryEmit("「${track.title}」无法播放（文件不存在、已移动或权限失效），请点击刷新重新扫描")
    }

    fun setPlayerExpanded(expanded: Boolean) {
        _uiState.update { it.copy(isPlayerExpanded = expanded) }
    }

    fun togglePlayPause() = playerController.togglePlayPause()
    fun seekTo(positionMs: Long) = playerController.seekTo(positionMs)
    fun seekBy(deltaMs: Long) = playerController.seekBy(deltaMs)
    fun nextTrack() = playerController.nextTrack()
    fun previousTrack() = playerController.previousTrack()
    fun jumpToQueueIndex(index: Int) = playerController.jumpToQueueIndex(index)

    fun cyclePlayMode() {
        val next = when (_uiState.value.preferences.playMode) {
            PlayMode.SEQUENTIAL -> PlayMode.REPEAT_ALL
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SEQUENTIAL
        }
        playerController.setPlayMode(next)
        viewModelScope.launch { prefsRepo.setPlayMode(next) }
    }

    fun setPlaybackSpeed(speed: Float) {
        playerController.setPlaybackSpeed(speed)
        viewModelScope.launch { prefsRepo.setPlaybackSpeed(speed) }
    }

    fun startSleepCountdown(minutes: Int) {
        val finishChapter = _uiState.value.preferences.sleepFinishCurrentChapter
        playerController.startSleepCountdown(minutes, finishChapter)
    }

    fun startSleepAfterCurrentChapter() {
        playerController.startSleepAfterCurrentChapter()
    }

    fun setSleepFinishCurrentChapter(enabled: Boolean) {
        playerController.setSleepFinishCurrentChapter(enabled)
        viewModelScope.launch { prefsRepo.setSleepFinishCurrentChapter(enabled) }
    }

    fun cancelSleepTimer() {
        playerController.cancelSleepTimer()
    }

    fun toggleAudioEffects(enabled: Boolean) {
        val next = _uiState.value.preferences.audioEffectConfig.copy(enabled = enabled)
        applyAndSaveEffect(next)
    }

    fun selectSoundEffectPreset(presetId: String) {
        val preset = SoundEffectPresets.findById(presetId) ?: return
        val next = SoundEffectPresets.toConfig(preset, enabled = true)
        applyAndSaveEffect(next)
    }

    fun updateCustomEqBand(bandIndex: Int, levelMb: Int) {
        val current = _uiState.value.preferences.audioEffectConfig
        if (bandIndex !in current.bandLevelsMb.indices) return
        val updatedBands = current.bandLevelsMb.toMutableList().apply {
            this[bandIndex] = levelMb.coerceIn(-1200, 1200)
        }
        applyAndSaveEffect(
            current.copy(
                enabled = true,
                presetId = SoundEffectPresets.CUSTOM_PRESET_ID,
                bandLevelsMb = updatedBands,
            ),
        )
    }

    fun updateBassBoost(strength: Int) {
        val current = _uiState.value.preferences.audioEffectConfig
        applyAndSaveEffect(
            current.copy(
                enabled = true,
                presetId = SoundEffectPresets.CUSTOM_PRESET_ID,
                bassBoostStrength = strength.coerceIn(0, 1000),
            ),
        )
    }

    fun updateVirtualizer(strength: Int) {
        val current = _uiState.value.preferences.audioEffectConfig
        applyAndSaveEffect(
            current.copy(
                enabled = true,
                presetId = SoundEffectPresets.CUSTOM_PRESET_ID,
                virtualizerStrength = strength.coerceIn(0, 1000),
            ),
        )
    }

    fun updateLoudnessGain(gainMb: Int) {
        val current = _uiState.value.preferences.audioEffectConfig
        applyAndSaveEffect(
            current.copy(
                enabled = true,
                presetId = SoundEffectPresets.CUSTOM_PRESET_ID,
                loudnessGainMb = gainMb.coerceIn(0, 1000),
            ),
        )
    }

    private fun applyAndSaveEffect(config: AudioEffectConfig) {
        AudioEffectBridge.update(config)
        viewModelScope.launch { prefsRepo.setAudioEffectConfig(config) }
    }

    fun adjustLyricFontScale(scale: Float) {
        viewModelScope.launch { prefsRepo.setLyricFontScale(scale) }
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val next = (_uiState.value.preferences.lyricOffsetMs + deltaMs).coerceIn(-10_000L, 10_000L)
        viewModelScope.launch { prefsRepo.setLyricOffsetMs(next) }
    }

    fun resetLyricOffset() {
        viewModelScope.launch { prefsRepo.setLyricOffsetMs(0L) }
    }

    fun cycleThemeMode() {
        val next = when (_uiState.value.preferences.themeMode) {
            ThemeMode.SYSTEM -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.SYSTEM
        }
        viewModelScope.launch { prefsRepo.setThemeMode(next) }
    }

    fun openUpdateSheetAndCheck() {
        _uiState.update { it.copy(update = it.update.copy(showUpdateSheet = true)) }
        if (!_uiState.value.update.isChecking && !_uiState.value.update.isDownloading) {
            checkForUpdates(manual = true)
        }
    }

    fun dismissUpdateSheet() {
        _uiState.update { it.copy(update = it.update.copy(showUpdateSheet = false)) }
    }

    fun toggleAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoCheckUpdates(enabled) }
    }

    fun checkForUpdates(manual: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    update = it.update.copy(
                        isChecking = true,
                        errorMessage = null,
                        statusMessage = null,
                        showUpdateSheet = if (manual) true else it.update.showUpdateSheet,
                    ),
                )
            }

            val currentVersion = BuildConfig.VERSION_NAME
            val result = appUpdater.checkForUpdate(currentVersion)
            prefsRepo.setLastUpdateCheckMs(System.currentTimeMillis())

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val ignoredTag = _uiState.value.preferences.ignoredVersionTag
                    val shouldPopup = manual || result.release.tagName != ignoredTag
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                isChecking = false,
                                availableRelease = result.release,
                                errorMessage = null,
                                statusMessage = null,
                                downloadedApkPath = null,
                                showUpdateSheet = shouldPopup,
                            ),
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                isChecking = false,
                                availableRelease = null,
                                errorMessage = null,
                                statusMessage = "当前已是最新版本 (v${result.currentVersion})",
                            ),
                        )
                    }
                }
                is UpdateCheckResult.Error -> {
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                isChecking = false,
                                errorMessage = if (manual) result.message else null,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun startDownloadUpdate() {
        val release = _uiState.value.update.availableRelease ?: return
        if (_uiState.value.update.isDownloading) return

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    update = it.update.copy(
                        isDownloading = true,
                        downloadProgress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                        errorMessage = null,
                    ),
                )
            }

            val result = appUpdater.downloadApk(
                release = release,
                currentVersion = BuildConfig.VERSION_NAME,
            ) { downloaded, total ->
                val fraction = if (total > 0L) {
                    (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                _uiState.update {
                    it.copy(
                        update = it.update.copy(
                            downloadProgress = fraction,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                        ),
                    )
                }
            }

            result.fold(
                onSuccess = { apkFile ->
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                isDownloading = false,
                                downloadProgress = 1f,
                                downloadedApkPath = apkFile.absolutePath,
                                errorMessage = null,
                            ),
                        )
                    }
                    installDownloadedApk()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                isDownloading = false,
                                errorMessage = "下载失败：${err.localizedMessage ?: "网络异常"}，可点击「浏览器」下载",
                            ),
                        )
                    }
                },
            )
        }
    }

    fun cancelDownloadUpdate() {
        downloadJob?.cancel()
        downloadJob = null
        _uiState.update {
            it.copy(
                update = it.update.copy(
                    isDownloading = false,
                    downloadProgress = 0f,
                ),
            )
        }
    }

    fun installDownloadedApk() {
        val path = _uiState.value.update.downloadedApkPath ?: return
        when (appUpdater.installApk(File(path))) {
            InstallLaunchResult.LAUNCHED -> {
                _notices.tryEmit("已拉起系统安装界面")
            }
            InstallLaunchResult.NEEDS_PERMISSION -> {
                _notices.tryEmit("请允许「聆章」安装未知应用，返回后再点击「立即安装」")
            }
            InstallLaunchResult.FAILED -> {
                _notices.tryEmit("无法拉起安装器，请点击「浏览器」下载安装")
            }
        }
    }

    fun ignoreUpdateVersion(tagName: String) {
        viewModelScope.launch {
            prefsRepo.setIgnoredVersionTag(tagName)
        }
        _uiState.update { it.copy(update = it.update.copy(showUpdateSheet = false)) }
    }

    fun openUrlInBrowser(url: String) {
        appUpdater.openUrlInBrowser(url)
    }

    private fun recomputeLibraryViews(state: MainUiState): MainUiState {
        val order = state.preferences.sortOrder
        val grouped = state.allTracks
            .groupBy { it.bookTitle }
            .map { (title, list) ->
                val sorted = sortTracks(list, order)
                BookGroup(
                    title = title,
                    author = sorted.firstOrNull()?.author ?: "本地收藏",
                    tracks = sorted,
                )
            }
            .sortedBy { it.title.lowercase() }

        val validSelected = state.selectedBookTitle?.takeIf { sel -> grouped.any { it.title == sel } }
        val baseList = if (validSelected != null) {
            grouped.firstOrNull { it.title == validSelected }?.tracks.orEmpty()
        } else {
            grouped.flatMap { it.tracks }
        }

        val query = state.searchQuery.trim().lowercase()
        val filtered = if (query.isEmpty()) {
            baseList
        } else {
            baseList.filter { track ->
                track.title.lowercase().contains(query) ||
                    track.bookTitle.lowercase().contains(query) ||
                    track.fileName.lowercase().contains(query)
            }
        }

        return state.copy(
            bookGroups = grouped,
            selectedBookTitle = validSelected,
            displayedTracks = filtered,
        )
    }

    private fun sortTracks(tracks: List<AudioTrack>, order: SortOrder): List<AudioTrack> {
        return when (order) {
            SortOrder.CHAPTER_ASC -> ChapterSorter.sortByChapter(tracks, descending = false) {
                ChapterDescriptor(it.fileName, it.title, it.trackNumber)
            }
            SortOrder.CHAPTER_DESC -> ChapterSorter.sortByChapter(tracks, descending = true) {
                ChapterDescriptor(it.fileName, it.title, it.trackNumber)
            }
            SortOrder.FILE_NAME_ASC -> ChapterSorter.sortByNaturalFileName(tracks) { it.fileName }
        }
    }
}
