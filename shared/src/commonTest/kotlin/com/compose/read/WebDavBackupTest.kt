package com.compose.read

import com.compose.read.data.WebDavBackup
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class WebDavBackupTest {
    @Test
    fun givenRemoteVersion_whenAnotherDeviceChangesIt_thenRejectsOverwrite() = runTest {
        var writes = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Head) respond("", headers = headersOf(HttpHeaders.ETag, "\"version-1\""))
            else {
                writes++
                assertEquals("\"version-1\"", request.headers[HttpHeaders.IfMatch])
                respond("", HttpStatusCode.PreconditionFailed)
            }
        })
        try {
            val error = assertFailsWith<IllegalStateException> {
                WebDavBackup.upload(client, "https://backup.test/books.json", "user", "secret", "{}")
            }
            assertTrue(error.message.orEmpty().contains("已被其他设备修改"))
            assertEquals(1, writes)
        } finally { client.close() }
    }

    @Test
    fun givenExistingFileWithoutVersion_whenUploading_thenLeavesRemoteUntouched() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Head, request.method)
            respond("")
        })
        try {
            assertFailsWith<IllegalArgumentException> {
                WebDavBackup.upload(client, "https://backup.test/books.json", "user", "secret", "{}")
            }
        } finally { client.close() }
    }

    @Test
    fun givenMissingRemoteFile_whenUploading_thenOnlyCreatesIfStillAbsent() = runTest {
        var created = false
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Head) respond("", HttpStatusCode.NotFound)
            else {
                assertEquals("*", request.headers[HttpHeaders.IfNoneMatch])
                created = true
                respond("", HttpStatusCode.Created)
            }
        })
        try {
            WebDavBackup.upload(client, "https://backup.test/books.json", "user", "secret", "{}")
            assertTrue(created)
        } finally { client.close() }
    }
}
