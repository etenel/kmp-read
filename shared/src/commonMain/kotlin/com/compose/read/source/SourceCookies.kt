package com.compose.read.source

import io.ktor.http.*
import com.compose.read.network.sourceTransportUrl
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** Cookie attributes are retained across restarts, including host-only scope and expiration. */
internal class SourceCookies(sourceUrl: String, private val store: () -> SourceStateStore) {
    // The legacy global jar cannot be safely attributed to a source; never migrate it.
    private val storageKey = "http.cookies:${sourceUrl.length}:$sourceUrl"
    private companion object { val mutex = Mutex() }
    @Serializable private data class Saved(
        val name: String, val value: String, val domain: String, val path: String,
        val secure: Boolean, val httpOnly: Boolean, val hostOnly: Boolean, val expires: Long?,
    )
    private fun load(): List<Saved> = store().get(storageKey)?.let {
        runCatching { BookSourceParser.json.decodeFromString<List<Saved>>(it) }.getOrNull()
    }.orEmpty().filter { it.expires == null || it.expires > GMTDate().timestamp }
    private fun save(values: List<Saved>) { store().put(storageKey, BookSourceParser.json.encodeToString(values.takeLast(500))) }
    private fun site(url: String): Url = Url(sourceTransportUrl(
        if ("://" in url) url else "https://${url.removePrefix("//")}",
    ))
    suspend fun header(url: String, key: String? = null, includeHttpOnly: Boolean = true): String = mutex.withLock {
        val site = site(url)
        val requestPath = site.encodedPath.ifBlank { "/" }
        val matches = load().filter { c ->
            (if (c.hostOnly) site.host.equals(c.domain, true) else site.host.equals(c.domain, true) || site.host.endsWith(".${c.domain}", true)) &&
                (requestPath == c.path || requestPath.startsWith(c.path.let { if (it.endsWith('/')) it else "$it/" })) &&
                (!c.secure || site.protocol == URLProtocol.HTTPS) && (includeHttpOnly || !c.httpOnly)
        }.sortedByDescending { it.path.length }
        if (key != null) matches.firstOrNull { it.name == key }?.value.orEmpty() else matches.joinToString("; ") { "${it.name}=${it.value}" }
    }
    suspend fun add(url: String, headers: List<String>) = mutex.withLock {
        val site = site(url)
        val values = load().toMutableList()
        for (header in headers) {
            val cookie = runCatching { parseServerSetCookieHeader(header) }.getOrNull() ?: continue
            val domain = cookie.domain?.trimStart('.')?.lowercase() ?: site.host.lowercase()
            if (!site.host.equals(domain, true) && !site.host.endsWith(".$domain", true)) continue
            // A server cannot set a cookie for a top-level suffix.
            if (cookie.domain != null && '.' !in domain && domain != site.host) continue
            val path = cookie.path?.takeIf { it.startsWith('/') } ?: site.encodedPath.substringBeforeLast('/', "").ifBlank { "/" }
            val expires = if (cookie.maxAge > 0) GMTDate().timestamp + cookie.maxAge * 1000L else cookie.expires?.timestamp
            values.removeAll { it.name == cookie.name && it.domain == domain && it.path == path }
            val explicitlyDeleted = Regex("(?i)(?:^|;)\\s*max-age\\s*=\\s*(-?\\d+)").find(header)?.groupValues?.get(1)?.toLongOrNull()?.let { it <= 0 } == true
            if (!explicitlyDeleted && (expires == null || expires > GMTDate().timestamp)) {
                values += Saved(cookie.name, cookie.value, domain, path, cookie.secure, cookie.httpOnly, cookie.domain == null, expires)
            }
        }
        save(values)
    }
    suspend fun snapshot(): List<Pair<String, String>> = mutex.withLock {
        load().map { cookie ->
            "${if (cookie.secure) "https" else "http"}://${cookie.domain}${cookie.path}" to buildString {
                append("${cookie.name}=${cookie.value}; Path=${cookie.path}")
                if (!cookie.hostOnly) append("; Domain=${cookie.domain}")
                if (cookie.secure) append("; Secure")
                if (cookie.httpOnly) append("; HttpOnly")
                cookie.expires?.let { append("; Expires=${GMTDate(it).toHttpDate()}") }
            }
        }
    }

    suspend fun remove(url: String) = mutex.withLock { val host = site(url).host; save(load().filterNot { it.domain == host || host.endsWith(".${it.domain}") }) }
}
