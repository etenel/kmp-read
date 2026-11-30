@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source

import io.ktor.http.toHttpDate
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.*
import platform.WebKit.*
import kotlin.coroutines.resume

// Accessed only on Main. Never use WebKit's shared default store for source scripts.
private val sourceBrowserStores = mutableMapOf<String, WKWebsiteDataStore>()

internal fun sourceBrowserConfiguration(sourceUrl: String): WKWebViewConfiguration {
    require(sourceUrl.isNotBlank()) { "网页缺少书源身份" }
    return WKWebViewConfiguration().apply {
        websiteDataStore = sourceBrowserStores.getOrPut(sourceUrl) { WKWebsiteDataStore.nonPersistentDataStore() }
    }
}

internal suspend fun seedSourceCookies(store: WKHTTPCookieStore, request: SourceWebRequest) {
    for ((url, header) in request.cookies) {
        val address = NSURL(string = url) ?: continue
        for (cookie in NSHTTPCookie.cookiesWithResponseHeaderFields(mapOf("Set-Cookie" to header), address).filterIsInstance<NSHTTPCookie>()) {
            suspendCancellableCoroutine { ready ->
                store.setCookie(cookie) { if (ready.isActive) ready.resume(Unit) }
            }
        }
    }
}

internal fun sourceCookieHeader(cookie: NSHTTPCookie): Pair<String, String> =
    "${if (cookie.secure) "https" else "http"}://${cookie.domain.trimStart('.')}${cookie.path}" to buildString {
        append("${cookie.name}=${cookie.value}; Path=${cookie.path}")
        if (cookie.domain.startsWith('.')) append("; Domain=${cookie.domain}")
        if (cookie.secure) append("; Secure")
        if (cookie.HTTPOnly) append("; HttpOnly")
        cookie.expiresDate?.let { append("; Expires=${GMTDate((it.timeIntervalSince1970 * 1000).toLong()).toHttpDate()}") }
    }
