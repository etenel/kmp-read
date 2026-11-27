package com.compose.read.source

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.CookieManager
import android.widget.Button
import android.widget.LinearLayout
import kotlinx.coroutines.*
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

private var browserActivity: WeakReference<Activity>? = null
fun initSourceBrowser(activity: Activity) { browserActivity = WeakReference(activity) }

@SuppressLint("SetJavaScriptEnabled")
internal actual suspend fun openSourceLoginBrowser(url: String, title: String): SourceBrowserResult = withContext(Dispatchers.Main) {
    val activity = browserActivity?.get()?.takeUnless { it.isFinishing } ?: error("请在应用内打开书源登录")
    val dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
    val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
    val web = WebView(activity).apply {
        settings.javaScriptEnabled = true; settings.domStorageEnabled = true
        settings.allowFileAccess = false; settings.allowContentAccess = false
        webViewClient = WebViewClient()
    }
    val done = Button(activity).apply { text = "$title · 完成登录" }
    layout.addView(done, LinearLayout.LayoutParams(-1, -2))
    layout.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
    dialog.setContentView(layout)
    try {
        suspendCancellableCoroutine { continuation ->
            done.setOnClickListener {
                web.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                    if (continuation.isActive) {
                        val finalUrl = web.url ?: url
                        val cookieManager = CookieManager.getInstance(); cookieManager.flush()
                        val cookies = listOf(url, finalUrl).distinct().flatMap { address ->
                            cookieManager.getCookie(address)?.split(';')?.map { address to (it.trim() + "; Path=/") }.orEmpty()
                        }
                        continuation.resume(SourceBrowserResult(finalUrl,
                            runCatching { BookSourceParser.json.parseToJsonElement(raw).sourceString() }.getOrDefault(""), cookies))
                    }
                }
            }
            dialog.setOnCancelListener { continuation.cancel(CancellationException("已取消登录")) }
            dialog.show(); web.loadUrl(url)
        }
    } finally { dialog.dismiss(); web.stopLoading(); web.destroy() }
}
