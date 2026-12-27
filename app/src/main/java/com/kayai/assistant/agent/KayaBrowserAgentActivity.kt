package com.kayai.assistant.agent

import android.app.DownloadManager
import android.app.AlertDialog
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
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
import android.os.Environment
import android.graphics.Color
import android.view.Gravity
import android.view.inputmethod.EditorInfo

/**
 * User-controlled browser workspace. Navigation and form submission remain
 * user initiated; page text extraction is read-only and bounded.
 */
class KayaBrowserAgentActivity : ComponentActivity() {
    private val tabViews = linkedMapOf<Int, WebView>()
    private val tabTitles = mutableMapOf<Int, String>()
    private var activeTabId = 0
    private var nextTabId = 1
    private lateinit var browserContainer: FrameLayout
    private lateinit var tabStrip: LinearLayout
    private val webView: WebView
        get() = tabViews[activeTabId] ?: error("No active browser tab")
    private lateinit var address: EditText
    private lateinit var pageStatus: TextView
    private lateinit var extractedText: TextView
    private val pendingDownloads = mutableMapOf<Long, String>()
    private var lastDownloadedUri: Uri? = null
    private var lastDownloadedName: String? = null
    private var lastDownloadedMime: String? = null
    private var downloadReceiverRegistered = false
    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            val fileName = pendingDownloads.remove(id) ?: return
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val cursor = manager.query(DownloadManager.Query().setFilterById(id))
            cursor?.use { result ->
                if (!result.moveToFirst()) {
                    pageStatus.text = "Download status unavailable: $fileName"
                    return
                }
                val status = result.getInt(result.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    val bytes = result.getLong(result.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val localUri = result.getString(result.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                    val downloadedUri = manager.getUriForDownloadedFile(id)
                    if (bytes > 0L && !localUri.isNullOrBlank() && downloadedUri != null) {
                        lastDownloadedUri = downloadedUri
                        lastDownloadedName = fileName
                        lastDownloadedMime = contentResolver.getType(downloadedUri)
                        pageStatus.text = "Download verified: $fileName ($bytes bytes). Extract file button is ready."
                    } else {
                        lastDownloadedUri = null
                        lastDownloadedName = null
                        lastDownloadedMime = null
                        pageStatus.text = "Download completed but file verification failed: $fileName"
                    }
                } else {
                    val reason = result.getInt(result.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    pageStatus.text = "Download failed (reason $reason): $fileName"
                }
            } ?: run { pageStatus.text = "Download record missing: $fileName" }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildBrowserUi()
        androidx.core.content.ContextCompat.registerReceiver(
            this, downloadReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        downloadReceiverRegistered = true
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
            setSingleLine(true)
            hint = "Website URL ya search"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setBackgroundColor(Color.rgb(27, 39, 59))
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) { navigate(text.toString()); true } else false
            }
        }
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun control(label: String, action: () -> Unit) {
            controls.addView(Button(this).apply { text = label; setOnClickListener { action() } },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        control("New tab") { addBrowserTab() }
        control("Close tab") { closeActiveTab() }
        control("Go") { navigate(address.text.toString()) }
        control("Back") { if (webView.canGoBack()) webView.goBack() }
        control("Forward") { if (webView.canGoForward()) webView.goForward() }
        control("Reload") { webView.reload() }
        control("Read page") { extractPageText() }
        control("Extract file") { extractDownloadedDocument() }
        control("Fill form") { showFormFillDialog() }
        pageStatus = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 12f; text = "Browser ready" }
        extractedText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f
            setBackgroundColor(Color.rgb(18, 27, 45)); setPadding(10, 8, 10, 8)
            text = "Read page dabakar visible page ka text extract karo."
        }
        browserContainer = FrameLayout(this)
        val initialWebView = createBrowserWebView()
        tabViews[activeTabId] = initialWebView
        tabTitles[activeTabId] = "New tab"
        browserContainer.addView(initialWebView, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        root.addView(address, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(tabStrip, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(controls, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(pageStatus, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(browserContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        renderTabStrip()
        root.addView(extractedText, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setContentView(root)
    }

    @Suppress("SetJavaScriptEnabled")
    private fun createBrowserWebView(): WebView {
        return WebView(this).apply {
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
                    val tabId = tabViews.entries.firstOrNull { it.value === view }?.key
                    if (tabId == activeTabId) address.setText(url)
                    val title = view.title?.take(120)?.ifBlank { url } ?: url
                    if (tabId != null) tabTitles[tabId] = title
                    if (tabId == activeTabId) pageStatus.text = title
                    renderTabStrip()
                }
            }
            webChromeClient = WebChromeClient()
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                val parsed = runCatching { Uri.parse(url) }.getOrNull()
                if (parsed == null || parsed.scheme !in setOf("https", "http") || parsed.host.isNullOrBlank()) {
                    pageStatus.text = "Unsafe download URL blocked"
                    return@DownloadListener
                }
                val fileName = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                    .replace(Regex("[\\\\/:*?\\\"<>|]"), "_")
                    .take(120)
                    .ifBlank { "download" }
                AlertDialog.Builder(this@KayaBrowserAgentActivity)
                    .setTitle("Download file?")
                    .setMessage("File: $fileName\\nType: ${mimeType ?: "unknown"}\\n\\nDownload only if you trust this website.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Download") { _, _ ->
                        runCatching {
                            val request = DownloadManager.Request(parsed)
                                .setMimeType(mimeType)
                                .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url).orEmpty())
                                .addRequestHeader("User-Agent", userAgent)
                                .setTitle(fileName)
                                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                            val downloadId = (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                            pendingDownloads[downloadId] = fileName
                            pageStatus.text = "Download started: $fileName • completion verification pending"
                        }.onFailure { pageStatus.text = "Download failed: ${it.message?.take(100)}" }
                    }
                    .show()
            })
        }
    }

    private fun addBrowserTab() {
        if (tabViews.size >= 8) {
            pageStatus.text = "Maximum 8 browser tabs allowed"
            return
        }
        val id = nextTabId++
        val view = createBrowserWebView()
        tabViews[id] = view
        tabTitles[id] = "New tab"
        browserContainer.addView(view, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        activateTab(id)
    }

    private fun activateTab(id: Int) {
        if (id !in tabViews) return
        activeTabId = id
        tabViews.forEach { (tabId, view) -> view.visibility = if (tabId == id) ViewGroup.VISIBLE else ViewGroup.GONE }
        address.setText(webView.url.orEmpty())
        pageStatus.text = tabTitles[id] ?: "Browser tab"
        renderTabStrip()
    }

    private fun closeActiveTab() {
        if (tabViews.size <= 1) {
            webView.loadUrl("about:blank")
            tabTitles[activeTabId] = "New tab"
            renderTabStrip()
            pageStatus.text = "Last tab cleared"
            return
        }
        val closingId = activeTabId
        val nextId = tabViews.keys.first { it != closingId }
        tabViews.remove(closingId)?.let { view ->
            view.stopLoading()
            view.loadUrl("about:blank")
            browserContainer.removeView(view)
            view.removeAllViews()
            view.destroy()
        }
        tabTitles.remove(closingId)
        activateTab(nextId)
    }

    private fun renderTabStrip() {
        tabStrip.removeAllViews()
        tabViews.keys.forEach { id ->
            val title = (tabTitles[id] ?: "Tab").take(14)
            tabStrip.addView(Button(this).apply {
                text = if (id == activeTabId) "• $title" else title
                setOnClickListener { activateTab(id) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun navigate(raw: String) {
        val target = KayaBrowserUrlPolicy.resolve(raw)
        if (target == null) {
            pageStatus.text = "Only valid HTTP/HTTPS websites are allowed"
            return
        }
        webView.loadUrl(target)
        pageStatus.text = "Loading…"
    }


    /**
     * Fills one visible, ordinary text field only after the user reviews and
     * confirms the target and value. It never submits the page form.
     */
    private fun showFormFillDialog() {
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
        }
        val selectorInput = EditText(this).apply {
            hint = "CSS selector (e.g. input[name=email])"
            setSingleLine(true)
            setText("input, textarea")
        }
        val valueInput = EditText(this).apply {
            hint = "Text to enter"
            setSingleLine(false)
            minLines = 2
        }
        fields.addView(selectorInput)
        fields.addView(valueInput)
        AlertDialog.Builder(this)
            .setTitle("Choose form field")
            .setMessage("Kaya sirf ek field fill karega. Password, OTP, payment aur sensitive fields blocked hain. Form submit nahi hoga.")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Review") { _, _ ->
                val selector = selectorInput.text.toString().trim().take(300)
                val value = valueInput.text.toString()
                if (selector.isBlank() || value.isEmpty()) {
                    pageStatus.text = "Field selector aur value required hain."
                    return@setPositiveButton
                }
                AlertDialog.Builder(this)
                    .setTitle("Confirm form fill")
                    .setMessage("Selected selector:\n$selector\n\nValue:\n${value.take(160)}")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Fill field") { _, _ ->
                        val safeSelector = org.json.JSONObject.quote(selector)
                        val safeValue = org.json.JSONObject.quote(value)
                        val script = """
                            (function() {
                              try {
                                const el = document.querySelector($safeSelector);
                                if (!el) return 'not-found';
                                const tag = (el.tagName || '').toLowerCase();
                                const type = (el.type || '').toLowerCase();
                                const key = ((el.name || '') + ' ' + (el.id || '') + ' ' +
                                  (el.autocomplete || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase();
                                if (!['input','textarea'].includes(tag) ||
                                    ['password','hidden','file','submit','button','checkbox','radio'].includes(type) ||
                                    el.disabled || el.readOnly ||
                                    /(otp|one.?time|password|passwd|card|cvv|cvc|bank|payment|upi|pin|auth)/i.test(key)) {
                                  return 'blocked-sensitive-or-not-editable';
                                }
                                const proto = tag === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                                const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                                if (setter) setter.call(el, $safeValue); else el.value = $safeValue;
                                el.dispatchEvent(new Event('input', {bubbles:true}));
                                el.dispatchEvent(new Event('change', {bubbles:true}));
                                return 'filled';
                              } catch (_) { return 'error'; }
                            })()
                        """.trimIndent()
                        webView.evaluateJavascript(script) { result ->
                            val status = runCatching {
                                org.json.JSONTokener(result).nextValue()?.toString().orEmpty()
                            }.getOrDefault("")
                            pageStatus.text = when (status) {
                                "filled" -> "Field filled. Form submit karne ke liye page par khud action lo."
                                "not-found" -> "Selector se field nahi mila."
                                "blocked-sensitive-or-not-editable" -> "Sensitive ya non-editable field blocked."
                                else -> "Field fill nahi ho saka."
                            }
                        }
                    }
                    .show()
            }
            .show()
    }

    private fun extractDownloadedDocument() {
        val uri = lastDownloadedUri
        val name = lastDownloadedName
        val mime = lastDownloadedMime
        if (uri == null || name == null) {
            pageStatus.text = "Pehle browser se file download aur verify karo."
            return
        }
        if (!KayaDownloadedDocumentExtractor.isSupported(name, mime)) {
            pageStatus.text = "Unsupported document type. PDF, TXT, CSV, JSON, XML aur HTML supported hain."
            return
        }
        pageStatus.text = "Extracting $name…"
        Thread {
            val result = runCatching {
                KayaDownloadedDocumentExtractor.extract(this, uri, name, mime)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { extracted ->
                    extractedText.text = "Extracted: $name • ${extracted.length} characters\n\n$extracted"
                    pageStatus.text = "Document extraction verified: ${extracted.length} characters."
                }.onFailure { error ->
                    pageStatus.text = "Document extraction failed: ${error.message?.take(180) ?: "unknown error"}"
                }
            }
        }.start()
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
        if (tabViews.isNotEmpty() && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (downloadReceiverRegistered) {
            runCatching { unregisterReceiver(downloadReceiver) }
            downloadReceiverRegistered = false
        }
        tabViews.values.toList().forEach { view ->
            runCatching { view.stopLoading(); view.loadUrl("about:blank"); browserContainer.removeView(view); view.removeAllViews(); view.destroy() }
        }
        tabViews.clear()
        super.onDestroy()
    }

    companion object { const val EXTRA_URL = "kaya.browser.extra.URL" }
}
