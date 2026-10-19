package com.compose.read

import com.compose.read.data.InMemoryBookRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InMemoryBookRepositoryTest {

    private val repository = InMemoryBookRepository()

    @Test
    fun givenSampleData_whenGetBooks_thenReturnsAllBooks() {
        val books = repository.getBooks()

        assertEquals(3, books.size)
        assertEquals("Kotlin 实战", books.first().title)
    }

    @Test
    fun givenExistingBookId_whenGetBook_thenReturnsBook() {
        val book = repository.getBook("book-1")

        assertNotNull(book)
        assertEquals("book-1", book.id)
    }

    @Test
    fun givenUnknownBookId_whenGetBook_thenReturnsNull() {
        val book = repository.getBook("does-not-exist")

        assertEquals(null, book)
    }

    @Test
    fun givenBookId_whenGetChapters_thenReturnsChaptersInOrder() {
        val chapters = repository.getChapters("book-1")

        assertEquals(5, chapters.size)
        assertEquals("book-1:0", chapters.first().id)
        assertEquals("book-1:4", chapters.last().id)
    }

    @Test
    fun givenExistingChapterId_whenGetChapter_thenReturnsChapter() {
        val chapter = repository.getChapter("book-2:1")

        assertNotNull(chapter)
        assertEquals("book-2:1", chapter.id)
        assertEquals(1, chapter.index)
    }

    @Test
    fun givenBookId_whenSaveReadingProgress_thenBookReflectsNewProgress() {
        val updated = repository.saveReadingProgress("book-3", "book-3:2")

        assertNotNull(updated)
        assertEquals("book-3:2", updated.lastReadChapterId)
        assertTrue(updated.lastReadChapterId == "book-3:2")
    }
}
