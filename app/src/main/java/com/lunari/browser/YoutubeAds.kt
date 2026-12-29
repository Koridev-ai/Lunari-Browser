package com.lunari.browser

import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

object YoutubeAds {

    private val ORIGINS = setOf(
        "https://youtube.com",
        "https://*.youtube.com",
        "https://youtube-nocookie.com",
        "https://*.youtube-nocookie.com"
    )

    fun attach(view: WebView): ScriptHandler? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return null
        return WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, ORIGINS)
    }

    const val SCRIPT =
        """(function(){
if(window.__lunariYt)return;
window.__lunariYt=1;
var keys=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams'];
function strip(o){
if(!o||typeof o!=='object')return;
for(var i=0;i<keys.length;i++){if(keys[i] in o){delete o[keys[i]];}}
}
function isAdEntry(e){
var c=e&&e.command&&e.command.reelWatchEndpoint;
return !!(c&&c.adClientParams&&c.adClientParams.isAd);
}
function clean(o){
if(!o||typeof o!=='object')return;
strip(o);
strip(o.playerResponse);
if(Array.isArray(o.entries)&&o.entries.some(isAdEntry)){
o.entries=o.entries.filter(function(e){return !isAdEntry(e);});
}
}
function prune(d){
try{
if(Array.isArray(d)){for(var i=0;i<d.length;i++){clean(d[i]);}}else{clean(d);}
}catch(e){}
return d;
}
var parse=JSON.parse;
JSON.parse=function(){return prune(parse.apply(this,arguments));};
if(window.Response&&Response.prototype.json){
var json=Response.prototype.json;
Response.prototype.json=function(){return json.apply(this,arguments).then(prune);};
}
function trap(name){
var value=prune(window[name]);
try{
Object.defineProperty(window,name,{configurable:true,enumerable:true,get:function(){return value;},set:function(v){value=prune(v);}});
}catch(e){}
}
trap('ytInitialPlayerResponse');
trap('ytInitialReelWatchSequenceResponse');
var hidden=['#masthead-ad','#player-ads','ytd-ad-slot-renderer','ad-slot-renderer','ytd-promoted-sparkles-web-renderer','ytm-promoted-sparkles-web-renderer','ytm-promoted-sparkles-text-search-renderer','ytm-promoted-video-renderer','ytd-display-ad-renderer','ytd-banner-promo-renderer','ytd-statement-banner-renderer','ytm-statement-banner-renderer','ytd-in-feed-ad-layout-renderer','ytd-player-legacy-desktop-watch-ads-renderer','ytm-companion-ad-renderer','ytd-companion-slot-renderer','.ytp-ad-overlay-container','.ytp-ad-overlay-slot','.ytp-ad-image-overlay','.ytp-ad-text-overlay'];
var wrappers=['ytd-rich-item-renderer:has(ytd-ad-slot-renderer)','ytm-rich-item-renderer:has(ad-slot-renderer)','ytd-rich-section-renderer:has(ytd-statement-banner-renderer)'];
var css=hidden.join(',')+'{display:none!important}';
for(var w=0;w<wrappers.length;w++){css+=wrappers[w]+'{display:none!important}';}
css+='.html5-video-player.ad-showing video,.html5-video-player.ad-interrupting video{opacity:0!important}';
function addStyle(){
var host=document.head||document.documentElement;
if(!host){document.addEventListener('DOMContentLoaded',addStyle);return;}
var st=document.createElement('style');
st.textContent=css;
host.appendChild(st);
}
addStyle();
var skip='.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-container button,.ytp-ad-skip-button-slot button';
var saved=null,watched=null,observer=null;
function tick(){
var p=document.querySelector('.html5-video-player');
if(!p)return;
if(p!==watched){
if(observer){observer.disconnect();}
watched=p;
observer=new MutationObserver(tick);
observer.observe(p,{attributes:true,attributeFilter:['class']});
}
var v=p.querySelector('video');
if(!v)return;
if(p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting')){
if(!saved){saved={m:v.muted,r:v.playbackRate};}
v.muted=true;
try{v.playbackRate=16;}catch(e){}
try{if(isFinite(v.duration)&&v.duration>0&&v.currentTime<v.duration-0.3){v.currentTime=v.duration-0.1;}}catch(e){}
var buttons=document.querySelectorAll(skip);
for(var i=0;i<buttons.length;i++){try{buttons[i].click();}catch(e){}}
}else if(saved){
try{v.playbackRate=saved.r;}catch(e){}
v.muted=saved.m;
saved=null;
}
var close=document.querySelector('.ytp-ad-overlay-close-button');
if(close){close.click();}
}
setInterval(tick,250);
})();"""
}
