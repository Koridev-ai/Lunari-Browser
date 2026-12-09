package com.lunari.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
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
import android.widget.TextView
import android.widget.Toast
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

    private lateinit var root: LinearLayout
    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var shield: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var barHandle: FrameLayout

    private lateinit var downloader: Downloader

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    companion object {
        private const val HOME_PREFIX = "file:///android_asset/home.html"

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
            "if(window.setSites){window.setSites(" + SiteStore.frequent(this).toString() + ");}",
            null
        )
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
        configureWebView()
        YoutubeTheme.apply(this)
        val startUrl = intent?.dataString
        if (startUrl != null) open(startUrl) else webView.loadUrl(homeUrl())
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
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
        topBar = top

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(MATCH, dp(3)))

        webView = WebView(this)

        barHandle = FrameLayout(this).apply {
            visibility = View.GONE
            setOnClickListener { setBars(topBar.visibility != View.VISIBLE) }
            val pill = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#99808080"))
                    cornerRadius = dp(2).toFloat()
                }
            }
            addView(pill, FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER))
        }

        val webFrame = FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(MATCH, MATCH))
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

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            loadWithOverviewMode = true
            useWideViewPort = true
            userAgentString = userAgentString.replace("; wv", "").replace(" Version/4.0", "")
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)

        downloader = Downloader(this, webView)
        downloader.attach()
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            downloader.enqueue(url, userAgent, contentDisposition, mimeType)
        }

        webView.webViewClient = object : WebViewClient() {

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
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme ?: return false
                if (scheme == "http" || scheme == "https") {
                    if (request?.isForMainFrame == true && uri.toString() != skipUrl && LinkBypass.matches(uri)) {
                        open(uri.toString())
                        return true
                    }
                    if (request?.isForMainFrame == true && request?.hasGesture() == false &&
                        AdBlocker.isBlockedHost(uri.host)
                    ) {
                        blockedCount.incrementAndGet()
                        handler.post { updateShield() }
                        return true
                    }
                    if (request?.isForMainFrame == true) {
                        val current = view?.url?.let { Uri.parse(it) }
                        val gesture = request?.hasGesture() == true
                        val redirect = request?.isRedirect == true
                        if (NavGuard.shouldBlockPage(uri, current, gesture, redirect)) {
                            notifyBlockedNavigation(uri.host)
                            return true
                        }
                    }
                    return false
                }
                if (scheme == "market") return true
                if (NavGuard.shouldBlockExternal(scheme, request?.hasGesture() == true)) {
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
                blockedCount.set(0)
                updateShield()
                pageHost = Uri.parse(url ?: "").host
                showUrl(url)
                updateYoutubeMode(url)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                pageHost = Uri.parse(url ?: "").host
                updateYoutubeMode(url)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (view != null && AdBlocker.enabled && url != null && !url.startsWith(HOME_PREFIX)) {
                    view.evaluateJavascript(AdBlocker.COSMETIC_JS, null)
                }
                if (view != null && AdBlocker.enabled && isYoutube(url)) {
                    view.evaluateJavascript(AdBlocker.YOUTUBE_JS, null)
                }
                if (view != null && isGoogleSearch(url)) {
                    view.evaluateJavascript(HIDE_GOOGLE_HEADER_JS, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                showUrl(url)
                if (url != null) recordVisit(url)
                if (view != null && url != null && url.startsWith(HOME_PREFIX)) pushSites(view)
                if (view != null && isGoogleSearch(url)) {
                    view.evaluateJavascript(HIDE_GOOGLE_HEADER_JS, null)
                }
                if (view == null || url == null || !AdBlocker.enabled) return
                view.evaluateJavascript(AdBlocker.COSMETIC_JS, null)
                val host = Uri.parse(url).host ?: ""
                if (host == "youtube.com" || host.endsWith(".youtube.com")) {
                    view.evaluateJavascript(AdBlocker.YOUTUBE_JS, null)
                }
                if (AdBlocker.isSearchHost(host)) {
                    view.evaluateJavascript(AdBlocker.PROMO_JS, null)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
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
        NavGuard.allow(url)
        if (!LinkBypass.matches(Uri.parse(url))) {
            webView.loadUrl(url)
            return
        }
        Toast.makeText(this, "Saltando acortador…", Toast.LENGTH_SHORT).show()
        Thread {
            val target = LinkBypass.resolveFinal(url)
            handler.post {
                if (isFinishing || token != openToken.get()) return@post
                if (target != null) {
                    Toast.makeText(this, "Enlace expandido ✦", Toast.LENGTH_SHORT).show()
                    NavGuard.allow(target)
                    webView.loadUrl(target)
                } else {
                    skipUrl = url
                    webView.loadUrl(url)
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
        val darkLabel = if (YoutubeTheme.enabled(this)) "activado" else "desactivado"
        val bypassLabel = if (LinkBypass.enabled) "activado" else "desactivado"
        val guardLabel = if (NavGuard.enabled) "activado" else "desactivado"
        val items = arrayOf(
            "Inicio",
            "Color del icono",
            "YouTube oscuro: $darkLabel",
            "Saltar acortadores: $bypassLabel",
            "Bloquear redirecciones: $guardLabel"
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Lunari ✦")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> webView.loadUrl(homeUrl())
                    1 -> showIconPicker()
                    2 -> toggleYoutubeDark()
                    3 -> toggleBypass()
                    4 -> toggleNavGuard()
                }
            }
            .show()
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
        shield.text = if (AdBlocker.enabled) "✦ ${blockedCount.get()}" else "✧ off"
    }

    private fun toggleShield() {
        AdBlocker.enabled = !AdBlocker.enabled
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
            webView.canGoBack() -> webView.goBack()
            else -> super.onBackPressed()
        }
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
