package com.lunari.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ScriptHandler
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

class MainActivity : Activity() {

    private val bg = Color.parseColor("#1B1B1F")
    private val fg = Color.WHITE
    private val handler = Handler(Looper.getMainLooper())
    private val blockedCount = AtomicInteger(0)
    private val openToken = AtomicInteger(0)
    @Volatile
    private var skipUrl: String? = null
    private var lastHost: String? = null
    @Volatile
    private var inYoutube = false
    @Volatile
    private var pageHost: String? = null
    private var lastNavToast = 0L
    private var lastPopup = 0L
    private val tabs = mutableListOf<Tab>()
    private var nextTabId = 1L
    private var tabsReady = false

    private lateinit var root: LinearLayout
    private lateinit var webView: WebView
    private lateinit var webFrame: FrameLayout
    private lateinit var tabButton: TextView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var shield: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var barHandle: FrameLayout
    private lateinit var findBar: FindBar
    private var topBarBeforeFind = View.VISIBLE
    private var bottomBarBeforeFind = View.VISIBLE

    private lateinit var downloader: Downloader

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    companion object {
        private const val HOME_PREFIX = "file:///android_asset/home.html"
        private const val MAX_TABS = 30

        private val HIDE_GOOGLE_HEADER_JS = """
            (function () {
              function pass() {
                var input = document.querySelector('textarea[name="q"],input[name="q"]');
                if (!input) return;
                var logos = document.querySelectorAll(
                  'a[href^="/webhp"],a[href*="google.com/webhp"],a[href="/"],a[aria-label="Google"],img[alt="Google"],svg[aria-label="Google"],#logo'
                );
                for (var i = 0; i < logos.length; i++) {
                  var el = logos[i];
                  var r = el.getBoundingClientRect();
                  if (r.height === 0 || r.top + window.scrollY > 200) continue;
                  var target = el;
                  while (
                    target.parentElement &&
                    target.parentElement !== document.body &&
                    !target.parentElement.contains(input) &&
                    target.parentElement.getBoundingClientRect().height < 200
                  ) {
                    target = target.parentElement;
                  }
                  if (target.contains(input)) continue;
                  target.style.setProperty('display', 'none', 'important');
                }
              }
              if (window.__lunariHdr) { pass(); return; }
              window.__lunariHdr = true;
              var timer = null;
              function schedule() {
                if (timer) return;
                timer = setTimeout(function () { timer = null; pass(); }, 50);
              }
              var observer = new MutationObserver(schedule);
              function start() {
                observer.observe(document.documentElement, { childList: true, subtree: true });
                pass();
                setTimeout(function () { observer.disconnect(); }, 10000);
              }
              if (document.documentElement) start();
              else document.addEventListener('DOMContentLoaded', start);
            })();
        """.trimIndent()
    }

    private fun isYoutube(url: String?): Boolean {
        val host = Uri.parse(url ?: return false).host ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    private fun setBars(visible: Boolean) {
        val state = if (visible) View.VISIBLE else View.GONE
        topBar.visibility = state
        bottomBar.visibility = state
    }

    private fun updateYoutubeMode(url: String?) {
        val youtube = isYoutube(url)
        if (youtube == inYoutube) return
        findBar.close()
        inYoutube = youtube
        barHandle.visibility = if (youtube) View.VISIBLE else View.GONE
        setBars(!youtube)
    }

    private fun recordVisit(url: String) {
        val host = Uri.parse(url).host
        if (host == null) {
            lastHost = null
            return
        }
        if (host == lastHost) return
        lastHost = host
        if (!isGoogleSearch(url)) SiteStore.record(this, url)
    }

    private fun pushSites(view: WebView) {
        view.evaluateJavascript(
            "if(window.setSites){window.setSites(" + SiteStore.frequent(this).toString() + "," +
                SiteStore.pinned(this).toString() + ");}",
            null
        )
    }

    private fun refreshPinned() {
        tabs.forEach { if (it.view.url?.startsWith(HOME_PREFIX) == true) pushSites(it.view) }
    }

    private fun togglePin() {
        val url = webView.url
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            Toast.makeText(this, "Abre una página para agregarla", Toast.LENGTH_SHORT).show()
            return
        }
        if (SiteStore.pinnedName(this, url) != null) {
            unpin(url)
            return
        }
        if (SiteStore.pinned(this).length() >= SiteStore.MAX_PINNED) {
            Toast.makeText(this, "Máximo ${SiteStore.MAX_PINNED} favoritos", Toast.LENGTH_SHORT).show()
            return
        }
        showPinDialog(url)
    }

