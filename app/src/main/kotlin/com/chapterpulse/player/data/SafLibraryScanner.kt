package com.chapterpulse.player.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.chapterpulse.core.chapter.ChapterSorter
import com.chapterpulse.core.lyrics.Id3LyricsParser
import com.chapterpulse.core.model.ChapterDescriptor
import com.chapterpulse.core.model.Id3Metadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 基于 Android SAF（Storage Access Framework）的本地目录扫描器：
 * - 递归扫描用户授权的有声书文件夹；
 * - 精准匹配同目录下同名 `.lrc` 与 `.srt` 字幕文件（同时兼容 textToVideoTool 素材包每章子目录）；
 * - 快速读取 MP3 ID3v2.3/v2.4 标签（书名/章节名/作者/音轨号/内嵌同步歌词标识）与精确时长；
 * - 按书名自动分组并按智能章节序排列。
 */
class SafLibraryScanner(private val context: Context) {

    companion object {
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "wav", "flac", "ogg", "aac", "opus")
        private const val MAX_SCAN_DEPTH = 5
    }

    suspend fun scanFolders(folderUris: Set<String>): List<AudioTrack> = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<String, AudioTrack>()
        for (uriStr in folderUris) {
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val root = DocumentFile.fromTreeUri(context, treeUri) ?: continue
            if (!root.exists() || !root.isDirectory) continue
            val rootName = root.name?.trim().orEmpty().ifEmpty { "本地有声书" }
            scanDirectory(
                dir = root,
                parentDirName = null,
                currentDirName = rootName,
                depth = 0,
                out = collected,
            )
        }
        ChapterSorter.sortByChapter(collected.values.toList()) { track ->
            ChapterDescriptor(
                fileName = track.fileName,
                title = track.title,
                trackNumber = track.trackNumber,
            )
        }
    }

    private fun scanDirectory(
        dir: DocumentFile,
        parentDirName: String?,
        currentDirName: String,
        depth: Int,
        out: MutableMap<String, AudioTrack>,
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        val children = runCatching { dir.listFiles() }.getOrElse { emptyArray() }
        if (children.isEmpty()) return

        val audioFiles = mutableListOf<DocumentFile>()
        val lrcByStem = HashMap<String, String>()
        val srtByStem = HashMap<String, String>()
        val subDirs = mutableListOf<DocumentFile>()

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                subDirs.add(child)
                continue
            }
            if (!child.isFile) continue
            val ext = name.substringAfterLast('.', "").lowercase()
            val stem = name.substringBeforeLast('.').lowercase()
            when {
                ext in AUDIO_EXTENSIONS -> audioFiles.add(child)
                ext == "lrc" -> lrcByStem[stem] = child.uri.toString()
                ext == "srt" -> srtByStem[stem] = child.uri.toString()
            }
        }

        // If a directory contains exactly 1 audio file matching its folder name (textToVideoTool bundle export),
        // group it under its parent book folder name instead of creating a 1-chapter book.
        val isSingleChapterBundleDir = audioFiles.size == 1 && !parentDirName.isNullOrBlank() &&
            audioFiles[0].name?.substringBeforeLast('.')?.equals(currentDirName, ignoreCase = true) == true
        val fallbackBookName = if (isSingleChapterBundleDir) parentDirName!! else currentDirName

        for (audioFile in audioFiles) {
            val fileName = audioFile.name ?: continue
            val uriStr = audioFile.uri.toString()
            if (out.containsKey(uriStr)) continue

            val stem = fileName.substringBeforeLast('.').lowercase()
            val lrcUri = lrcByStem[stem]
            val srtUri = srtByStem[stem]

            val id3 = readId3Header(audioFile.uri)
            val durationMs = readAudioDurationMs(audioFile.uri)

            val bookTitle = id3.album?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackBookName
            val author = id3.artist?.trim()?.takeIf { it.isNotEmpty() } ?: "本地收藏"
            val displayTitle = ChapterSorter.cleanDisplayTitle(fileName, id3.title)

            out[uriStr] = AudioTrack(
                id = uriStr,
                uriString = uriStr,
                fileName = fileName,
                title = displayTitle,
                bookTitle = bookTitle,
                author = author,
                trackNumber = id3.trackNumber,
                durationMs = durationMs,
                lrcUriString = lrcUri,
                srtUriString = srtUri,
                hasEmbeddedLyrics = id3.embeddedLyrics != null && !id3.embeddedLyrics!!.isEmpty,
                folderPath = currentDirName,
            )
        }

        for (sub in subDirs) {
            val subName = sub.name?.trim().orEmpty().ifEmpty { currentDirName }
            // Skip image-only asset folders from textToVideoTool bundles for faster scanning
            if (subName.equals("images", ignoreCase = true) || subName.equals("cache", ignoreCase = true)) {
                continue
            }
            scanDirectory(
                dir = sub,
                parentDirName = currentDirName,
                currentDirName = subName,
                depth = depth + 1,
                out = out,
            )
        }
    }

    private fun readId3Header(uri: Uri): Id3Metadata {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                Id3LyricsParser.parse(stream)
            } ?: Id3Metadata()
        }.getOrElse { Id3Metadata() }
    }

    private fun readAudioDurationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }
}
