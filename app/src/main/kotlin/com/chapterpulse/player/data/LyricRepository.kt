package com.chapterpulse.player.data

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.chapterpulse.core.lyrics.Id3LyricsParser
import com.chapterpulse.core.lyrics.LrcParser
import com.chapterpulse.core.lyrics.SrtParser
import com.chapterpulse.core.model.LyricSource
import com.chapterpulse.core.model.ParsedLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 统一歌词加载仓储：
 * 按优先级自动加载：同名外挂 .lrc -> 同名外挂 .srt -> MP3 内嵌 ID3v2 SYLT/USLT，
 * 内置内存 LRU 缓存，切换章节毫秒级响应。
 */
class LyricRepository(private val context: Context) {

    private val cache = LruCache<String, ParsedLyrics>(24)

    suspend fun loadLyrics(track: AudioTrack): ParsedLyrics = withContext(Dispatchers.IO) {
        cache.get(track.id)?.let { return@withContext it }

        // 1. External .lrc (user's primary workflow)
        track.lrcUriString?.let { uriStr ->
            readBytes(uriStr)?.let { bytes ->
                val parsed = runCatching {
                    LrcParser.parseBytes(bytes, source = LyricSource.EXTERNAL_LRC)
                }.getOrNull()
                if (parsed != null && !parsed.isEmpty) {
                    cache.put(track.id, parsed)
                    return@withContext parsed
                }
            }
        }

        // 2. External .srt
        track.srtUriString?.let { uriStr ->
            readBytes(uriStr)?.let { bytes ->
                val parsed = runCatching {
                    SrtParser.parseBytes(bytes)
                }.getOrNull()
                if (parsed != null && !parsed.isEmpty) {
                    cache.put(track.id, parsed)
                    return@withContext parsed
                }
            }
        }

        // 3. Embedded ID3v2.3 / v2.4 SYLT or USLT
        val embedded = runCatching {
            context.contentResolver.openInputStream(Uri.parse(track.uriString))?.use { stream ->
                Id3LyricsParser.parse(stream).embeddedLyrics
            }
        }.getOrNull()

        val result = embedded?.takeIf { !it.isEmpty } ?: ParsedLyrics(
            lines = emptyList(),
            source = LyricSource.NONE,
        )
        cache.put(track.id, result)
        result
    }

    fun clearCache() {
        cache.evictAll()
    }

    private fun readBytes(uriString: String): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(uriString))?.use { it.readBytes() }
        }.getOrNull()
    }
}
