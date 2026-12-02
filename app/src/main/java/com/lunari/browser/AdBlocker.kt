package com.lunari.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object AdBlocker {

    private const val HOSTS_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    const val COSMETIC_JS =
        """(function(){if(document.getElementById('__nab_css'))return;var s=document.createElement('style');s.id='__nab_css';s.textContent='ins.adsbygoogle,.adsbygoogle,[id^="google_ads"],[id^="div-gpt-ad"],[id^="ad-slot"],.ad-slot,.ad-container,.ad-banner,.advert,.advertisement,[aria-label="Advertisement"],[aria-label="Publicidad"],iframe[src*="doubleclick"],iframe[src*="googlesyndication"],iframe[src*="adservice"]{display:none!important}';(document.head||document.documentElement).appendChild(s);})();"""

    const val YOUTUBE_JS =
        """(function(){
if(window.__nabYt)return;
window.__nabYt=1;
var adOn=false,saved=null;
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
        "hilltopads.net"
    )

    private val urlPatterns = listOf("/pagead/", "adsbygoogle.js")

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

    fun shouldBlock(uri: Uri): Boolean {
        if (!enabled) return false
        val scheme = uri.scheme ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host ?: return false
        if (hostBlocked(host)) return true
        val full = uri.toString()
        return urlPatterns.any { full.contains(it) }
    }

    fun isSearchHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "duckduckgo.com" || h.endsWith(".duckduckgo.com") ||
            h == "search.brave.com" ||
            h == "bing.com" || h.endsWith(".bing.com") ||
            Regex("^(www\\.)?google\\.[a-z.]+$").matches(h)
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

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

 
