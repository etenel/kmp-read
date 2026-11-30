package com.compose.read

import com.compose.read.imports.EpubBookParser
import io.ktor.util.decodeBase64Bytes
import kotlin.test.*

class EpubBookParserTest {
    @Test
    fun givenEncodedManifestHref_whenImporting_thenResolvesArchivePathWithoutDoubleDecoding() {
        val bytes = "UEsDBBQAAAAIAOl0fl36YZq1OwAAAFIAAAAWAAAATUVUQS1JTkYvY29udGFpbmVyLnhtbLNJzs8rSczMSy2ysynKzy9Jy8xJLUYwFdJKc3J0CxJLMmyV/AOC9ZPy87P18gvSlPTtbPSR1OsjjAEAUEsDBBQAAAAIAOl0fl2taG4WigAAALcAAAAMAAAAT1BTL2Jvb2sub3BmRc5BCsIwEIXhq5RIVkVTg0IXSQTBgwzt1Aw2aUgGqbe3rYrr98P3TILuAXd0JkCkAQs7Q4yhot6KKaKofMbBis5DYsxSN/J2ktdWtk0t9Vk3h9lzGC9PzIWmaI+7wpBZVAF7gj2/EloBKY3UAS+B2vJ6DqNQzqg/WhJF/NgLuPAbuz5Yu++qfm/fUEsDBBQAAAgIAOl0fl06sVCpXwAAAGMAAAAZAAAAT1BTL2NoYXB0ZXIg5LiAKyUyMC54aHRtbLPJKMnNsbNJyk+ptLPJMLR7uWza89ULbPSBTJsCuyf75z6fOvP5yl3PFux53ND4ZMfaZ9PagYynXQue9m9/2t/1dO30l3MXPZ+572lHG1DkcUOTjX6BnY0+xDx9sOEAUEsBAhQDFAAAAAgA6XR+XfphmrU7AAAAUgAAABYAAAAAAAAAAAAAAIABAAAAAE1FVEEtSU5GL2NvbnRhaW5lci54bWxQSwECFAMUAAAACADpdH5drWhuFooAAAC3AAAADAAAAAAAAAAAAAAAgAFvAAAAT1BTL2Jvb2sub3BmUEsBAhQDFAAACAgA6XR+XTqxUKlfAAAAYwAAABkAAAAAAAAAAAAAAIABIwEAAE9QUy9jaGFwdGVyIOS4gCslMjAueGh0bWxQSwUGAAAAAAMAAwDFAAAAuQEAAAAA".decodeBase64Bytes()
        val book = EpubBookParser.parse(bytes, "路径测试")
        assertEquals("首章", book.chapters.single().title)
        assertContains(book.chapters.single().content, "保留空格、中文、加号及字面百分号。")
    }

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
