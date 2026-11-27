package com.compose.read.source

import android.annotation.SuppressLint
import android.webkit.*
import com.compose.read.db.appContext
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@SuppressLint("SetJavaScriptEnabled")
internal actual suspend fun renderSourceWebPage(request: SourceWebRequest): SourceWebResponse = withContext(Dispatchers.Main) {
    withTimeout(30_000) {
        val resource = request.sourceRegex.takeIf(String::isNotBlank)?.let(::Regex)
        val navigation = request.overrideUrlRegex.takeIf(String::isNotBlank)?.let(::Regex)
        val view = WebView(requireNotNull(appContext) { "网页运行环境尚未初始化" })
        try {
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.cacheMode = if (request.cacheFirst) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_NO_CACHE
            view.settings.userAgentString = request.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: view.settings.userAgentString
            val manager = CookieManager.getInstance()
            request.headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value?.split(';')?.forEach { pair ->
                suspendCancellableCoroutine { ready -> manager.setCookie(request.url, pair.trim()) { if (ready.isActive) ready.resume(Unit) } }
            }
            suspendCancellableCoroutine { continuation ->
                var evaluating = false
                fun finish(body: String) {
                    if (!continuation.isActive) return
                    val url = view.url?.takeUnless { it == "about:blank" } ?: request.url
                    manager.flush()
                    val cookies = listOf(request.url, url).distinct().flatMap { address ->
                        manager.getCookie(address)?.split(';')?.map { address to (it.trim() + "; Path=/") }.orEmpty()
                    }
                    continuation.resume(SourceWebResponse(body, url, cookies))
                }
                fun fail(message: String) { if (continuation.isActive) continuation.resumeWithException(IllegalStateException(message)) }
                if (request.waitForCookies.isNotEmpty()) launch {
                    while (continuation.isActive) {
                        val names = manager.getCookie(request.url).orEmpty().split(';')
                            .filter { '=' in it }.map { it.substringBefore('=').trim() }
                        if (request.waitForCookies.all { it in names }) { finish(""); break }
                        delay(100)
                    }
                }
                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(webView: WebView, req: WebResourceRequest): Boolean {
                        val url = req.url.toString()
                        if (navigation?.matches(url) == true) { finish(url); return true }
                        return req.url.scheme !in setOf("http", "https", "about", "data")
                    }
                    override fun onLoadResource(webView: WebView, url: String) {
                        if (resource?.matches(url) == true) finish(url)
                    }
                    override fun onReceivedError(webView: WebView, req: WebResourceRequest, error: WebResourceError) {
                        if (req.isForMainFrame) fail("网页加载失败：${error.description}")
                    }
                    override fun onReceivedHttpError(webView: WebView, req: WebResourceRequest, response: WebResourceResponse) {
                        if (req.isForMainFrame) fail("网页请求失败：HTTP ${response.statusCode}")
                    }
                    override fun onPageFinished(webView: WebView, url: String) {
                        if (evaluating || !continuation.isActive || request.waitForCookies.isNotEmpty()) return
                        evaluating = true
                        launch {
                            delay(request.delayMillis.coerceIn(0, 15_000))
                            if ((resource != null || navigation != null) && request.script.isBlank()) return@launch
                            val script = request.script.ifBlank { "document.documentElement.outerHTML" }
                            val wrapped = "(function(){try{return JSON.stringify({ok:true,value:(0,eval)(${JsonPrimitive(script)})});}catch(e){return JSON.stringify({ok:false,error:String(e)});}})()"
                            view.evaluateJavascript(wrapped) { raw ->
                                if (continuation.isActive) {
                                    runCatching {
                                        val text = BookSourceParser.json.parseToJsonElement(raw).sourceString()
                                        val envelope = BookSourceParser.json.parseToJsonElement(text) as JsonObject
                                        check(envelope["ok"].sourceString() == "true") { envelope["error"].sourceString() }
                                        envelope["value"].sourceString()
                                    }.onSuccess { if (resource == null && navigation == null) finish(it) }
                                        .onFailure { fail("网页脚本：${it.message}") }
                                }
                            }
                        }
                    }
                }
                when {
                    request.html != null -> view.loadDataWithBaseURL(request.url, request.html, "text/html", "UTF-8", null)
                    request.method == "POST" -> view.postUrl(request.url, request.body.encodeToByteArray())
                    else -> view.loadUrl(request.url, request.headers)
                }
            }
        } finally { view.stopLoading(); view.destroy() }
    }
}
