package com.hlz7.jiuli.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

internal interface OfflineBridge {
    @JavascriptInterface fun initial(): String
    @JavascriptInterface fun failure(message: String) {}
    fun rendererGone() { failure("Android WebView 渲染进程已退出") }
}

/** A small HTML host and allowlisted local resources, independent of WebView data-URL size limits. */
@SuppressLint("SetJavaScriptEnabled")
internal fun offlineWeb(context: Context, script: String, dark: Boolean, bridge: OfflineBridge, consoleBackground: String? = null): WebView {
    require(script in setOf("editor", "terminal"))
    val background = consoleBackground?.takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) }
        ?: if (dark) "#111827" else "#F8FAFC"
    val foreground = if (dark) "#E5E7EB" else "#1F2937"
    val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta name="color-scheme" content="${if (dark) "dark" else "light"}">
        <link rel="stylesheet" href="/studio/$script.css">
        <style>html,body{position:absolute;inset:0;width:100%;height:100%;margin:0;overflow:hidden;background:$background;color:$foreground}
        #root{position:absolute;inset:0;min-height:0;overflow:hidden}*{box-sizing:border-box}
        .cm-editor{height:100%;min-height:0}.cm-scroller{min-height:0}
        .jiuli-zoom-badge{position:absolute;z-index:2;top:12px;right:14px;pointer-events:none;
        background:#253247;color:#fff;border-radius:14px;padding:6px 11px;font:13px sans-serif}</style></head>
        <body><div id="root"></div><script>window.onerror=function(m){JiuLi.failure(String(m));};
        window.addEventListener('unhandledrejection',function(e){JiuLi.failure(String(e.reason));});</script>
        <script src="/studio/$script.js" onerror="JiuLi.failure('离线组件加载失败')"></script></body></html>"""
    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.parseColor(background))
        // Keep this interop view in its own layer so it cannot paint over the Compose toolbar.
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        clipToOutline = true
        setOnTouchListener { view, event ->
            view.parent?.requestDisallowInterceptTouchEvent(event.actionMasked != android.view.MotionEvent.ACTION_UP &&
                event.actionMasked != android.view.MotionEvent.ACTION_CANCEL)
            false
        }
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        settings.saveFormData = false
        if (script == "terminal") {
            settings.textZoom = 100 // Compose applies the Android scaled text size.
            isFocusable = false
            isFocusableInTouchMode = false
        }
        settings.javaScriptEnabled = true
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.domStorageEnabled = false
        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        overScrollMode = View.OVER_SCROLL_NEVER
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
                val uri = request?.url
                val allowed = uri?.scheme == "https" && uri.host == "studio.jiuli.local"
                val path = uri?.path.orEmpty()
                if (allowed && path in setOf("/studio/$script.js", "/studio/$script.css")) {
                    val mime = if (path.endsWith(".js")) "application/javascript" else "text/css"
                    val input = runCatching { context.assets.open(path.removePrefix("/")) }.getOrElse { ByteArrayInputStream(ByteArray(0)) }
                    return WebResourceResponse(mime, "UTF-8", input)
                }
                return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageFinished(view: WebView, url: String?) {
                if (script == "terminal") view.post {
                    view.requestLayout(); view.invalidate(); view.evaluateJavascript("window.dispatchEvent(new Event('resize'))", null)
                }
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // The host removes the dead view and releases it. Chromium console diagnostics
                // are not script failures; window.onerror above reports actual uncaught errors.
                bridge.rendererGone()
                return true
            }
        }
        addJavascriptInterface(bridge, "JiuLi")
        loadDataWithBaseURL("https://studio.jiuli.local/", html, "text/html", "UTF-8", null)
    }
}
