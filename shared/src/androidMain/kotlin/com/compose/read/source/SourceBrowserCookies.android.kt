package com.compose.read.source

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.CookieManagerCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import kotlin.coroutines.resume

private val profileSetupMutex = Mutex()

/** Assign a source profile before loading anything, including cookies and local storage. */
internal suspend fun configureSourceCookies(view: WebView, request: SourceWebRequest): CookieManager = profileSetupMutex.withLock {
    check(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
        WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) {
        "请更新 Android System WebView 后重试，以支持隔离的书源登录和安全 Cookie 同步"
    }
    require(request.cookieScope.isNotBlank()) { "网页缺少书源身份" }
    val digest = MessageDigest.getInstance("SHA-256").digest(request.cookieScope.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    val name = "reader-source-$digest"
    val isNew = name !in ProfileStore.getInstance().allProfileNames
    WebViewCompat.setProfile(view, name)
    val profile = WebViewCompat.getProfile(view)
    val manager = profile.cookieManager
    if (isNew) {
        // Older WebViews can reuse orphaned profile storage if the process exited
        // before profile metadata was saved. A new source must start unauthenticated.
        profile.webStorage.deleteAllData()
        suspendCancellableCoroutine { ready ->
            manager.removeAllCookies { if (ready.isActive) ready.resume(Unit) }
        }
    }
    for ((url, cookie) in request.cookies) {
        suspendCancellableCoroutine { ready ->
            manager.setCookie(url, cookie) { if (ready.isActive) ready.resume(Unit) }
        }
    }
    manager
}

internal fun sourceBrowserCookies(manager: CookieManager, urls: List<String>): List<Pair<String, String>> =
    urls.distinct().flatMap { url ->
        CookieManagerCompat.getCookieInfo(manager, url).map { header ->
            // Chromium includes a canonical domain even for host-only cookies. Domain
            // cookies have a leading dot; replaying the bare host as Domain would widen it.
            val attributes = header.split(';').filterIndexed { index, attribute ->
                index == 0 || !(attribute.substringBefore('=').trim().equals("domain", true) &&
                    !attribute.substringAfter('=').trim().startsWith('.')
                )
            }
            url to attributes.joinToString(";")
        }
    }
