package com.lunari.browser

import android.content.Context
import android.content.SharedPreferences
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
    private const val EASYLIST_URL = "https://easylist.to/easylist/easylist.txt"
    private const val EASYLIST_ES_URL = "https://easylist-downloads.adblockplus.org/easylistspanish.txt"
    private const val MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000
    private const val PREFS = "lunari_adblock"
    private const val KEY_ALLOW = "allowed_sites"
    private const val HOSTS_FILE = "hosts.txt"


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
    const val OVERLAY_JS =
        """(function(){
if(window.__lunariOv)return;
window.__lunariOv=1;
var sl=['co','com','net','org','gov','edu','ac','or','ne','go'];
function site(h){
var p=h.toLowerCase().split('.');
var n=p.length;
if(n<=2)return p.join('.');
var two=sl.indexOf(p[n-2])>=0&&p[n-1].length===2;
return p.slice(two?-3:-2).join('.');
}
var here=site(location.hostname);
function foreign(a){
if(!a||!a.href)return false;
try{
var u=new URL(a.href,location.href);
return (u.protocol==='http:'||u.protocol==='https:')&&site(u.hostname)!==here;
}catch(e){return false;}
}
function sweep(){
if(!document.body)return;
var list=document.querySelectorAll('body>*,body>*>*');
for(var i=0;i<list.length;i++){
var e=list[i];
if(e.__lnr)continue;
var cs=getComputedStyle(e);
if(cs.position!=='fixed'&&cs.position!=='absolute')continue;
var r=e.getBoundingClientRect();
if(r.width<innerWidth*0.7||r.height<innerHeight*0.7)continue;
var txt=(e.innerText||'').trim();
var bare=cs.backgroundColor==='rgba(0, 0, 0, 0)'&&cs.backgroundImage==='none'&&txt.length===0&&!e.querySelector('img,video,canvas,svg,input,button,textarea,select');
var clear=parseFloat(cs.opacity)<0.05||bare;
if(!clear)continue;
var link=e.tagName==='A'?e:e.querySelector('a[href]');
var hostile=foreign(link)||e.tagName==='IFRAME';
var shield=cs.position==='fixed'&&parseInt(cs.zIndex,10)>1000&&txt.length===0;
if(hostile||shield){
e.__lnr=1;
e.style.setProperty('display','none','important');
}
}
}
var n=0;
var t=setInterval(function(){sweep();if(++n>40)clearInterval(t);},750);
var q=null;
var obs=new MutationObserver(function(){
if(q)return;
q=setTimeout(function(){q=null;sweep();},300);
});
obs.observe(document.documentElement,{childList:true,subtree:true});
setTimeout(function(){obs.disconnect();},60000);
sweep();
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

    private val extraPatterns = listOf(
        Regex("/(adbanner|adframe|adrotat\\w*|adserve\\w*|adclick|adimages?|adtech)[/._-]", RegexOption.IGNORE_CASE),
        Regex("[/._-](ads?|adv)[-_.](banner|slot|frame|unit|server|loader|manager|config|tag)s?[^/]*\\.(js|php|html?)", RegexOption.IGNORE_CASE),
        Regex("/(pixel|beacon|impression)s?[^/]*\\.(gif|php)\\?", RegexOption.IGNORE_CASE)
    )

    private val ignoredOptions = setOf(
        "script", "image", "stylesheet", "subdocument", "xmlhttprequest", "xhr", "object",
        "ping", "media", "font", "other", "match-case", "important"
    )

    private val unsupportedCosmetic = listOf(
        ":-abp-", ":has-text(", ":xpath(", ":matches-", ":contains(", ":style(", ":remove(",
        ":upward(", ":nth-ancestor(", ":min-text-length(", ":watch-attr(", ":others(", "{", "}"
    )

    private val whitespace = Regex("\\s+")

    private class PathRule(val third: Boolean, val literal: String?, val regex: Regex?)

    private class Data(
        val hosts: Set<String>,
        val thirdHosts: Set<String>,
        val exceptions: Set<String>,
        val pathRules: Map<String, List<PathRule>>,
        val domainCss: Map<String, List<String>>,
        val genericQuoted: String
    )

    private fun cssRules(selectors: Collection<String>): String {
        val sb = StringBuilder()
        for (s in selectors) sb.append(s).append("{display:none!important}\n")
        return sb.toString()
    }

    private fun baseData(): Data = Data(
        builtIn,
        emptySet(),
        emptySet(),
        emptyMap(),
        emptyMap(),
        JSONObject.quote(cssRules(COSMETIC_SELECTORS))
    )

    @Volatile
    private var data: Data = baseData()

    @Volatile
    private var allowed: Set<String> = emptySet()

    private var prefs: SharedPreferences? = null

    @Volatile
    var enabled: Boolean = true

    fun init(context: Context) {
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        allowed = HashSet(p.getStringSet(KEY_ALLOW, emptySet()) ?: emptySet())
        val dir = app.filesDir
        val sources = listOf(
            File(dir, HOSTS_FILE) to HOSTS_URL,
            File(dir, "easylist.txt") to EASYLIST_URL,
            File(dir, "easylist_es.txt") to EASYLIST_ES_URL
        )
        Thread {
            if (sources.any { it.first.exists() }) rebuild(sources.map { it.first })
            var changed = false
            for ((file, url) in sources) {
                val stale = !file.exists() || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS
                if (stale && download(file, url)) changed = true
            }
            if (changed) rebuild(sources.map { it.first })
        }.start()
    }

    fun isAllowed(host: String?): Boolean {
        if (host == null) return false
        return allowed.contains(site(host))
    }

    fun activeFor(host: String?): Boolean = enabled && !isAllowed(host)

    fun toggleAllowed(host: String): Boolean {
        val key = site(host)
        val next = HashSet(allowed)
        val nowAllowed = if (next.contains(key)) {
            next.remove(key)
            false
        } else {
            next.add(key)
            true
        }
        allowed = next
        prefs?.edit()?.putStringSet(KEY_ALLOW, HashSet(next))?.apply()
        return nowAllowed
    }

    fun cosmeticJs(host: String?): String {
        if (!activeFor(host)) return ""
        val d = data
        val sb = StringBuilder()
        if (host != null) {
            var h = host.lowercase()
            while (true) {
                d.domainCss[h]?.let { sb.append(cssRules(it)) }
                val i = h.indexOf('.')
                if (i < 0) break
                h = h.substring(i + 1)
            }
        }
        return "(function(){if(document.getElementById('__nab_css'))return;" +
            "var s=document.createElement('style');s.id='__nab_css';" +
            "s.textContent=" + d.genericQuoted + "+" + JSONObject.quote(sb.toString()) + ";" +
            "(document.head||document.documentElement).appendChild(s);" +
            "new MutationObserver(function(){if(!s.isConnected)(document.head||document.documentElement).appendChild(s);})" +
            ".observe(document.documentElement,{childList:true});})();"
    }

    fun shouldBlock(uri: Uri, pageHost: String? = null): Boolean {
        if (!enabled) return false
        val scheme = uri.scheme ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host ?: return false
        if (pageHost != null && isAllowed(pageHost)) return false
        val d = data
        if (matchSet(d.exceptions, host)) return false
        if (matchSet(d.hosts, host)) return true
        val third = pageHost != null && isThirdParty(host, pageHost)
        if (third && matchSet(d.thirdHosts, host)) return true
        if (matchPath(d, uri, host, third)) return true
        val full = uri.toString()
        if (alwaysPatterns.any { full.contains(it, ignoreCase = true) }) return true
        if (!third) return false
        return thirdPartyPatterns.any { it.containsMatchIn(full) } || extraPatterns.any { it.containsMatchIn(full) }
    }

    fun isBlockedHost(host: String?): Boolean {
        if (!enabled || host == null) return false
        val d = data
        if (matchSet(d.exceptions, host)) return false
        return matchSet(d.hosts, host)
    }


    fun site(host: String): String {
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


    private fun matchSet(set: Set<String>, host: String): Boolean {
        var h = host.lowercase()
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    private fun matchPath(d: Data, uri: Uri, host: String, third: Boolean): Boolean {
        if (d.pathRules.isEmpty()) return false
        var tail: String? = null
        var h = host.lowercase()
        while (true) {
            val rules = d.pathRules[h]
            if (rules != null) {
                val t = tail ?: ((uri.encodedPath ?: "") + (uri.encodedQuery?.let { "?$it" } ?: "")).also { tail = it }
                for (r in rules) {
                    if (r.third && !third) continue
                    val literal = r.literal
                    if (literal != null) {
                        if (t.startsWith(literal, ignoreCase = true)) return true
                    } else if (r.regex?.containsMatchIn(t) == true) {
                        return true
                    }
                }
            }
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    private fun rebuild(files: List<File>) {
        try {
            val hosts = HashSet<String>(builtIn)
            val thirdHosts = HashSet<String>()
            val exceptions = HashSet<String>()
            val pathRules = HashMap<String, MutableList<PathRule>>()
            val domainCss = HashMap<String, MutableList<String>>()
            val generic = LinkedHashSet<String>(COSMETIC_SELECTORS)
            for (file in files) {
                if (!file.exists()) continue
                val isHosts = file.name == HOSTS_FILE
                file.forEachLine { raw ->
                    val line = raw.trim()
                    if (line.isEmpty()) return@forEachLine
                    if (isHosts) {
                        parseHostsLine(line, hosts)
                        return@forEachLine
                    }
                    val c = line[0]
                    if (c == '!' || c == '[') return@forEachLine
                    if (line.contains("##")) {
                        parseCosmetic(line, domainCss, generic)
                    } else if (!line.contains('#')) {
                        parseNetwork(line, hosts, thirdHosts, exceptions, pathRules)
                    }
                }
            }
            data = Data(hosts, thirdHosts, exceptions, pathRules, domainCss, JSONObject.quote(cssRules(generic)))
        } catch (e: Exception) {
        }
    }

    private fun parseHostsLine(line: String, hosts: MutableSet<String>) {
        val t = line.substringBefore('#').trim()
        if (t.isEmpty()) return
        val parts = t.split(whitespace)
        val host = if (parts.size >= 2) parts[1] else parts[0]
        if (host.contains('.') && host != "0.0.0.0") hosts.add(host.lowercase())
    }

    private fun parseCosmetic(
        line: String,
        domainCss: MutableMap<String, MutableList<String>>,
        generic: MutableSet<String>
    ) {
        val i = line.indexOf("##")
        val selector = line.substring(i + 2).trim()
        if (selector.isEmpty() || selector.startsWith("+js")) return
        if (unsupportedCosmetic.any { selector.contains(it) }) return
        val domains = line.substring(0, i)
        if (domains.isEmpty()) {
            generic.add(selector)
            return
        }
        for (d in domains.split(',')) {
            val dom = d.trim().lowercase()
            if (dom.isEmpty() || dom.startsWith("~")) continue
            domainCss.getOrPut(dom) { ArrayList() }.add(selector)
        }
    }

    private fun parseNetwork(
        raw: String,
        hosts: MutableSet<String>,
        thirdHosts: MutableSet<String>,
        exceptions: MutableSet<String>,
        pathRules: MutableMap<String, MutableList<PathRule>>
    ) {
        var line = raw
        var exception = false
        if (line.startsWith("@@")) {
            exception = true
            line = line.substring(2)
        }
        var third = false
        val d = line.lastIndexOf('$')
        if (d >= 0 && !line.substring(d + 1).contains('/')) {
            val opts = line.substring(d + 1).split(',')
            line = line.substring(0, d)
            for (o in opts) {
                val k = o.trim().lowercase()
                if (k == "third-party" || k == "3p") {
                    third = true
                } else if (k !in ignoredOptions) {
                    return
                }
            }
        }
        if (!line.startsWith("||")) return
        val body = line.substring(2).removeSuffix("|")
        val end = body.indexOfFirst { it == '^' || it == '/' || it == '*' || it == '?' || it == ':' }
        val host = (if (end < 0) body else body.substring(0, end)).lowercase()
        if (host.isEmpty() || !host.contains('.')) return
        val rest = if (end < 0) "" else body.substring(end)
        if (rest.startsWith(":")) return
        val hostOnly = rest.isEmpty() || rest == "^"
        if (exception) {
            if (hostOnly && !third) exceptions.add(host)
            return
        }
        if (hostOnly) {
            if (third) thirdHosts.add(host) else hosts.add(host)
            return
        }
        val rule = if (rest.contains('*') || rest.contains('^')) {
            PathRule(third, null, toRegex(rest))
        } else {
            PathRule(third, rest, null)
        }
        pathRules.getOrPut(host) { ArrayList() }.add(rule)
    }

    private fun toRegex(pattern: String): Regex? {
        val sb = StringBuilder("^")
        for (ch in pattern) {
            when {
                ch == '*' -> sb.append(".*")
                ch == '^' -> sb.append("(?:[^\\w.%-]|\$)")
                ch.isLetterOrDigit() || ch == '/' || ch == '_' || ch == '-' || ch == '=' || ch == '&' || ch == '%' -> sb.append(ch)
                else -> sb.append(Regex.escape(ch.toString()))
            }
        }
        return try {
            Regex(sb.toString(), RegexOption.IGNORE_CASE)
        } catch (e: Exception) {
            null
        }
    }

    private fun download(file: File, url: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.instanceFollowRedirects = true
            if (conn.responseCode != 200) return false
            val tmp = File(file.parentFile, file.name + ".tmp")
            conn.inputStream.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            tmp.length() > 0 && tmp.renameTo(file)
        } catch (e: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }
}
