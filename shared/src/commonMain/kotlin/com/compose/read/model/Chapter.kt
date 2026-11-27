package com.compose.read.model

/**
 * 一章的内容。
 * @param id 全局唯一标识；在线章节按地址生成，目录重排时保持稳定
 * @param bookId 所属书籍 id
 * @param index 章节序号（从 0 开始）
 * @param title 章节标题
 * @param content 正文内容
 */
@kotlinx.serialization.Serializable
data class Chapter(
    val id: String,
    val bookId: String,
    val index: Int,
    val title: String,
    val content: String,
    /** 在线章节地址；本地 txt 章节为空。 */
    val url: String? = null,
)
