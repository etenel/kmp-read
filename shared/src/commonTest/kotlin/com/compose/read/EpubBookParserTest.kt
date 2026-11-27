package com.compose.read

import com.compose.read.imports.EpubBookParser
import io.ktor.util.decodeBase64Bytes
import kotlin.test.*

class EpubBookParserTest {
    @Test
    fun givenDeflatedEpub_whenImportingOnEitherPlatform_thenDecodesChineseSpineContent() {
        val book = EpubBookParser.parse(fixture.decodeBase64Bytes(), "备用书名")
        assertEquals("跨平台 EPUB", book.book.title)
        assertEquals("第一章 春风", book.chapters.single().title)
        assertTrue(book.chapters.single().content.contains("原生解压后的中文正文。"))
    }

    // Three small, deflated files: container, OPF and a UTF-8 XHTML chapter.
    private val fixture = "UEsDBBQAAAAIANhYel0bR3EGQAAAAFcAAAAWAAAATUVUQS1JTkYvY29udGFpbmVyLnhtbLNJzs8rSczMSy2ysynKzy9Jy8xJLUYwFdJKc3J0CxJLMmyV/F2dAoL1CxKTsxPTU/XyC9KU9O1s9JE06SPMAgBQSwMEFAAAAAgA2Fh6XY9oKNWxAAAA9QAAABEAAABPRUJQUy9wYWNrYWdlLm9wZkXPQQrCMBAF0KuEbMUObkuaheDejQcYkmkbTNLQjlBP4TVcCi7EAxU8hrXWuhv4n8cfldAcsSLRBx+73JpC1swpB0in1mdNW4E1QJ4CRe5gk21AahWI0SKjVtbk7NiTfj2uw/M+XG5itz9sFSyBgn87YHQldayVYwrC2UI2kaSoWyqnM+trDl6KQNbhms+JCokpeWeQXRNhilfjVgkfeOG65CJ91ZEa4R849eYU5l/1G1BLAwQUAAAACADYWHpdl8XVYFgAAABbAAAADwAAAE9FQlBTL29uZS54aHRtbLPJKMnNsbNJyk+ptLPJMLR7vmbNkx0Nz1cvUHg2Y+nLxX02+kBBmwK7p33zn0+Z/2L54qd93U8n9D2f1fJkx9pn09qfrV0MJB83NNnoF9jZ6EPM0QcbCgBQSwECFAMUAAAACADYWHpdG0dxBkAAAABXAAAAFgAAAAAAAAAAAAAAgAEAAAAATUVUQS1JTkYvY29udGFpbmVyLnhtbFBLAQIUAxQAAAAIANhYel2PaCjVsQAAAPUAAAARAAAAAAAAAAAAAACAAXQAAABPRUJQUy9wYWNrYWdlLm9wZlBLAQIUAxQAAAAIANhYel2XxdVgWAAAAFsAAAAPAAAAAAAAAAAAAACAAVQBAABPRUJQUy9vbmUueGh0bWxQSwUGAAAAAAMAAwDAAAAA2QEAAAAA"
}
