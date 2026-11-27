@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source

import kotlinx.coroutines.*
import platform.Foundation.*
import platform.WebKit.*
import platform.CoreGraphics.CGRectZero
import kotlinx.cinterop.readValue
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal actual suspend fun renderSourceWebPage(request: SourceWebRequest): SourceWebResponse = withContext(Dispatchers.Main) {
    withTimeout(30_000) {
        val resource = request.sourceRegex.takeIf(String::isNotBlank)?.let(::Regex)
        val navigation = request.overrideUrlRegex.takeIf(String::isNotBlank)?.let(::Regex)
        val configuration = WKWebViewConfiguration()
        val view = WKWebView(CGRectZero.readValue(), configuration)
        var delegate: WKNavigationDelegateProtocol? = null
        var messageHandler: WKScriptMessageHandlerProtocol? = null
        try {
            view.customUserAgent = request.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            val cookieStore = configuration.websiteDataStore.httpCookieStore
            val host = NSURL(string = request.url)?.host ?: error("网页地址无效")
            request.headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value?.split(';')?.forEach { pair ->
                val name = pair.substringBefore('=').trim()
                if (name.isNotBlank() && '=' in pair) {
                    val cookie = NSHTTPCookie.cookieWithProperties(mapOf(
                        NSHTTPCookieName to name, NSHTTPCookieValue to pair.substringAfter('=').trim(),
                        NSHTTPCookieDomain to host, NSHTTPCookiePath to "/"
                    ))
                    if (cookie != null) suspendCancellableCoroutine { ready ->
                        cookieStore.setCookie(cookie) { if (ready.isActive) ready.resume(Unit) }
                    }
                }
            }
            suspendCancellableCoroutine { continuation ->
                var completing = false
                fun finish(body: String) {
                    if (!continuation.isActive || completing) return
                    completing = true
                    val finalUrl = view.URL?.absoluteString?.takeUnless { it == "about:blank" } ?: request.url
                    cookieStore.getAllCookies { values ->
                        if (!continuation.isActive) return@getAllCookies
                        val hosts = listOf(request.url, finalUrl).mapNotNull { NSURL(string = it)?.host }
                        val cookies = values.orEmpty().filterIsInstance<NSHTTPCookie>().filter { cookie ->
                            hosts.any { it == cookie.domain.trimStart('.') || it.endsWith(".${cookie.domain.trimStart('.')}") }
                        }.map { cookie ->
                            "${if (cookie.secure) "https" else "http"}://${cookie.domain.trimStart('.')}${cookie.path}" to buildString {
                                append("${cookie.name}=${cookie.value}; Path=${cookie.path}")
                                if (cookie.domain.startsWith('.')) append("; Domain=${cookie.domain}")
                                if (cookie.secure) append("; Secure")
                                if (cookie.HTTPOnly) append("; HttpOnly")
                            }
                        }
                        continuation.resume(SourceWebResponse(body, finalUrl, cookies))
                    }
                }
                fun fail(message: String) {
                    if (continuation.isActive && !completing) continuation.resumeWithException(IllegalStateException(message))
                }
                if (request.waitForCookies.isNotEmpty()) launch {
                    // A session cookie can arrive before unrelated page resources finish loading.
                    while (continuation.isActive && !completing) {
                        val names = suspendCancellableCoroutine<Set<String>> { ready ->
                            cookieStore.getAllCookies { values ->
                                if (ready.isActive) ready.resume(values.orEmpty().filterIsInstance<NSHTTPCookie>()
                                    .filter { host == it.domain.trimStart('.') || host.endsWith(".${it.domain.trimStart('.')}") }
                                    .map { it.name }.toSet())
                            }
                        }
                        if (request.waitForCookies.all { it in names }) { finish(""); break }
                        delay(100)
                    }
                }
                if (resource != null) {
                    messageHandler = object : NSObject(), WKScriptMessageHandlerProtocol {
                        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
                            val url = didReceiveScriptMessage.body as? String ?: return
                            if (resource.matches(url)) finish(url)
                        }
                    }
                    configuration.userContentController.addScriptMessageHandler(messageHandler!!, "readerResource")
                    configuration.userContentController.addUserScript(WKUserScript(resourceObserverScript,
                        WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
                }
                delegate = object : NSObject(), WKNavigationDelegateProtocol {
                    var evaluating = false
                    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction,
                        decisionHandler: (WKNavigationActionPolicy) -> Unit) {
                        val url = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
                        val match = navigation?.matches(url) == true
                        if (match) finish(url)
                        val scheme = decidePolicyForNavigationAction.request.URL?.scheme
                        decisionHandler(if (match || scheme !in setOf("http", "https", "about", "data"))
                            WKNavigationActionPolicy.WKNavigationActionPolicyCancel else WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
                    }
                    override fun webView(webView: WKWebView, decidePolicyForNavigationResponse: WKNavigationResponse,
                        decisionHandler: (WKNavigationResponsePolicy) -> Unit) {
                        val status = (decidePolicyForNavigationResponse.response as? NSHTTPURLResponse)?.statusCode ?: 200
                        if (decidePolicyForNavigationResponse.forMainFrame && status >= 400) fail("网页请求失败：HTTP $status")
                        decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
                    }
                    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
                        if (evaluating || !continuation.isActive || completing || request.waitForCookies.isNotEmpty()) return
                        evaluating = true
                        launch {
                            delay(request.delayMillis.coerceIn(0, 15_000))
                            if ((resource != null || navigation != null) && request.script.isBlank()) return@launch
                            webView.evaluateJavaScript(request.script.ifBlank { "document.documentElement.outerHTML" }) { result, error ->
                                if (error != null) fail("网页脚本：${error.localizedDescription}")
                                else if (resource == null && navigation == null) finish(result?.toString().orEmpty())
                            }
                        }
                    }
                    override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) {
                        fail(withError.localizedDescription)
                    }
                    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
                        fail(withError.localizedDescription)
                    }
                }
                view.navigationDelegate = delegate
                if (request.html != null) view.loadHTMLString(request.html, NSURL(string = request.url)) else {
                    val req = NSMutableURLRequest(NSURL(string = request.url)!!)
                    req.setCachePolicy(if (request.cacheFirst) NSURLRequestReturnCacheDataElseLoad else NSURLRequestReloadIgnoringLocalCacheData)
                    req.HTTPMethod = request.method
                    request.headers.forEach { (name, value) -> req.setValue(value, name) }
                    if (request.body.isNotEmpty()) req.HTTPBody = (request.body as NSString).dataUsingEncoding(NSUTF8StringEncoding)
                    view.loadRequest(req)
                }
            }
        } finally {
            view.stopLoading()
            view.navigationDelegate = null
            configuration.userContentController.removeScriptMessageHandlerForName("readerResource")
            configuration.userContentController.removeAllUserScripts()
            delegate = null
            messageHandler = null
        }
    }
}

