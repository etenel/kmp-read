package com.compose.read.model

/**
 * 一本书的来源，区分远端书与本地导入书。
 */
enum class BookSource {
    /** 来自阅读书源网站的书。 */
    ONLINE,

    /** 用户本地导入的书（如 txt 文件）。 */
    LOCAL,
}

/**
 * 一本书的基础信息。
 * @param id 全局唯一标识
 * @param title 书名
 * @param author 作者
 * @param coverUrl 封面图地址，可为空表示无封面
 * @param description 简介
 * @param lastReadChapterId 最近阅读的章节 id，用于恢复阅读进度
 * @param source 书籍来源
 * @param sourceUrl 阅读书源标识，与导入规则的 bookSourceUrl 对应
 * @param bookUrl 网站书籍详情地址
 * @param tocUrl 网站目录地址
 * @param tags 书源返回的分类和标签，保留网站的展示顺序
 */
@kotlinx.serialization.Serializable
data class Book(
    val id: String,
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val description: String = "",
    val lastReadChapterId: String? = null,
    val source: BookSource = BookSource.ONLINE,
    val sourceUrl: String? = null,
    val bookUrl: String? = null,
    val tocUrl: String? = null,
    val tags: List<String> = emptyList(),
    val latestChapterTitle: String? = null,
    val readingChapterTitle: String? = null,
    val readingChapterIndex: Int = -1,
    val chapterCount: Int = 0,
) {
    val readingProgress: String
        get() = if (readingChapterIndex < 0) "尚未阅读" else "读到第 ${readingChapterIndex + 1}/$chapterCount 章"
}
