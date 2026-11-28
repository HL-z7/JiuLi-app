package com.hlz7.jiuli.ui

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface

internal interface OfflineBridge {
    @JavascriptInterface fun initial(): String
}

@SuppressLint("SetJavaScriptEnabled")
internal fun offlineWeb(context: Context, script: String, dark: Boolean, bridge: OfflineBridge): WebView =
    WebView(context).apply {
        importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        settings.saveFormData = false
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.domStorageEnabled = false
        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
        }
        addJavascriptInterface(bridge, "JiuLi")
        val js = context.assets.open("studio/$script.js").bufferedReader().use { it.readText() }
            .replace("</script", "<\\/script", ignoreCase = true)
        val css = runCatching { context.assets.open("studio/$script.css").bufferedReader().use { it.readText() } }.getOrDefault("")
        val background = if (dark) "#131c18" else "#f6f8f4"
        val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
            <style>html,body,#root{height:100%;width:100%;margin:0;overflow:hidden;background:$background}*{box-sizing:border-box}$css</style>
            </head><body><div id="root"></div><script>$js</script></body></html>"""
        loadDataWithBaseURL("https://studio.jiuli.local/", html, "text/html", "UTF-8", null)
    }
