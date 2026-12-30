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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.os.Environment
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ScrollView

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
    private lateinit var extractedScroll: ScrollView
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
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tabViews.isNotEmpty() && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        androidx.core.content.ContextCompat.registerReceiver(
            this, downloadReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        downloadReceiverRegistered = true
        val initial = intent.getStringExtra(EXTRA_URL)
        val savedUrls = savedInstanceState?.getStringArrayList(KEY_URLS)
        if (!initial.isNullOrBlank()) {
            navigate(initial)
        } else if (!savedUrls.isNullOrEmpty()) {
            restoreTabs(
                savedUrls,
                savedInstanceState.getStringArrayList(KEY_TITLES),
                savedInstanceState.getInt(KEY_ACTIVE_INDEX, 0),
            )
        }
    }

    private val bgPage = Color.rgb(9, 15, 29)
    private val bgSurface = Color.rgb(22, 35, 58)
    private val bgPanel = Color.rgb(15, 26, 46)
    private val accent = Color.rgb(77, 163, 255)
    private val textMain = Color.rgb(236, 243, 255)
    private val textMuted = Color.rgb(159, 176, 208)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun chip(label: String, bgColor: Int = bgSurface, textColor: Int = textMain, onTap: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(48)
            background = rounded(bgColor, 10, Color.rgb(38, 56, 88))
            isClickable = true
            isFocusable = true
            setOnClickListener { onTap() }
        }

    @Suppress("SetJavaScriptEnabled", "DEPRECATION")
    private fun buildBrowserUi() {
        window.statusBarColor = bgPage
        window.navigationBarColor = bgPage

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(bgPage)
        }

        val title = TextView(this).apply {
            text = "Kaya Browser"
            setTextColor(textMain)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }

        address = EditText(this).apply {
            setSingleLine(true)
            hint = "Website URL ya search"
            setTextColor(Color.WHITE)
            setHintTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = rounded(bgSurface, 12, Color.rgb(38, 56, 88))
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) { navigate(text.toString()); true } else false
            }
        }
        val goButton = chip("Go", accent, Color.WHITE) { navigate(address.text.toString()) }
        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addressRow.addView(address, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addressRow.addView(goButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })

        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabStrip)
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun addChip(label: String, action: () -> Unit) {
            controls.addView(chip(label, onTap = action), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) })
        }
        addChip("Home") { navigate(DEFAULT_HOME) }
        addChip("◀ Back") { if (webView.canGoBack()) webView.goBack() }
        addChip("Forward ▶") { if (webView.canGoForward()) webView.goForward() }
        addChip("Reload") { webView.reload() }
        addChip("Close tab") { closeActiveTab() }
        addChip("Read page") { extractPageText() }
        addChip("Extract file") { extractDownloadedDocument() }
        addChip("Fill form") { showFormFillDialog() }
        addChip("Close") { finish() }
        val controlsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(controls)
        }

        pageStatus = TextView(this).apply {
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            text = "Google homepage — yahan search karein ya koi website kholein."
            maxLines = 2
            setPadding(dp(2), dp(6), dp(2), dp(6))
        }
        extractedText = TextView(this).apply {
            setTextColor(textMain)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        extractedScroll = ScrollView(this).apply {
            background = rounded(bgPanel, 10, Color.rgb(38, 56, 88))
            visibility = android.view.View.GONE
            addView(extractedText, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        browserContainer = FrameLayout(this).apply {
            background = rounded(bgPanel, 14, Color.rgb(38, 56, 88))
            clipToOutline = true
        }
        val initialWebView = createBrowserWebView()
        tabViews[activeTabId] = initialWebView
        tabTitles[activeTabId] = "New tab"
        browserContainer.addView(initialWebView, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        loadStartPage(initialWebView)

        root.addView(title, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(addressRow, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(tabScroll, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(controlsScroll, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(pageStatus, LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(browserContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })
        root.addView(extractedScroll, LinearLayout.LayoutParams.MATCH_PARENT, dp(150))
        renderTabStrip()
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(dp(12), dp(10) + bars.top, dp(12), dp(10) + bars.bottom)
            insets
        }
        setContentView(root)
    }

    private fun loadStartPage(view: WebView) {
        view.loadUrl(DEFAULT_HOME)
    }

    @Suppress("SetJavaScriptEnabled")
    private fun createBrowserWebView(): WebView {
        return WebView(this).apply {
            setBackgroundColor(bgPanel)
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
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    val tabId = tabViews.entries.firstOrNull { it.value === view }?.key
                    if (tabId == activeTabId && url.startsWith("http")) {
                        pageStatus.text = "Loading…"
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    val tabId = tabViews.entries.firstOrNull { it.value === view }?.key
                    val isStartPage = url.startsWith("about:")
                    if (tabId == activeTabId) address.setText(if (isStartPage) "" else url)
                    val title = if (isStartPage) "New tab" else (view.title?.take(120)?.ifBlank { url } ?: url)
                    if (tabId != null) tabTitles[tabId] = title
                    if (tabId == activeTabId) pageStatus.text = if (isStartPage) "Google homepage — yahan search karein ya koi website kholein." else title
                    renderTabStrip()
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                    val tabId = tabViews.entries.firstOrNull { it.value === view }?.key
                    if (tabId == activeTabId && request.isForMainFrame) {
                        pageStatus.text = "Page load nahi hua: ${error.description?.take(120) ?: "network error"}"
                    }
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
                    .setMessage("File: $fileName\nType: ${mimeType ?: "unknown"}\n\nDownload only if you trust this website.")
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
        loadStartPage(view)
        activateTab(id)
    }

    private fun activateTab(id: Int) {
        if (id !in tabViews) return
        activeTabId = id
        tabViews.forEach { (tabId, view) -> view.visibility = if (tabId == id) ViewGroup.VISIBLE else ViewGroup.GONE }
        val currentUrl = webView.url.orEmpty()
        address.setText(if (currentUrl.startsWith("about:")) "" else currentUrl)
        pageStatus.text = tabTitles[id] ?: "Browser tab"
        renderTabStrip()
    }

    private fun closeActiveTab() {
        if (tabViews.size <= 1) {
            loadStartPage(webView)
            tabTitles[activeTabId] = "New tab"
            address.setText("")
            renderTabStrip()
            pageStatus.text = "Tab cleared — nayi website kholo."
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
            val title = (tabTitles[id] ?: "Tab").take(18)
            val active = id == activeTabId
            val tab = chip(
                label = if (active) "• $title" else title,
                bgColor = if (active) Color.rgb(30, 78, 140) else bgSurface,
                textColor = if (active) Color.WHITE else textMuted,
            ) { activateTab(id) }
            tab.maxWidth = dp(150)
            tabStrip.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) })
        }
        val addTab = chip("+ New tab", Color.rgb(23, 44, 72), accent) { addBrowserTab() }
        tabStrip.addView(addTab, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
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
                    extractedScroll.visibility = android.view.View.VISIBLE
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
            extractedScroll.visibility = android.view.View.VISIBLE
        }
    }

    private fun restoreTabs(urls: ArrayList<String>, titles: ArrayList<String>?, activeIndex: Int) {
        val firstUrl = urls.firstOrNull().orEmpty()
        if (firstUrl.isNotBlank()) webView.loadUrl(firstUrl) else loadStartPage(webView)
        tabTitles[activeTabId] = titles?.getOrNull(0)?.takeIf { it.isNotBlank() }
            ?: if (firstUrl.isNotBlank()) firstUrl.take(40) else "New tab"
        val ids = mutableListOf(activeTabId)
        for (i in 1 until urls.size.coerceAtMost(8)) {
            val id = nextTabId++
            val view = createBrowserWebView()
            tabViews[id] = view
            val url = urls[i]
            tabTitles[id] = titles?.getOrNull(i)?.takeIf { it.isNotBlank() }
                ?: if (url.isNotBlank()) url.take(40) else "New tab"
            browserContainer.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (url.isNotBlank()) view.loadUrl(url) else loadStartPage(view)
            ids.add(id)
        }
        val targetId = ids.getOrNull(activeIndex.coerceIn(0, ids.lastIndex)) ?: activeTabId
        activateTab(targetId)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val ids = tabViews.keys.toList()
        outState.putStringArrayList(KEY_URLS, ArrayList(ids.map { tabViews[it]?.url.orEmpty() }))
        outState.putStringArrayList(KEY_TITLES, ArrayList(ids.map { tabTitles[it] ?: "New tab" }))
        outState.putInt(KEY_ACTIVE_INDEX, ids.indexOf(activeTabId).coerceAtLeast(0))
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

    companion object {
        const val EXTRA_URL = "kaya.browser.extra.URL"
        private const val KEY_URLS = "kaya.browser.state.URLS"
        private const val KEY_TITLES = "kaya.browser.state.TITLES"
        private const val KEY_ACTIVE_INDEX = "kaya.browser.state.ACTIVE_INDEX"
        private const val DEFAULT_HOME = "https://www.google.com/"
    }
}
