package com.chapterpulse.core.chapter

import com.chapterpulse.core.model.ChapterDescriptor

/**
 * 智能小说章节排序引擎：
 * 1. 识别 textToVideoTool 导出格式 `001_第1章 正文.mp3`
 * 2. 识别中文数字与阿拉伯数字章节：`第1章`、`第十章`、`第一百二十三回`、`第两千零五节`、`Chapter 12`、`Ep.3`
 * 3. 识别卷/部 + 章组合：`第一卷 第三章`、`Vol.2 Ch.10`
 * 4. 识别序章/楔子/前言（排前）与番外/尾声/后记（排后）
 * 5. 支持 ID3 TRCK 音轨号与自然数字排序（Natural Sort）兜底，彻底杜绝 `1, 10, 11, 2` 乱序。
 */
object ChapterSorter {

    private val LEADING_INDEX_REGEX = Regex("""^\s*(\d{1,6})[\s._\-—]+""")
    private val VOLUME_REGEX = Regex(
        """(?:第\s*([零〇一二两三四五六七八九十百千万0-9]+)\s*[卷部册季辑]|(?:vol(?:ume)?|book|part|season)[\s._\-]*(\d+))""",
        RegexOption.IGNORE_CASE,
    )
    private val CHAPTER_REGEX = Regex(
        """(?:第\s*([零〇一二两三四五六七八九十百千万0-9]+)\s*[章节回集话篇幕节]|(?:ch(?:apter)?|ep(?:isode)?)[\s._\-]*(\d+))""",
        RegexOption.IGNORE_CASE,
    )
    private val PROLOGUE_REGEX = Regex("""(?:序章|序幕|楔子|引子|前言|序言|prologue|intro)""", RegexOption.IGNORE_CASE)
    private val EXTRA_REGEX = Regex("""(?:番外|外传|尾声|后记|终章|完结感言|epilogue|extra|bonus)""", RegexOption.IGNORE_CASE)
    private val NATURAL_TOKEN_REGEX = Regex("""(\d+|\D+)""")

    data class SortKey(
        val sectionBucket: Int,   // 0 = prologue, 1 = main chapter, 2 = extra/epilogue
        val volumeNumber: Long,
        val chapterNumber: Long,
        val leadingPrefix: Long,
        val trackNumber: Int,
        val normalizedName: String,
    ) : Comparable<SortKey> {
        override fun compareTo(other: SortKey): Int {
            sectionBucket.compareTo(other.sectionBucket).takeIf { it != 0 }?.let { return it }
            volumeNumber.compareTo(other.volumeNumber).takeIf { it != 0 }?.let { return it }
            chapterNumber.compareTo(other.chapterNumber).takeIf { it != 0 }?.let { return it }
            leadingPrefix.compareTo(other.leadingPrefix).takeIf { it != 0 }?.let { return it }
            trackNumber.compareTo(other.trackNumber).takeIf { it != 0 }?.let { return it }
            return compareNatural(normalizedName, other.normalizedName)
        }
    }

    fun extractSortKey(descriptor: ChapterDescriptor): SortKey {
        val baseName = descriptor.fileName.substringBeforeLast('.')
        val title = descriptor.title?.trim().orEmpty()
        val combined = if (title.isNotEmpty() && title != baseName) "$baseName $title" else baseName

        val leadingPrefix = LEADING_INDEX_REGEX.find(baseName)?.groupValues?.get(1)?.toLongOrNull()
        val volumeNum = extractNumber(VOLUME_REGEX, combined)
        val chapterNum = extractNumber(CHAPTER_REGEX, title) ?: extractNumber(CHAPTER_REGEX, baseName)
        val trackNum = descriptor.trackNumber?.takeIf { it > 0 }

        val hasExplicitOrder = leadingPrefix != null || chapterNum != null || trackNum != null
        val isPrologue = PROLOGUE_REGEX.containsMatchIn(combined)
        val isExtra = EXTRA_REGEX.containsMatchIn(combined)

        // If `001_序章` or `001_第1章` has explicit leading index from textToVideoTool, respect it cleanly
        val bucket = when {
            isPrologue && chapterNum == null && leadingPrefix == null -> 0
            isExtra && chapterNum == null && leadingPrefix == null -> 2
            else -> 1
        }

        val resolvedChapter = when {
            chapterNum != null -> chapterNum
            leadingPrefix != null -> leadingPrefix
            trackNum != null -> trackNum.toLong()
            isPrologue -> 0L
            else -> Long.MAX_VALUE
        }

        return SortKey(
            sectionBucket = bucket,
            volumeNumber = volumeNum ?: 0L,
            chapterNumber = resolvedChapter,
            leadingPrefix = leadingPrefix ?: Long.MAX_VALUE,
            trackNumber = trackNum ?: Int.MAX_VALUE,
            normalizedName = baseName.lowercase(),
        )
    }

