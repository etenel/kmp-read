package com.compose.read.data

import com.compose.read.network.createHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*

/** Explicit push/pull. Conditional writes detect a concurrent remote change. */
object WebDavBackup {
    suspend fun upload(url: String, user: String, password: String, backup: String) {
        val client = createHttpClient()
        try { upload(client, url, user, password, backup) } finally { client.close() }
    }

    internal suspend fun upload(client: HttpClient, url: String, user: String, password: String, backup: String) {
        require(Url(url).protocol == URLProtocol.HTTPS) { "请使用 HTTPS 备份文件地址" }
        val head = client.request(url) {
            method = HttpMethod.Head; basicAuth(user, password)
            expectSuccess = false
        }
        require(head.status.value in setOf(200, 404)) { "WebDAV 检查失败：HTTP ${head.status.value}" }
        val etag = head.headers[HttpHeaders.ETag]
        require(head.status.value == 404 || etag != null) { "远端文件已存在，但服务器未提供版本信息。请改用新的文件名。" }
        val response = client.request(url) {
            method = HttpMethod.Put; basicAuth(user, password); expectSuccess = false
            header(HttpHeaders.ContentType, "application/json; charset=utf-8")
            if (etag != null) header(HttpHeaders.IfMatch, etag) else header(HttpHeaders.IfNoneMatch, "*")
            setBody(backup)
        }
        check(response.status.value in 200..299) {
            if (response.status.value == 412) "远端备份已被其他设备修改，请重新检查后再上传" else "WebDAV 上传失败：HTTP ${response.status.value}"
        }
    }
    suspend fun download(url: String, user: String, password: String): String {
        require(Url(url).protocol == URLProtocol.HTTPS) { "请使用 HTTPS 备份文件地址" }
        val client = createHttpClient()
        return try {
            val response = client.request(url) { basicAuth(user, password); expectSuccess = false }
            check(response.status.value == 200) { "WebDAV 下载失败：HTTP ${response.status.value}" }
            response.bodyAsText().also { require(it.length <= 100_000_000) { "备份超过大小限制" } }
        } finally { client.close() }
    }
}
