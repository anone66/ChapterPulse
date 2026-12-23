package com.chapterpulse.core

import com.chapterpulse.core.chapter.ChapterSorter
import com.chapterpulse.core.model.ChapterDescriptor
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterSorterTest {

    @Test
    fun sortsTextToVideoToolExportedChaptersCorrectly() {
        val raw = listOf(
            ChapterDescriptor("010_第10章 决战.mp3", "第10章 决战", 10),
            ChapterDescriptor("002_第2章 破庙.mp3", "第2章 破庙", 2),
            ChapterDescriptor("001_第1章 正文.mp3", "第1章 正文", 1),
            ChapterDescriptor("100_第100章 终幕.mp3", "第100章 终幕", 100),
            ChapterDescriptor("011_第11章 黎明.mp3", "第11章 黎明", 11),
        )

        val sorted = ChapterSorter.sortByChapter(raw) { it }.map { it.fileName }
        assertEquals(
            listOf(
                "001_第1章 正文.mp3",
                "002_第2章 破庙.mp3",
                "010_第10章 决战.mp3",
                "011_第11章 黎明.mp3",
                "100_第100章 终幕.mp3",
            ),
            sorted,
        )
    }

    @Test
    fun sortsChineseNumeralsAndPrologueExtraCorrectly() {
        val raw = listOf(
            ChapterDescriptor("番外 往事.mp3"),
            ChapterDescriptor("第十二章 惊变.mp3"),
            ChapterDescriptor("第二章 雨夜.mp3"),
            ChapterDescriptor("楔子.mp3"),
            ChapterDescriptor("第一百零五章 归途.mp3"),
            ChapterDescriptor("第十章 风起.mp3"),
            ChapterDescriptor("第一章 初遇.mp3"),
        )

        val sorted = ChapterSorter.sortByChapter(raw) { it }.map { it.fileName }
        assertEquals(
            listOf(
                "楔子.mp3",
                "第一章 初遇.mp3",
                "第二章 雨夜.mp3",
                "第十章 风起.mp3",
                "第十二章 惊变.mp3",
                "第一百零五章 归途.mp3",
                "番外 往事.mp3",
            ),
            sorted,
        )
    }

    @Test
    fun sortsVolumesBeforeChapters() {
        val raw = listOf(
            ChapterDescriptor("第二卷 第一章 新篇.mp3"),
            ChapterDescriptor("第一卷 第十章 卷尾.mp3"),
            ChapterDescriptor("第一卷 第二章 起航.mp3"),
        )

        val sorted = ChapterSorter.sortByChapter(raw) { it }.map { it.fileName }
        assertEquals(
            listOf(
                "第一卷 第二章 起航.mp3",
                "第一卷 第十章 卷尾.mp3",
                "第二卷 第一章 新篇.mp3",
            ),
            sorted,
        )
    }

    @Test
    fun parsesComplexChineseNumbers() {
        assertEquals(10L, ChapterSorter.parseChineseOrArabicNumber("十"))
        assertEquals(15L, ChapterSorter.parseChineseOrArabicNumber("十五"))
        assertEquals(105L, ChapterSorter.parseChineseOrArabicNumber("一百零五"))
        assertEquals(2340L, ChapterSorter.parseChineseOrArabicNumber("两千三百四十"))
        assertEquals(10008L, ChapterSorter.parseChineseOrArabicNumber("一万零八"))
    }

    @Test
    fun cleansDisplayTitleFromPrefix() {
        assertEquals("第1章 正文", ChapterSorter.cleanDisplayTitle("001_第1章 正文.mp3"))
        assertEquals("第一章 起点", ChapterSorter.cleanDisplayTitle("001_foo.mp3", id3Title = "第一章 起点"))
    }
}