// Public WebKit APIs do not expose a request interceptor. Observe page resources in each frame.
private val resourceObserverScript = """
(function() {
  function report(url) { try { window.webkit.messageHandlers.readerResource.postMessage(new URL(String(url), document.baseURI).href); } catch (_) {} }
  if (window.PerformanceObserver) {
    try { new PerformanceObserver(function(list) { list.getEntries().forEach(function(e) { report(e.name); }); }).observe({type:'resource', buffered:true}); } catch (_) {}
  }
  var fetch = window.fetch;
  if (fetch) window.fetch = function(input) { report(input && input.url || input); return fetch.apply(this, arguments); };
  var open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) { report(url); return open.apply(this, arguments); };
  function reportNode(node) {
    if (node.nodeType !== 1) return;
    var src = node.getAttribute('src'); if (src) report(src);
    if (node.tagName === 'LINK' && node.getAttribute('href')) report(node.getAttribute('href'));
    if (node.tagName === 'OBJECT' && node.getAttribute('data')) report(node.getAttribute('data'));
  }
  function scan(node) {
    if (node.nodeType !== 1) return;
    reportNode(node);
    node.querySelectorAll('[src],link[href],object[data]').forEach(reportNode);
  }
  new MutationObserver(function(items) { items.forEach(function(item) {
    if (item.type === 'attributes') reportNode(item.target); else item.addedNodes.forEach(scan);
  }); }).observe(document, {subtree:true, childList:true, attributes:true, attributeFilter:['src','href','data']});
})();
""".trimIndent()