    private fun showPinDialog(url: String) {
        val suggested = webView.title?.takeIf { it.isNotBlank() } ?: Uri.parse(url).host ?: url
        val builder = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
        val input = EditText(builder.context).apply {
            setSingleLine()
            setText(suggested)
            setSelectAllOnFocus(true)
        }
        val box = FrameLayout(builder.context).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        builder
            .setTitle("Agregar a favoritos ✦")
            .setView(box)
            .setPositiveButton("Agregar") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { suggested }
                SiteStore.pin(this, url, name)
                refreshPinned()
                Toast.makeText(this, "Agregada a favoritos ✦", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun unpin(url: String) {
        SiteStore.unpin(this, url)
        refreshPinned()
        Toast.makeText(this, "Quitada de favoritos", Toast.LENGTH_SHORT).show()
    }

    private fun onHomeLongPress(view: WebView): Boolean {
        if (view.url?.startsWith(HOME_PREFIX) != true) return false
        val type = view.hitTestResult.type
        if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE &&
            type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        ) return false
        val target = Handler(Looper.getMainLooper()) { message ->
            message.data.getString("url")?.let { confirmUnpin(it) }
            true
        }
        view.requestFocusNodeHref(target.obtainMessage())
        return true
    }

    private fun confirmUnpin(url: String) {
        val name = SiteStore.pinnedName(this, url) ?: return
        if (isFinishing) return
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(name)
            .setMessage("¿Quitar esta página de favoritos?")
            .setPositiveButton("Quitar") { _, _ -> unpin(url) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun isGoogleSearch(url: String?): Boolean {
        val uri = Uri.parse(url ?: return false)
        val host = uri.host ?: return false
        val path = uri.path ?: ""
        return (host == "google.com" || host.startsWith("www.google.")) && path.startsWith("/search")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdBlocker.init(applicationContext)
        LinkBypass.init(applicationContext)
        NavGuard.init(applicationContext)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        buildUi()
        downloader = Downloader(this) { webView }
        YoutubeTheme.apply(this)
        val startUrl = intent?.dataString
        if (restoreTabs()) {
            tabsReady = true
            if (startUrl != null && tabs.size < MAX_TABS) {
                newTab(popup = false, opener = null)
                open(startUrl)
            } else if (startUrl != null) {
                open(startUrl)
            }
        } else {
            val first = newTab(popup = false, opener = null)
            tabsReady = true
            if (startUrl != null) open(startUrl) else first.view.loadUrl(homeUrl())
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun barButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 22f
        gravity = Gravity.CENTER
        setTextColor(fg)
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            isFocusableInTouchMode = true
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        urlBar = EditText(this).apply {
            setSingleLine()
            hint = "Buscar o escribir dirección"
            setTextColor(fg)
            setHintTextColor(Color.parseColor("#9A9AA0"))
            textSize = 15f
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2C2C32"))
                cornerRadius = dp(22).toFloat()
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    navigate(text.toString())
                    true
                } else {
                    false
                }
            }
        }

        top.addView(urlBar, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(barButton("➜") { navigate(urlBar.text.toString()) }, LinearLayout.LayoutParams(dp(48), dp(48)))

        tabButton = TextView(this).apply {
            text = "1"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(fg)
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.WHITE)
                cornerRadius = dp(7).toFloat()
            }
            setOnClickListener { showTabs() }
        }
        top.addView(
            tabButton,
            LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(6), 0, dp(6), 0) }
        )
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
        topBar = top