    fun <T> sortByChapter(
        items: List<T>,
        descending: Boolean = false,
        descriptorProvider: (T) -> ChapterDescriptor,
    ): List<T> {
        val sorted = items.sortedWith(compareBy { extractSortKey(descriptorProvider(it)) })
        return if (descending) sorted.reversed() else sorted
    }

    fun <T> sortByNaturalFileName(
        items: List<T>,
        fileNameProvider: (T) -> String,
    ): List<T> = items.sortedWith { a, b ->
        compareNatural(fileNameProvider(a).lowercase(), fileNameProvider(b).lowercase())
    }

    /**
     * Extract a clean display chapter title from filenames like `001_第1章 正文.mp3`.
     */
    fun cleanDisplayTitle(fileName: String, id3Title: String? = null): String {
        val preferred = id3Title?.trim().orEmpty()
        if (preferred.isNotEmpty()) return preferred
        val base = fileName.substringBeforeLast('.').trim()
        val stripped = base.replace(LEADING_INDEX_REGEX, "").trim()
        return stripped.ifEmpty { base }
    }

    /**
     * Parse Chinese numerals up to tens of thousands (e.g. `十二` -> 12, `一百零五` -> 105, `两千三百四十` -> 2340).
     */
    fun parseChineseOrArabicNumber(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { return it }

        var total = 0L
        var section = 0L
        var currentDigit = -1L

        for (ch in text) {
            val digit = chineseDigitValue(ch)
            if (digit >= 0) {
                currentDigit = digit
                continue
            }
            when (ch) {
                '十' -> {
                    val v = if (currentDigit == -1L) 1L else currentDigit
                    section += v * 10L
                    currentDigit = -1L
                }
                '百' -> {
                    val v = if (currentDigit == -1L) 1L else currentDigit
                    section += v * 100L
                    currentDigit = -1L
                }
                '千' -> {
                    val v = if (currentDigit == -1L) 1L else currentDigit
                    section += v * 1000L
                    currentDigit = -1L
                }
                '万' -> {
                    if (currentDigit >= 0) {
                        section += currentDigit
                        currentDigit = -1L
                    }
                    total += (if (section == 0L) 1L else section) * 10000L
                    section = 0L
                }
                else -> return null
            }
        }
        if (currentDigit >= 0) {
            section += currentDigit
        }
        return total + section
    }

    private fun chineseDigitValue(ch: Char): Long = when (ch) {
        '零', '〇' -> 0L
        '一', '壹' -> 1L
        '二', '两', '兩', '贰' -> 2L
        '三', '叁' -> 3L
        '四', '肆' -> 4L
        '五', '伍' -> 5L
        '六', '陆' -> 6L
        '七', '柒' -> 7L
        '八', '捌' -> 8L
        '九', '玖' -> 9L
        else -> -1L
    }

    private fun extractNumber(regex: Regex, text: String): Long? {
        val match = regex.find(text) ?: return null
        val g1 = match.groupValues.getOrNull(1).orEmpty()
        if (g1.isNotEmpty()) return parseChineseOrArabicNumber(g1)
        val g2 = match.groupValues.getOrNull(2).orEmpty()
        if (g2.isNotEmpty()) return g2.toLongOrNull()
        return null
    }

    fun compareNatural(a: String, b: String): Int {
        val tokensA = NATURAL_TOKEN_REGEX.findAll(a).map { it.value }.toList()
        val tokensB = NATURAL_TOKEN_REGEX.findAll(b).map { it.value }.toList()
        val count = minOf(tokensA.size, tokensB.size)
        for (i in 0 until count) {
            val ta = tokensA[i]
            val tb = tokensB[i]
            if (ta == tb) continue
            val na = ta.toBigIntegerOrNull()
            val nb = tb.toBigIntegerOrNull()
            val cmp = if (na != null && nb != null) na.compareTo(nb) else ta.compareTo(tb)
            if (cmp != 0) return cmp
        }
        return tokensA.size.compareTo(tokensB.size)
    }
}
