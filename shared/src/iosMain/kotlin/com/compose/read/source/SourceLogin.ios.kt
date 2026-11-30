@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package com.compose.read.source

import kotlinx.coroutines.*
import kotlinx.cinterop.*
import platform.UIKit.*
import platform.WebKit.*
import platform.Foundation.*
import platform.CoreGraphics.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal actual suspend fun openSourceLoginBrowser(request: SourceWebRequest, title: String): SourceBrowserResult = withContext(Dispatchers.Main) {
    val window = UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().firstOrNull { it.isKeyWindow() }
        ?: error("请在应用内打开书源登录")
    var host = window.rootViewController ?: error("登录界面尚未就绪")
    while (host.presentedViewController != null) host = host.presentedViewController!!
    val controller = LoginController(request, title).apply { modalPresentationStyle = UIModalPresentationFullScreen }
    try {
        seedSourceCookies(controller.browser.configuration.websiteDataStore.httpCookieStore, request)
        suspendCancellableCoroutine { continuation ->
            controller.finish = { result -> if (continuation.isActive) continuation.resume(result) }
            controller.cancel = { if (continuation.isActive) continuation.cancel(CancellationException("已取消登录")) }
            host.presentViewController(controller, animated = true, completion = null)
        }
    } finally { controller.browser.stopLoading(); controller.dismissViewControllerAnimated(true, null) }
}

private class LoginController(private val request: SourceWebRequest, private val titleText: String) : UIViewController(nibName = null, bundle = null) {
    private val address = request.url
    val browser = WKWebView(CGRectZero.readValue(), sourceBrowserConfiguration(request.cookieScope))
    var finish: ((SourceBrowserResult) -> Unit)? = null
    var cancel: (() -> Unit)? = null
    private val done = UIButton.buttonWithType(UIButtonTypeSystem)
    private val back = UIButton.buttonWithType(UIButtonTypeSystem)
    override fun viewDidLoad() {
        super.viewDidLoad()
        modalPresentationStyle = UIModalPresentationFullScreen
        view.backgroundColor = UIColor.systemBackgroundColor
        done.setTitle("$titleText · 完成", UIControlStateNormal)
        back.setTitle("取消", UIControlStateNormal)
        done.addTarget(this, NSSelectorFromString("finishLogin"), UIControlEventTouchUpInside)
        back.addTarget(this, NSSelectorFromString("cancelLogin"), UIControlEventTouchUpInside)
        view.addSubview(browser); view.addSubview(done); view.addSubview(back)
        browser.loadRequest(NSURLRequest(NSURL(string = address)!!))
    }
    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        val width = view.bounds.useContents { size.width }; val height = view.bounds.useContents { size.height }
        val top = view.safeAreaInsets.useContents { top }
        back.setFrame(CGRectMake(8.0, top, 60.0, 48.0)); done.setFrame(CGRectMake(76.0, top, width - 84, 48.0))
        browser.setFrame(CGRectMake(0.0, top + 48, width, height - top - 48))
    }
    @ObjCAction fun cancelLogin() { cancel?.invoke() }
    @ObjCAction fun finishLogin() {
        val finalUrl = browser.URL?.absoluteString ?: address
        browser.evaluateJavaScript("document.documentElement.outerHTML") { html, _ ->
            browser.configuration.websiteDataStore.httpCookieStore.getAllCookies { values ->
                val hosts = listOf(address, finalUrl).mapNotNull { NSURL(string = it)?.host }
                val cookies = values.orEmpty().filterIsInstance<NSHTTPCookie>().filter { cookie ->
                    hosts.any { it == cookie.domain.trimStart('.') || it.endsWith(".${cookie.domain.trimStart('.')}") }
                }.map(::sourceCookieHeader)
                finish?.invoke(SourceBrowserResult(finalUrl, html?.toString().orEmpty(), cookies))
            }
        }
    }
}
