package com.chapterpulse.core.model

enum class PlayMode(val label: String) {
    SEQUENTIAL("顺序播放"),
    REPEAT_ALL("列表循环"),
    REPEAT_ONE("单章循环"),
}

enum class SortOrder(val label: String) {
    CHAPTER_ASC("章节正序"),
    CHAPTER_DESC("章节倒序"),
    FILE_NAME_ASC("文件名排序"),
}

data class ChapterDescriptor(
    val fileName: String,
    val title: String? = null,
    val trackNumber: Int? = null,
)
