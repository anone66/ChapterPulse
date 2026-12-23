package com.chapterpulse.player.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CachedLibrary(
    val hasScannedOnce: Boolean = false,
    val scannedFolders: Set<String> = emptySet(),
    val tracks: List<AudioTrack> = emptyList(),
)

/**
 * 本地章节列表持久化缓存：
 * - 首次导入/扫描目录后自动将结果原子落盘至 `filesDir/library_cache.json`；
 * - 后续每次启动直接秒级读取缓存，不再重复扫描整个 SAF 目录，仅在用户手动点击刷新或增删目录时重新扫描。
 */
class LibraryCacheRepository(private val context: Context) {

    private val cacheFile: File
        get() = File(context.filesDir, "library_cache.json")

    suspend fun load(): CachedLibrary = withContext(Dispatchers.IO) {
        val file = cacheFile
        if (!file.isFile) return@withContext CachedLibrary()

        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val foldersArr = root.optJSONArray("folders") ?: JSONArray()
            val folders = buildSet {
                for (i in 0 until foldersArr.length()) {
                    val v = foldersArr.optString(i)
                    if (v.isNotBlank()) add(v)
                }
            }

            val tracksArr = root.optJSONArray("tracks") ?: JSONArray()
            val tracks = buildList(tracksArr.length()) {
                for (i in 0 until tracksArr.length()) {
                    val obj = tracksArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val uri = obj.optString("uriString")
                    if (id.isBlank() || uri.isBlank()) continue
                    add(
                        AudioTrack(
                            id = id,
                            uriString = uri,
                            fileName = obj.optString("fileName"),
                            title = obj.optString("title"),
                            bookTitle = obj.optString("bookTitle"),
                            author = obj.optString("author"),
                            trackNumber = if (obj.has("trackNumber") && !obj.isNull("trackNumber")) {
                                obj.optInt("trackNumber")
                            } else {
                                null
                            },
                            durationMs = obj.optLong("durationMs", 0L),
                            lrcUriString = obj.optString("lrcUriString").ifBlank { null },
                            srtUriString = obj.optString("srtUriString").ifBlank { null },
                            hasEmbeddedLyrics = obj.optBoolean("hasEmbeddedLyrics", false),
                            folderPath = obj.optString("folderPath"),
                        ),
                    )
                }
            }

            CachedLibrary(
                hasScannedOnce = true,
                scannedFolders = folders,
                tracks = tracks,
            )
        }.getOrElse { CachedLibrary() }
    }

    suspend fun save(folders: Set<String>, tracks: List<AudioTrack>) = withContext(Dispatchers.IO) {
        runCatching {
            val foldersArr = JSONArray()
            folders.forEach { foldersArr.put(it) }

            val tracksArr = JSONArray()
            tracks.forEach { t ->
                val obj = JSONObject().apply {
                    put("id", t.id)
                    put("uriString", t.uriString)
                    put("fileName", t.fileName)
                    put("title", t.title)
                    put("bookTitle", t.bookTitle)
                    put("author", t.author)
                    if (t.trackNumber != null) put("trackNumber", t.trackNumber)
                    put("durationMs", t.durationMs)
                    put("lrcUriString", t.lrcUriString.orEmpty())
                    put("srtUriString", t.srtUriString.orEmpty())
                    put("hasEmbeddedLyrics", t.hasEmbeddedLyrics)
                    put("folderPath", t.folderPath)
                }
                tracksArr.put(obj)
            }

            val root = JSONObject().apply {
                put("version", 1)
                put("folders", foldersArr)
                put("tracks", tracksArr)
            }

            val target = cacheFile
            val tmp = File(context.filesDir, "library_cache.json.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        runCatching { cacheFile.delete() }
    }
}
