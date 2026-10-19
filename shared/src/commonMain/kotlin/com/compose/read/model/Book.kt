package com.compose.read.model

/**
 * 一本书的基础信息。
 * @param id 全局唯一标识
 * @param title 书名
 * @param author 作者
 * @param coverUrl 封面图地址，可为空表示无封面
 * @param description 简介
 * @param lastReadChapterId 最近阅读的章节 id，用于恢复阅读进度
 */
data class Book(
    val id: String,
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val description: String = "",
    val lastReadChapterId: String? = null,
)
