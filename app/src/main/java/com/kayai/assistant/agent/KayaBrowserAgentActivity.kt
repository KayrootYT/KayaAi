package com.kayai.assistant.agent

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import android.os.Environment
import android.graphics.Color
import android.view.Gravity
import android.view.inputmethod.EditorInfo

/**
 * User-controlled browser workspace. Navigation and form submission remain
 * user initiated; page text extraction is read-only and bounded.
 */
class KayaBrowserAgentActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var address: EditText
    private lateinit var pageStatus: TextView
    private lateinit var extractedText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildBrowserUi()
        val initial = intent.getStringExtra(EXTRA_URL)
        if (!initial.isNullOrBlank()) navigate(initial)
    }

    @Suppress("SetJavaScriptEnabled")
    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.rgb(9, 15, 29))
        }
        address = EditText(this).apply {
            singleLine = true
            hint = "Website URL ya search"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setBackgroundColor(Color.rgb(27, 39, 59))
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) { navigate(text.toString()); true } else false
            }
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun control(label: String, action: () -> Unit) {
            controls.addView(Button(this).apply { text = label; setOnClickListener { action() } },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        control("Go") { navigate(address.text.toString()) }
        control("Back") { if (webView.canGoBack()) webView.goBack() }
        control("Forward") { if (webView.canGoForward()) webView.goForward() }
        control("Reload") { webView.reload() }
        control("Read page") { extractPageText() }
        pageStatus = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 12f; text = "Browser ready" }
        extractedText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f
            setBackgroundColor(Color.rgb(18, 27, 45)); setPadding(10, 8, 10, 8)
            text = "Read page dabakar visible page ka text extract karo."
        }
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.safeBrowsingEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme?.lowercase()
                    return scheme != "https" && scheme != "http"
                }
                override fun onPageFinished(view: WebView, url: String) {
                    address.setText(url)
                    pageStatus.text = view.title?.take(120) ?: url
                }
            }
            webChromeClient = WebChromeClient()
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                runCatching {
                    val request = DownloadManager.Request(Uri.parse(url))
                        .setMimeType(mimeType)
                        .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url).orEmpty())
                        .addRequestHeader("User-Agent", userAgent)
                        .setTitle(android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType))
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                            android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType))
                    (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                    pageStatus.text = "Download queued"
                }.onFailure { pageStatus.text = "Download failed: ${it.message?.take(100)}" }
            })
        }
        root.addView(address, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(controls, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(pageStatus, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(webView, LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(extractedText, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setContentView(root)
    }

    private fun navigate(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        val target = when {
            value.startsWith("https://", true) || value.startsWith("http://", true) -> value
            value.contains('.') && !value.contains(' ') -> "https://$value"
            else -> "https://www.google.com/search?q=" + Uri.encode(value)
        }
        val uri = runCatching { Uri.parse(target) }.getOrNull() ?: return
        if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) {
            pageStatus.text = "Only valid HTTP/HTTPS websites are allowed"
            return
        }
        webView.loadUrl(uri.toString())
        pageStatus.text = "Loading…"
    }

    private fun extractPageText() {
        webView.evaluateJavascript(
            "(function(){return (document.body && document.body.innerText || '').slice(0,12000);})()"
        ) { raw ->
            val decoded = runCatching {
                org.json.JSONTokener(raw).nextValue()?.toString().orEmpty()
            }.getOrDefault("")
            extractedText.text = decoded.ifBlank { "Page text available nahi hai." }.take(12_000)
        }
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.removeAllViews()
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object { const val EXTRA_URL = "kaya.browser.extra.URL" }
}
