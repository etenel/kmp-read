package com.compose.read.source

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import kotlinx.coroutines.*
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

private var browserActivity: WeakReference<Activity>? = null
fun initSourceBrowser(activity: Activity) { browserActivity = WeakReference(activity) }

@SuppressLint("SetJavaScriptEnabled")
internal actual suspend fun openSourceLoginBrowser(request: SourceWebRequest, title: String): SourceBrowserResult = withContext(Dispatchers.Main) {
    val url = request.url
    val activity = browserActivity?.get()?.takeUnless { it.isFinishing } ?: error("请在应用内打开书源登录")
    val dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
    val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
    val web = WebView(activity)
    val done = Button(activity).apply { text = "$title · 完成登录" }
    layout.addView(done, LinearLayout.LayoutParams(-1, -2))
    layout.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
    dialog.setContentView(layout)
    try {
        val cookieManager = configureSourceCookies(web, request)
        web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false; web.settings.allowContentAccess = false
        web.webViewClient = WebViewClient()
        suspendCancellableCoroutine { continuation ->
            done.setOnClickListener {
                web.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                    if (continuation.isActive) {
                        val finalUrl = web.url ?: url
                        cookieManager.flush()
                        val cookies = sourceBrowserCookies(cookieManager, listOf(url, finalUrl))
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
