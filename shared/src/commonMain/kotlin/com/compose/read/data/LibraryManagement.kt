package com.compose.read.data

import com.compose.read.model.*
import kotlinx.serialization.Serializable

@Serializable data class ReadingPosition(val chapterId: String, val offset: Int)
@Serializable data class ReadingBookmark(val chapterId: String, val chapterTitle: String, val offset: Int, val excerpt: String)
@Serializable data class BackupBook(val book: Book, val chapters: List<Chapter>, val onShelf: Boolean = true)
@Serializable data class LibraryBackup(val format: String = "kmpRead", val version: Int = 1, val books: List<BackupBook>, val sources: List<String>, val settings: Map<String, String>)
data class CacheSummary(val bookId: String, val title: String, val chapters: Int, val cached: Int, val characters: Long, val local: Boolean)
data class DownloadProgress(val completed: Int, val total: Int, val failed: Int)