        findBar = FindBar(this) {
            topBar.visibility = topBarBeforeFind
            bottomBar.visibility = bottomBarBeforeFind
        }
        root.addView(findBar, LinearLayout.LayoutParams(MATCH, WRAP))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(MATCH, dp(3)))

        barHandle = FrameLayout(this).apply {
            visibility = View.GONE
            setOnClickListener {
                findBar.close()
                setBars(topBar.visibility != View.VISIBLE)
            }
            val pill = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#99808080"))
                    cornerRadius = dp(2).toFloat()
                }
            }
            addView(pill, FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER))
        }

        webFrame = FrameLayout(this).apply {
            addView(barHandle, FrameLayout.LayoutParams(dp(64), dp(24), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        root.addView(webFrame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#232328"))
        }
        shield = barButton("✦ 0") { toggleShield() }
        shield.textSize = 16f

        val cell = { LinearLayout.LayoutParams(0, dp(52), 1f) }
        bottom.addView(barButton("‹") { if (webView.canGoBack()) webView.goBack() }, cell())
        bottom.addView(barButton("›") { if (webView.canGoForward()) webView.goForward() }, cell())
        bottom.addView(barButton("↻") { webView.reload() }, cell())
        bottom.addView(shield, cell())
        bottom.addView(barButton("☰") { showMenu() }, cell())
        root.addView(bottom, LinearLayout.LayoutParams(MATCH, WRAP))
        bottomBar = bottom

        setContentView(root)
    }

    private class Tab(val id: Long, val view: WebView, val popup: Boolean, var opener: Tab?) {
        var pendingUrl: String? = null
        var savedTitle: String = ""
        var icon: Bitmap? = null
        var preview: Bitmap? = null
        var restored: Boolean = false
        var openedByLink: Boolean = false
        var youtubeScript: ScriptHandler? = null
    }

    private fun openerUri(tab: Tab): Uri? = tab.opener?.view?.url?.let { Uri.parse(it) }

    private fun tabOf(view: WebView?): Tab? = tabs.firstOrNull { it.view === view }

    private fun tappedLink(view: WebView?): Boolean {
        val type = view?.hitTestResult?.type ?: return false
        return type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
    }

    private fun createWebView(): WebView {
        val view = WebView(this)
        configureWebView(view)
        return view
    }

    private fun newTab(popup: Boolean, opener: Tab?): Tab {
        val tab = addTab(nextTabId, popup, opener)
        selectTab(tab)
        return tab
    }

    private fun addTab(id: Long, popup: Boolean, opener: Tab?): Tab {
        val tab = Tab(id, createWebView(), popup, opener)
        nextTabId = maxOf(nextTabId, id + 1)
        tabs.add(tab)
        syncYoutubeAds(tab)
        return tab
    }

    private fun restoreTabs(): Boolean {
        val saved = TabStore.load(this).take(MAX_TABS)
        if (saved.isEmpty()) return false
        val current = TabStore.current(this).coerceIn(0, saved.size - 1)
        saved.forEach {
            val tab = addTab(it.id, popup = false, opener = null)
            tab.pendingUrl = it.url
            tab.savedTitle = it.title
            tab.icon = TabStore.readImage(this, it.id, TabStore.ICON)
            tab.preview = TabStore.readImage(this, it.id, TabStore.PREVIEW)
            tab.restored = true
        }
        selectTab(tabs[current])
        return true
    }

    private fun loadPending(tab: Tab) {
        val url = tab.pendingUrl ?: return
        tab.pendingUrl = null
        if (url.isEmpty()) {
            tab.view.loadUrl(homeUrl())
        } else {
            NavGuard.allow(url)
            tab.view.loadUrl(url)
        }
    }

    private fun tabUrl(tab: Tab): String {
        val url = tab.pendingUrl ?: tab.view.url ?: return ""
        return if (url.startsWith(HOME_PREFIX)) "" else url
    }

    private fun saveTabs() {
        if (!tabsReady || tabs.isEmpty()) return
        val saved = tabs.map { TabStore.Saved(it.id, tabUrl(it), tabLabel(it)) }
        TabStore.save(this, saved, tabs.indexOfFirst { it.view === webView })
    }

    private fun capturePreview() {
        if (!::webView.isInitialized) return
        val tab = tabOf(webView) ?: return
        val view = tab.view
        if (tab.pendingUrl != null || view.width <= 0 || view.height <= 0) return
        val width = 360
        val scale = width.toFloat() / view.width
        val height = (minOf(view.height, (view.width * 1.25f).toInt()) * scale).toInt()
        if (height <= 0) return
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        val canvas = Canvas(image)
        canvas.drawColor(bg)
        canvas.scale(scale, scale)
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        view.draw(canvas)
        tab.preview = image
        TabStore.writeImage(this, tab.id, TabStore.PREVIEW, image)
    }

    private fun syncYoutubeAds(tab: Tab) {
        val wanted = AdBlocker.activeFor("youtube.com")
        if (wanted && tab.youtubeScript == null) {
            tab.youtubeScript = YoutubeAds.attach(tab.view)
        } else if (!wanted) {
            tab.youtubeScript?.remove()
            tab.youtubeScript = null
        }
    }

    private fun openFind() {
        findBar.close()
        topBarBeforeFind = topBar.visibility
        bottomBarBeforeFind = bottomBar.visibility
        setBars(false)
        findBar.open(webView)
    }

    private fun selectTab(tab: Tab) {
        findBar.close()
        capturePreview()
        if (::webView.isInitialized) webFrame.removeView(webView)
        webFrame.addView(tab.view, 0, FrameLayout.LayoutParams(MATCH, MATCH))
        webView = tab.view
        loadPending(tab)
        pageHost = Uri.parse(tab.view.url ?: "").host
        updateYoutubeMode(tab.view.url)
        progress.visibility = View.GONE
        refreshUrlBar()
        updateTabCount()
        saveTabs()
    }

    private fun closeTab(tab: Tab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        val wasCurrent = tab.view === webView
        tabs.removeAt(index)
        tabs.forEach { if (it.opener === tab) it.opener = null }
        if (tabs.isEmpty()) {
            val fresh = newTab(popup = false, opener = null)
            fresh.view.loadUrl(homeUrl())
        } else if (wasCurrent) {
            val next = tab.opener?.takeIf { it in tabs } ?: tabs[minOf(index, tabs.size - 1)]
            selectTab(next)
        }
        updateTabCount()
        webFrame.removeView(tab.view)
        tab.view.stopLoading()
        tab.view.destroy()
        TabStore.delete(this, tab.id)
        saveTabs()
    }

    private fun closeLater(tab: Tab) {
        handler.post { closeTab(tab) }
    }

    private fun updateTabCount() {
        tabButton.text = tabs.size.coerceAtMost(99).toString()
    }

    private fun refreshUrlBar() {
        val url = webView.url
        urlBar.setText(if (url == null || url.startsWith(HOME_PREFIX)) "" else url)
    }

    private fun tabLabel(tab: Tab): String {
        val url = tabUrl(tab)
        if (url.isEmpty()) return "Inicio"
        val title = if (tab.pendingUrl != null) tab.savedTitle else tab.view.title
        if (!title.isNullOrBlank()) return title
        return Uri.parse(url).host ?: url
    }

    private fun openNewTab() {
        if (tabs.size >= MAX_TABS) {
            Toast.makeText(this, "Límite de pestañas alcanzado", Toast.LENGTH_SHORT).show()
            return
        }
        val tab = newTab(popup = false, opener = null)
        tab.view.loadUrl(homeUrl())
        urlBar.post {
            urlBar.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun showTabs() {
        capturePreview()
        val cards = {
            tabs.map { tab ->
                TabSwitcher.Card(
                    title = tabLabel(tab),
                    icon = tab.icon,
                    preview = tab.preview,
                    home = tabUrl(tab).isEmpty(),
                    current = tab.view === webView,
                    select = { selectTab(tab) },
                    close = { closeTab(tab) }
                )
            }
        }
        TabSwitcher.show(this, IconManager.current(this).color, cards) { openNewTab() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
            loadWithOverviewMode = true
            useWideViewPort = true
            userAgentString = userAgentString.replace("; wv", "").replace(" Version/4.0", "")
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, false)

        downloader.attach(wv)
        wv.setOnLongClickListener { onHomeLongPress(wv) }
        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            downloader.enqueue(url, userAgent, contentDisposition, mimeType)
        }

        val media = ImageZip.mediaFor(wv)

        wv.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                if (request == null) return null
                if (!request.isForMainFrame && !inYoutube && AdBlocker.shouldBlock(request.url, pageHost)) {
                    blockedCount.incrementAndGet()
                    handler.post { updateShield() }
                    return AdBlocker.emptyResponse(request.url)
                }
                ImageZip.sniff(media, request.url, request.requestHeaders["Referer"])
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                val mainFrame = request?.isForMainFrame == true
                val gesture = request?.hasGesture() == true
                if (scheme == "http" || scheme == "https") {
                    if (mainFrame && uri.toString() != skipUrl && LinkBypass.matches(uri)) {
                        open(uri.toString())
                        return true
                    }
                    if (mainFrame && !gesture && AdBlocker.isBlockedHost(uri.host)) {
                        blockedCount.incrementAndGet()
                        handler.post { updateShield() }
                        return true
                    }
                    if (mainFrame) {
                        val tab = tabOf(view)
                        if (tab != null && tab.popup &&
                            (AdBlocker.isBlockedHost(uri.host) || NavGuard.shouldBlockPopup(uri, openerUri(tab), tab.openedByLink))
                        ) {
                            closeLater(tab)
                            notifyBlockedNavigation(uri.host)
                            return true
                        }
                        val current = view?.url?.let { Uri.parse(it) }
                        val redirect = request?.isRedirect == true
                        if (NavGuard.shouldBlockPage(uri, current, gesture, redirect) ||
                            NavGuard.shouldBlockAdHijack(uri, current, gesture, redirect, tappedLink(view))
                        ) {
                            notifyBlockedNavigation(uri.host)
                            return true
                        }
                    }
                    return false
                }
                if (NavGuard.isInert(scheme)) return false
                if (scheme == "market") return true
                if (NavGuard.shouldBlockExternal(scheme, gesture)) {
                    notifyBlockedNavigation(null)
                    return true
                }
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: Exception) {
                }
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val tab = tabOf(view)
                if (tab != null && tab.popup) {
                    val target = Uri.parse(url ?: "")
                    if (AdBlocker.isBlockedHost(target.host) || NavGuard.shouldBlockPopup(target, openerUri(tab), tab.openedByLink)) {
                        closeLater(tab)
                        return
                    }
                }
                tab?.icon = null
                media.clear()
                if (view !== webView) return
                findBar.close()
                blockedCount.set(0)
                updateShield()
                pageHost = Uri.parse(url ?: "").host
                showUrl(url)
                updateYoutubeMode(url)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (view !== webView) return
                pageHost = Uri.parse(url ?: "").host
                updateYoutubeMode(url)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (view != null && url != null && !url.startsWith(HOME_PREFIX)) {
                    val js = AdBlocker.cosmeticJs(Uri.parse(url).host)
                    if (js.isNotEmpty()) view.evaluateJavascript(js, null)
                    if (js.isNotEmpty() && !isYoutube(url)) view.evaluateJavascript(AdBlocker.OVERLAY_JS, null)
                }
                if (view != null && AdBlocker.activeFor(Uri.parse(url ?: "").host) && isYoutube(url)) {
                    view.evaluateJavascript(YoutubeAds.SCRIPT, null)
                }
                if (view != null && isGoogleSearch(url)) {
                    view.evaluateJavascript(HIDE_GOOGLE_HEADER_JS, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view === webView) showUrl(url)
                if (url != null) recordVisit(url)
                saveTabs()
                if (view != null && url != null && url.startsWith(HOME_PREFIX)) pushSites(view)
                if (view != null && isGoogleSearch(url)) {
                    view.evaluateJavascript(HIDE_GOOGLE_HEADER_JS, null)
                }
                if (view == null || url == null) return
                val host = Uri.parse(url).host ?: ""
                if (!AdBlocker.activeFor(host)) return
                val cosmetic = AdBlocker.cosmeticJs(host)
                if (cosmetic.isNotEmpty() && !url.startsWith(HOME_PREFIX)) view.evaluateJavascript(cosmetic, null)
                if (cosmetic.isNotEmpty() && !url.startsWith(HOME_PREFIX) && !isYoutube(url)) {
                    view.evaluateJavascript(AdBlocker.OVERLAY_JS, null)
                }
                if (host == "youtube.com" || host.endsWith(".youtube.com")) {
                    view.evaluateJavascript(YoutubeAds.SCRIPT, null)
                }
                if (AdBlocker.isSearchHost(host)) {
                    view.evaluateJavascript(AdBlocker.PROMO_JS, null)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view !== webView) return
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                val tab = tabOf(view) ?: return
                if (icon == null) return
                tab.icon = icon
                TabStore.writeImage(this@MainActivity, tab.id, TabStore.ICON, icon)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val now = SystemClock.elapsedRealtime()
                if (!isUserGesture || now - lastPopup < 800 || tabs.size >= MAX_TABS) {
                    notifyBlockedNavigation(null)
                    return false
                }
                lastPopup = now
                val byLink = tappedLink(view)
                val tab = newTab(popup = true, opener = tabOf(view))
                tab.openedByLink = byLink
                transport.webView = tab.view
                resultMsg?.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                tabOf(window)?.let { closeLater(it) }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                (window.decorView as FrameLayout).addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
                root.visibility = View.GONE
                setFullscreen(true)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        (window.decorView as FrameLayout).removeView(view)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        root.visibility = View.VISIBLE
        setFullscreen(false)
    }

    private fun setFullscreen(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 28) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode = if (on) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            }
            window.attributes = attrs
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController ?: return
            if (on) {
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && customView != null) setFullscreen(true)
    }

    private fun navigate(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> SearchEngines.GOOGLE + URLEncoder.encode(t, "UTF-8")
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
        root.requestFocus()
        open(url)
    }

    private fun notifyBlockedNavigation(host: String?) {
        blockedCount.incrementAndGet()
        updateShield()
        val now = System.currentTimeMillis()
        if (now - lastNavToast < 3000) return
        lastNavToast = now
        val text = if (host != null) "Redirección bloqueada: $host" else "Apertura automática bloqueada"
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun open(url: String) {
        val token = openToken.incrementAndGet()
        val view = webView
        NavGuard.allow(url)
        if (!LinkBypass.matches(Uri.parse(url))) {
            view.loadUrl(url)
            return
        }
        Toast.makeText(this, "Saltando acortador…", Toast.LENGTH_SHORT).show()
        Thread {
            val target = LinkBypass.resolveFinal(url)
            handler.post {
                if (isFinishing || token != openToken.get() || tabs.none { it.view === view }) return@post
                if (target != null) {
                    Toast.makeText(this, "Enlace expandido ✦", Toast.LENGTH_SHORT).show()
                    NavGuard.allow(target)
                    view.loadUrl(target)
                } else {
                    skipUrl = url
                    view.loadUrl(url)
                }
            }
        }.start()
    }

    private fun homeUrl(): String {
        val color = IconManager.current(this).color and 0xFFFFFF
        return HOME_PREFIX + "?c=" + String.format("%06X", color)
    }

    private fun refreshHome() {
        if (webView.url?.startsWith(HOME_PREFIX) == true) webView.loadUrl(homeUrl())
    }

    private fun showUrl(url: String?) {
        if (url == null || urlBar.hasFocus()) return
        urlBar.setText(if (url.startsWith(HOME_PREFIX)) "" else url)
    }

    private fun showMenu() {
        val siteHost = webView.url?.let { Uri.parse(it).host }
        val isPinned = webView.url?.let { SiteStore.pinnedName(this, it) } != null
        val megaUrl = webView.url?.takeIf { MegaApi.parse(it) != null }
        val megaItems = listOfNotNull(
            megaUrl?.let { url ->
                MainMenu.Item(MainMenu.Icon.DOWNLOAD, "Descargar carpeta de MEGA") {
                    MegaFolder.confirm(this, url, downloader)
                }
            }
        )
        val groups = listOf(
            listOf(
                MainMenu.Item(MainMenu.Icon.NEW_TAB, "Nueva pestaña") { openNewTab() },
                MainMenu.Item(MainMenu.Icon.TABS, "Pestañas (${tabs.size})") { showTabs() }
            ),
            listOf(
                MainMenu.Item(MainMenu.Icon.HOME, "Inicio") { webView.loadUrl(homeUrl()) },
                MainMenu.Item(
                    MainMenu.Icon.STAR,
                    if (isPinned) "Quitar de favoritos" else "Agregar a favoritos"
                ) { togglePin() },
                MainMenu.Item(MainMenu.Icon.SEARCH, "Buscar en la página") { openFind() },
                MainMenu.Item(MainMenu.Icon.DOWNLOAD, "Descargar fotos y videos (ZIP)") {
                    ImageZip.start(this, webView, downloader)
                }
            ),
            listOf(
                MainMenu.Item(MainMenu.Icon.SHIELD, "Bloqueador en este sitio", !AdBlocker.isAllowed(siteHost)) {
                    toggleSiteBlock()
                },
                MainMenu.Item(MainMenu.Icon.BLOCK, "Bloquear redirecciones", NavGuard.enabled) { toggleNavGuard() },
                MainMenu.Item(MainMenu.Icon.SKIP, "Saltar acortadores", LinkBypass.enabled) { toggleBypass() }
            ),
            listOf(
                MainMenu.Item(MainMenu.Icon.MOON, "YouTube oscuro", YoutubeTheme.enabled(this)) { toggleYoutubeDark() },
                MainMenu.Item(MainMenu.Icon.PALETTE, "Color del icono") { showIconPicker() }
            )
        ).toMutableList()
        if (megaItems.isNotEmpty()) groups.add(0, megaItems)
        MainMenu.show(this, root, groups)
    }

    private fun toggleYoutubeDark() {
        val on = !YoutubeTheme.enabled(this)
        YoutubeTheme.set(this, on)
        Toast.makeText(
            this,
            if (on) "YouTube oscuro activado ✦" else "YouTube oscuro desactivado",
            Toast.LENGTH_SHORT
        ).show()
        if (inYoutube) webView.reload()
    }

    private fun toggleBypass() {
        val on = !LinkBypass.enabled
        LinkBypass.setEnabled(this, on)
        Toast.makeText(
            this,
            if (on) "Saltar acortadores activado ✦" else "Saltar acortadores desactivado",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleSiteBlock() {
        val host = webView.url?.let { Uri.parse(it).host }
        if (host == null || webView.url?.startsWith(HOME_PREFIX) == true) return
        val allowed = AdBlocker.toggleAllowed(host)
        Toast.makeText(
            this,
            if (allowed) "Bloqueador desactivado en ${AdBlocker.site(host)}" else "Bloqueador activado en ${AdBlocker.site(host)} ✦",
            Toast.LENGTH_SHORT
        ).show()
        tabs.forEach { syncYoutubeAds(it) }
        updateShield()
        webView.reload()
    }

    private fun toggleNavGuard() {
        val on = !NavGuard.enabled
        NavGuard.setEnabled(this, on)
        Toast.makeText(
            this,
            if (on) "Bloquear redirecciones activado ✦" else "Bloquear redirecciones desactivado",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showIconPicker() {
        val current = IconManager.current(this)
        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Color del icono ✦")
            .setView(grid)
            .setNegativeButton("Cerrar", null)
            .create()

        IconManager.options.forEach { option ->
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(option.color)
                    if (option == current) setStroke(dp(3), Color.WHITE)
                }
                setOnClickListener {
                    IconManager.select(this@MainActivity, option)
                    refreshHome()
                    Toast.makeText(
                        this@MainActivity,
                        "Icono ${option.name.lowercase()} ✦",
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                }
            }
            val params = GridLayout.LayoutParams().apply {
                width = dp(56)
                height = dp(56)
                setMargins(dp(10), dp(10), dp(10), dp(10))
            }
            grid.addView(dot, params)
        }
        dialog.show()
    }

    private fun updateShield() {
        shield.text = if (AdBlocker.activeFor(pageHost)) "✦ ${blockedCount.get()}" else "✧ off"
    }

    private fun toggleShield() {
        AdBlocker.enabled = !AdBlocker.enabled
        tabs.forEach { syncYoutubeAds(it) }
        updateShield()
        webView.reload()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        downloader.onPermissionResult(requestCode)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.dataString?.let { open(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> hideCustomView()
            findBar.isOpen -> findBar.close()
            webView.canGoBack() -> webView.goBack()
            tabs.size > 1 && tabOf(webView)?.restored == false -> tabOf(webView)?.let { closeTab(it) }
            else -> super.onBackPressed()
        }
    }

    override fun onPause() {
        super.onPause()
        capturePreview()
        saveTabs()
        tabs.forEach { it.view.onPause() }
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { it.view.onResume() }
    }

    override fun onDestroy() {
        tabs.forEach { it.view.destroy() }
        tabs.clear()
        super.onDestroy()
    }
}
