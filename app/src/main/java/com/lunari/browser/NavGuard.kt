package com.lunari.browser

import android.content.Context
import android.net.Uri

object NavGuard {

    private const val PREFS = "lunari"
    private const val KEY = "block_auto_redirects"
    private val INERT_SCHEMES = setOf("about", "data", "blob", "javascript", "file")
    private val BROWSER_SCHEMES = setOf(
        "intent",
        "googlechrome",
        "googlechromes",
        "chrome",
        "brave",
        "view-source",
        "microsoft-edge",
        "firefox",
        "opera",
        "opera-http",
        "opera-https",
        "x-safari-http",
        "x-safari-https"
    )

    private val TRUSTED_SITES = setOf(
        "google.com",
        "gstatic.com",
        "apple.com",
        "microsoft.com",
        "microsoftonline.com",
        "live.com",
        "github.com",
        "facebook.com",
        "twitter.com",
        "x.com",
        "linkedin.com",
        "paypal.com",
        "discord.com",
        "whatsapp.com",
        "wa.me",
        "t.me",
        "telegram.org",
        "pinterest.com",
        "reddit.com",
        "spotify.com",
        "amazon.com",
        "stripe.com",
        "mediafire.com",
        "mega.nz",
        "mega.io",
        "dropbox.com",
        "dropboxusercontent.com",
        "1drv.ms",
        "gofile.io",
        "pixeldrain.com",
        "ranoz.gg"
    )

    private val TRUSTED_PATH = Regex(
        "(?i)/(login|logout|signin|signup|sign-in|sign-up|auth|oauth2?|sso|callback|authorize|checkout|pay|share|sharer|intent)(/|\\.|\\?|$)"
    )

    private val AD_PARAMS = Regex(
        "(?i)[?&](clickid|click_id|zoneid|zone_id|subid|sub_id|aff_sub|aff_id|affid|campaignid|campaign_id|adid|ad_id|bannerid|banner_id|creativeid|creative_id|pubid|publisher_id|ymid|clicktoken|click_token)="
    )

    private val AD_PATH = Regex(
        "(?i)/(click|clicks|clk|redirect|redir|rd|go|out|jump|track|tracking|trk|aff|affiliate|adclick|popunder|smartlink|lander|landing|offer|offers|direct)(/|\\.php|\\.html?|$)"
    )

    @Volatile
    var enabled: Boolean = true
        private set

    @Volatile
    private var allowedUrl: String? = null

    fun init(context: Context) {
        enabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, on)
            .apply()
    }

    fun allow(url: String) {
        allowedUrl = url
    }

    fun isInert(scheme: String): Boolean = scheme in INERT_SCHEMES

    fun isTrustedFlow(target: Uri): Boolean {
        val host = target.host ?: return false
        if (AdBlocker.site(host) in TRUSTED_SITES) return true
        return TRUSTED_PATH.containsMatchIn(target.path ?: "")
    }

    fun looksLikeAd(target: Uri): Boolean {
        if (AD_PARAMS.containsMatchIn(target.toString())) return true
        return AD_PATH.containsMatchIn(target.path ?: "")
    }

    fun shouldBlockPage(target: Uri, current: Uri?, hasGesture: Boolean, isRedirect: Boolean): Boolean {
        if (!enabled || hasGesture || isRedirect) return false
        if (target.toString() == allowedUrl) return false
        if (isTrustedFlow(target)) return false
        val from = current ?: return false
        val fromScheme = from.scheme
        if (fromScheme != "http" && fromScheme != "https") return false
        if (LinkBypass.matches(from)) return false
        val fromHost = from.host ?: return false
        val toHost = target.host ?: return false
        return AdBlocker.site(toHost) != AdBlocker.site(fromHost)
    }

    fun shouldBlockAdHijack(
        target: Uri,
        current: Uri?,
        hasGesture: Boolean,
        isRedirect: Boolean,
        tappedLink: Boolean
    ): Boolean {
        if (!enabled || !hasGesture || isRedirect || tappedLink) return false
        if (target.toString() == allowedUrl) return false
        val toHost = target.host ?: return false
        val fromHost = current?.host ?: return false
        if (AdBlocker.site(toHost) == AdBlocker.site(fromHost)) return false
        if (AdBlocker.isBlockedHost(toHost)) return true
        if (isTrustedFlow(target)) return false
        return looksLikeAd(target)
    }

    fun shouldBlockPopup(target: Uri, opener: Uri?, openedByLink: Boolean): Boolean {
        if (!enabled || openedByLink) return false
        val toHost = target.host ?: return false
        if (AdBlocker.isBlockedHost(toHost)) return true
        if (isTrustedFlow(target)) return false
        val fromHost = opener?.host ?: return false
        return AdBlocker.site(toHost) != AdBlocker.site(fromHost)
    }

    fun shouldBlockExternal(scheme: String, hasGesture: Boolean): Boolean =
        scheme in BROWSER_SCHEMES || (enabled && !hasGesture)
}
