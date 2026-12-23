package com.chapterpulse.player.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.chapterpulse.core.audio.SoundEffectPresets
import com.chapterpulse.core.model.AudioEffectConfig
import com.chapterpulse.core.model.PlayMode
import com.chapterpulse.core.model.SortOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "chapterpulse_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val FOLDER_URIS = stringSetPreferencesKey("folder_uris")
        val PLAY_MODE = stringPreferencesKey("play_mode")
        val SORT_ORDER = stringPreferencesKey("sort_order")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val EFFECT_ENABLED = booleanPreferencesKey("effect_enabled")
        val EFFECT_PRESET_ID = stringPreferencesKey("effect_preset_id")
        val EFFECT_BANDS = stringPreferencesKey("effect_bands")
        val EFFECT_BASS = intPreferencesKey("effect_bass")
        val EFFECT_VIRTUALIZER = intPreferencesKey("effect_virtualizer")
        val EFFECT_LOUDNESS = intPreferencesKey("effect_loudness")
        val SLEEP_FINISH_CHAPTER = booleanPreferencesKey("sleep_finish_chapter")
        val LYRIC_FONT_SCALE = floatPreferencesKey("lyric_font_scale")
        val LYRIC_OFFSET_MS = longPreferencesKey("lyric_offset_ms")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LAST_TRACK_URI = stringPreferencesKey("last_track_uri")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val LAST_BOOK_TITLE = stringPreferencesKey("last_book_title")
        val LAST_TRACK_TITLE = stringPreferencesKey("last_track_title")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val IGNORED_VERSION_TAG = stringPreferencesKey("ignored_version_tag")
    }

    private val defaultEffectConfig: AudioEffectConfig =
        SoundEffectPresets.toConfig(SoundEffectPresets.findById("vocal_clear")!!, enabled = true)

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val presetId = prefs[Keys.EFFECT_PRESET_ID] ?: defaultEffectConfig.presetId
        val bands = prefs[Keys.EFFECT_BANDS]
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.size == 5 }
            ?: defaultEffectConfig.bandLevelsMb

        val effectConfig = AudioEffectConfig(
            enabled = prefs[Keys.EFFECT_ENABLED] ?: defaultEffectConfig.enabled,
            presetId = presetId,
            bandLevelsMb = bands,
            bassBoostStrength = prefs[Keys.EFFECT_BASS] ?: defaultEffectConfig.bassBoostStrength,
            virtualizerStrength = prefs[Keys.EFFECT_VIRTUALIZER] ?: defaultEffectConfig.virtualizerStrength,
            loudnessGainMb = prefs[Keys.EFFECT_LOUDNESS] ?: defaultEffectConfig.loudnessGainMb,
        )

        val lastUri = prefs[Keys.LAST_TRACK_URI]
        val lastProgress = if (!lastUri.isNullOrBlank()) {
            SavedPlaybackProgress(
                trackUri = lastUri,
                positionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
                bookTitle = prefs[Keys.LAST_BOOK_TITLE].orEmpty(),
                trackTitle = prefs[Keys.LAST_TRACK_TITLE].orEmpty(),
            )
        } else {
            null
        }

        UserPreferences(
            folderUris = prefs[Keys.FOLDER_URIS] ?: emptySet(),
            playMode = prefs[Keys.PLAY_MODE]?.let { runCatching { PlayMode.valueOf(it) }.getOrNull() }
                ?: PlayMode.SEQUENTIAL,
            sortOrder = prefs[Keys.SORT_ORDER]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() }
                ?: SortOrder.CHAPTER_ASC,
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: 1.0f).coerceIn(0.5f, 2.5f),
            audioEffectConfig = effectConfig,
            sleepFinishCurrentChapter = prefs[Keys.SLEEP_FINISH_CHAPTER] ?: true,
            lyricFontScale = (prefs[Keys.LYRIC_FONT_SCALE] ?: 1.0f).coerceIn(0.8f, 1.5f),
            lyricOffsetMs = prefs[Keys.LYRIC_OFFSET_MS] ?: 0L,
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            lastProgress = lastProgress,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
            ignoredVersionTag = prefs[Keys.IGNORED_VERSION_TAG].orEmpty(),
        )
    }

    suspend fun addFolderUri(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.FOLDER_URIS] ?: emptySet()
            prefs[Keys.FOLDER_URIS] = current + uriString
        }
    }

    suspend fun removeFolderUri(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.FOLDER_URIS] ?: emptySet()
            prefs[Keys.FOLDER_URIS] = current - uriString
        }
    }

    suspend fun setPlayMode(mode: PlayMode) {
        context.dataStore.edit { it[Keys.PLAY_MODE] = mode.name }
    }

    suspend fun setSortOrder(order: SortOrder) {
        context.dataStore.edit { it[Keys.SORT_ORDER] = order.name }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.5f) }
    }

    suspend fun setAudioEffectConfig(config: AudioEffectConfig) {
        context.dataStore.edit { prefs ->
            prefs[Keys.EFFECT_ENABLED] = config.enabled
            prefs[Keys.EFFECT_PRESET_ID] = config.presetId
            prefs[Keys.EFFECT_BANDS] = config.bandLevelsMb.joinToString(",")
            prefs[Keys.EFFECT_BASS] = config.bassBoostStrength.coerceIn(0, 1000)
            prefs[Keys.EFFECT_VIRTUALIZER] = config.virtualizerStrength.coerceIn(0, 1000)
            prefs[Keys.EFFECT_LOUDNESS] = config.loudnessGainMb.coerceIn(0, 1000)
        }
    }

    suspend fun setSleepFinishCurrentChapter(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SLEEP_FINISH_CHAPTER] = enabled }
    }

    suspend fun setLyricFontScale(scale: Float) {
        context.dataStore.edit { it[Keys.LYRIC_FONT_SCALE] = scale.coerceIn(0.8f, 1.5f) }
    }

    suspend fun setLyricOffsetMs(offsetMs: Long) {
        context.dataStore.edit { it[Keys.LYRIC_OFFSET_MS] = offsetMs.coerceIn(-10_000L, 10_000L) }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setLastUpdateCheckMs(epochMs: Long) {
        context.dataStore.edit { it[Keys.LAST_UPDATE_CHECK_MS] = epochMs }
    }

    suspend fun setIgnoredVersionTag(tagName: String) {
        context.dataStore.edit { it[Keys.IGNORED_VERSION_TAG] = tagName }
    }

    suspend fun savePlaybackProgress(track: AudioTrack, positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_TRACK_URI] = track.uriString
            prefs[Keys.LAST_POSITION_MS] = safePos
            prefs[Keys.LAST_BOOK_TITLE] = track.bookTitle
            prefs[Keys.LAST_TRACK_TITLE] = track.title
            // Per-book resume memory
            val bookKey = stringPreferencesKey("book_track_${track.bookTitle.hashCode()}")
            val bookPosKey = longPreferencesKey("book_pos_${track.bookTitle.hashCode()}")
            prefs[bookKey] = track.uriString
            prefs[bookPosKey] = safePos
        }
    }

    suspend fun getSavedPositionForTrack(trackUri: String, bookTitle: String): Long {
        val prefs = context.dataStore.data.first()
        if (prefs[Keys.LAST_TRACK_URI] == trackUri) {
            return prefs[Keys.LAST_POSITION_MS] ?: 0L
        }
        val bookKey = stringPreferencesKey("book_track_${bookTitle.hashCode()}")
        if (prefs[bookKey] == trackUri) {
            val bookPosKey = longPreferencesKey("book_pos_${bookTitle.hashCode()}")
            return prefs[bookPosKey] ?: 0L
        }
        return 0L
    }
}
