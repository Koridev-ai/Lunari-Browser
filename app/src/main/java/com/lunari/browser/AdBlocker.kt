package com.lunari.browser

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object AdBlocker {

    private const val HOSTS_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    private val COSMETIC_SELECTORS = listOf(
        "ins.adsbygoogle", ".adsbygoogle", "[class*=\"adsbygoogle\"]", ".google-auto-placed",
        "[id^=\"google_ads\"]", "[id^=\"google_image_div\"]", "[id^=\"aswift_\"]", "[id^=\"div-gpt-ad\"]",
        "[id^=\"ad-slot\"]", "[id^=\"ezoic-pub-ad\"]", ".ezoic-ad", "[data-ad-slot]", "[data-ad-client]",
        "[data-google-query-id]", ".ad-slot", ".ad-container", ".ad-banner", ".ad-wrapper", ".ad-unit",
        ".ad-box", ".ad_unit", ".ad-placeholder", ".banner-ad", ".banner_ad", ".text-ad", ".native-ad",
        ".sponsored-ad", ".advert", ".advertisement", ".advertise", ".adsbox-wrapper",
        "[aria-label=\"Advertisement\"]", "[aria-label=\"Advertisement\" i]", "[aria-label=\"Publicidad\"]",
        "[aria-label=\"Anuncio\"]", "[data-testid=\"ad\"]", "[data-ad]", "[data-ad-unit]",
        "[id*=\"taboola\"]", "[class*=\"taboola\"]", ".OUTBRAIN", "[id^=\"outbrain\"]", ".trc_rbox", ".mgbox",
        "[id^=\"mgid\"]", "[id^=\"amzn-assoc\"]", "[id^=\"adngin\"]",
        "iframe[src*=\"doubleclick\"]", "iframe[src*=\"googlesyndication\"]", "iframe[src*=\"adservice\"]",
        "iframe[src*=\"amazon-adsystem\"]", "iframe[src*=\"adnxs\"]", "iframe[src*=\"criteo\"]",
        "iframe[src*=\"taboola\"]", "iframe[src*=\"outbrain\"]", "iframe[src*=\"popads\"]",
        "iframe[src*=\"exoclick\"]", "iframe[src*=\"adsterra\"]", "iframe[src*=\"propellerads\"]",
        "iframe[id^=\"google_ads_iframe\"]",
        "a[href*=\"doubleclick.net/\"]", "a[href*=\"googleadservices.com/\"]", "a[href*=\"adclick.g.doubleclick\"]"
    )

    val COSMETIC_JS: String =
        "(function(){if(document.getElementById('__nab_css'))return;var s=document.createElement('style');" +
            "s.id='__nab_css';s.textContent=" +
            JSONObject.quote(COSMETIC_SELECTORS.joinToString(",") + "{display:none!important;min-height:0!important}") +
            ";(document.head||document.documentElement).appendChild(s);})();"

    const val YOUTUBE_JS =
        """(function(){
if(window.__nabYt)return;
window.__nabYt=1;
var adOn=false,saved=null;
var st=document.createElement('style');
st.textContent='#masthead-ad,#player-ads,ytd-ad-slot-renderer,ad-slot-renderer,ytd-promoted-sparkles-web-renderer,ytm-promoted-sparkles-web-renderer,ytd-display-ad-renderer,ytd-banner-promo-renderer,ytd-statement-banner-renderer,ytd-in-feed-ad-layout-renderer,ytd-player-legacy-desktop-watch-ads-renderer,ytm-companion-ad-renderer,ytd-companion-slot-renderer,.ytp-ad-overlay-container,.ytp-ad-overlay-slot,.ytp-ad-image-overlay,.ytp-ad-text-overlay,ytd-rich-item-renderer:has(ytd-ad-slot-renderer),ytd-rich-section-renderer:has(ytd-statement-banner-renderer){display:none!important}';
(document.head||document.documentElement).appendChild(st);
var skipSel='.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-container button,.ytp-ad-skip-button-slot button';
function tick(){
var p=document.querySelector('.html5-video-player');
var v=document.querySelector('video.html5-main-video')||document.querySelector('video');
if(!p||!v)return;
var ad=p.classList.contains('ad-showing')||!!document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-container');
if(ad){
if(!adOn){adOn=true;saved={m:v.muted,r:v.playbackRate};}
v.muted=true;
try{v.playbackRate=16;}catch(e){}
try{if(isFinite(v.duration)&&v.duration>0&&v.currentTime<v.duration-0.3){v.currentTime=v.duration-0.1;}}catch(e){}
var bs=document.querySelectorAll(skipSel);
for(var i=0;i<bs.length;i++){try{bs[i].click();}catch(e){}}
}else if(adOn){
adOn=false;
try{v.playbackRate=saved?saved.r:1;}catch(e){}
v.muted=saved?saved.m:false;
saved=null;
}
var o=document.querySelector('.ytp-ad-overlay-close-button');
if(o){o.click();}
}
setInterval(tick,250);
})();"""

    const val PROMO_JS =
        """(function(){
if(window.__nabPromo)return;
window.__nabPromo=1;
var links=/(duckduckgo\.com\/app|brave\.com\/(download|mobile)|play\.google\.com\/store|google\.com\/chrome|apps\.apple\.com|^market:)/i;
var words=/(prueba el navegador|prueba (duckduckgo|brave|chrome)|descarga(r)? (el |la )?(navegador|app)|instala(r)? (el |la )?(navegador|app)|try the (duckduckgo |brave )?browser|get the (app|browser)|install (the )?(app|browser)|download (the )?(app|browser))/i;
function hide(e){e.style.setProperty('display','none','important');}
function target(e){
var n=e;
for(var i=0;i<8&&n&&n!==document.body&&n!==document.documentElement;i++){
var p=getComputedStyle(n).position;
if(p==='fixed'||p==='sticky')return n;
n=n.parentElement;
}
n=e;
for(var j=0;j<3&&n.parentElement&&n.parentElement!==document.body;j++){
if((n.parentElement.innerText||'').length>300)break;
n=n.parentElement;
}
return n;
}
function hideAll(t){
hide(t);
var p=t.parentElement;
if(!p)return;
for(var k=0;k<p.children.length;k++){
var s=p.children[k];
if(s===t)continue;
var pos=getComputedStyle(s).position;
if((pos==='fixed'||pos==='sticky')&&(s.innerText||'').trim().length<3)hide(s);
}
}
function scan(){
var list=document.querySelectorAll('a[href],button,[role=button]');
for(var i=0;i<list.length;i++){
var e=list[i];
if(e.__nab)continue;
var href=e.getAttribute('href')||'';
var txt=(e.innerText||'').slice(0,120);
if(links.test(href)||words.test(txt)){
e.__nab=1;
hideAll(target(e));
}
}
}
scan();
new MutationObserver(scan).observe(document.documentElement,{childList:true,subtree:true});
})();"""

    private val builtIn = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "google-analytics.com",
        "adnxs.com",
        "adsrvr.org",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "amazon-adsystem.com",
        "advertising.com",
        "adcolony.com",
        "applovin.com",
        "mopub.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.net",
        "adsterra.com",
        "revcontent.com",
        "mgid.com",
        "zedo.com",
        "smartadserver.com",
        "adform.net",
        "bidswitch.net",
        "33across.com",
        "sharethrough.com",
        "teads.tv",
        "yieldmo.com",
        "media.net",
        "ads.twitter.com",
        "ads.yahoo.com",
        "analytics.yahoo.com",
        "hotjar.com",
        "adroll.com",
        "inmobi.com",
        "smaato.net",
        "ironsrc.com",
        "vungle.com",
        "chartboost.com",
        "adcash.com",
        "clickadu.com",
        "hilltopads.net",
        "googletagservices.com",
        "2mdn.net",
        "serving-sys.com",
        "adsafeprotected.com",
        "doubleverify.com",
        "indexww.com",
        "lijit.com",
        "sovrn.com",
        "contextweb.com",
        "triplelift.com",
        "gumgum.com",
        "1rx.io",
        "adtechus.com",
        "tapad.com",
        "bluekai.com",
        "krxd.net",
        "imrworldwide.com",
        "exelator.com",
        "everesttech.net",
        "mathtag.com",
        "rlcdn.com",
        "agkn.com",
        "adform.com",
        "yieldlab.net",
        "an.yandex.ru",
        "adfox.ru",
        "a-ads.com",
        "adskeeper.com",
        "richpush.co",
        "pushnami.com",
        "popunderjs.com",
        "tsyndicate.com",
        "ad-maven.com",
        "admaven.com",
        "monetag.com",
        "clickaine.com",
        "evadav.com",
        "adsco.re",
        "bidr.io",
        "ads.pubmatic.com",
        "amazon-adsystem.com",
        "smartclip.net",
        "spotxchange.com",
        "spotx.tv",
        "springserve.com",
        "stickyadstv.com",
        "freewheel.tv",
        "innovid.com",
        "tremorhub.com",
        "connatix.com",
        "primis.tech",
        "seedtag.com",
        "undertone.com",
        "kargo.com",
        "nativo.com",
        "adblade.com",
        "zemanta.com",
        "revjet.com",
        "revcontent.com",
        "adspyglass.com",
        "trafficfactory.biz",
        "trafficstars.com",
        "ero-advertising.com",
        "adxpansion.com",
        "adtng.com",
        "realsrv.com",
        "magsrv.com",
        "syndication.exoclick.com"
    )

    private val alwaysPatterns = listOf("/pagead/", "adsbygoogle.js", "/doubleclick/", "show_ads.js", "show_ads_impl")

    private val thirdPartyPatterns = listOf(
        Regex("/(ads?|adv|adserver|adservice|adframe|adview|adsense|adverts?|advertising|popunder|clickunder)(/|\\.js|\\.php|\\?)", RegexOption.IGNORE_CASE),
        Regex("/(prebid|pbjs|gpt|amazon-?apstag|apstag)[^/?]*\\.js", RegexOption.IGNORE_CASE),
        Regex("[/._-](popunder|clickunder|pop-?under)[/._-]", RegexOption.IGNORE_CASE),
        Regex("[?&](adunit|ad_unit|adslot|ad_slot|adzone|ad_zone)=", RegexOption.IGNORE_CASE)
    )

    private val secondLevel = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go")

    @Volatile
    private var blocked: Set<String> = builtIn

    @Volatile
    var enabled: Boolean = true

    fun init(context: Context) {
        val file = File(context.filesDir, "hosts.txt")
        Thread {
            if (file.exists()) load(file)
            val stale = !file.exists() || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS
            if (stale) download(file)
        }.start()
    }

    fun shouldBlock(uri: Uri, pageHost: String? = null): Boolean {
        if (!enabled) return false
        val scheme = uri.scheme ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host ?: return false
        if (hostBlocked(host)) return true
        val full = uri.toString()
        if (alwaysPatterns.any { full.contains(it, ignoreCase = true) }) return true
        if (pageHost == null || !isThirdParty(host, pageHost)) return false
        return thirdPartyPatterns.any { it.containsMatchIn(full) }
    }

    fun isBlockedHost(host: String?): Boolean {
        if (!enabled || host == null) return false
        return hostBlocked(host)
    }

    private fun site(host: String): String {
        val parts = host.lowercase().trimEnd('.').split('.')
        if (parts.size <= 2) return parts.joinToString(".")
        val tail = parts[parts.size - 2]
        val take = if (tail in secondLevel && parts.last().length == 2) 3 else 2
        return parts.takeLast(take).joinToString(".")
    }

    private fun isThirdParty(host: String, pageHost: String): Boolean = site(host) != site(pageHost)

    fun isSearchHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "duckduckgo.com" || h.endsWith(".duckduckgo.com") ||
            h == "search.brave.com" ||
            h == "bing.com" || h.endsWith(".bing.com") ||
            Regex("^(www\\.)?google\\.[a-z.]+$").matches(h)
    }

    private val pixel: ByteArray =
        Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", Base64.DEFAULT)

    fun emptyResponse(uri: Uri? = null): WebResourceResponse {
        val path = (uri?.path ?: "").lowercase()
        val ext = path.substringAfterLast('.', "")
        return when (ext) {
            "gif", "png", "jpg", "jpeg", "webp", "svg", "ico" ->
                WebResourceResponse("image/gif", null, ByteArrayInputStream(pixel))
            "js", "mjs" ->
                WebResourceResponse("application/javascript", "utf-8", ByteArrayInputStream(ByteArray(0)))
            "css" ->
                WebResourceResponse("text/css", "utf-8", ByteArrayInputStream(ByteArray(0)))
            "html", "htm", "php", "" ->
                WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(ByteArray(0)))
            else ->
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
    }

    private fun hostBlocked(host: String): Boolean {
        val set = blocked
        var h = host.lowercase()
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    private fun load(file: File) {
        try {
            val set = HashSet<String>(builtIn)
            file.forEachLine { line ->
                val t = line.substringBefore('#').trim()
                if (t.isEmpty()) return@forEachLine
                val parts = t.split(Regex("\\s+"))
                val host = if (parts.size >= 2) parts[1] else parts[0]
                if (host.contains('.') && host != "0.0.0.0") set.add(host.lowercase())
            }
            blocked = set
        } catch (e: Exception) {
        }
    }

    private fun download(file: File) {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(HOSTS_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            if (conn.responseCode != 200) return
            val tmp = File(file.parentFile, "hosts.tmp")
            conn.inputStream.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (tmp.renameTo(file)) load(file)
        } catch (e: Exception) {
        } finally {
            conn?.disconnect()
        }
    }
}
