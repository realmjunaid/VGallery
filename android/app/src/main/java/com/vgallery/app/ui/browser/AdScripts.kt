package com.vgallery.app.ui.browser

import android.webkit.JavascriptInterface

/** Lets the page script ask whether blocking is on for its host (the toggle and exceptions). */
class AdBridge(private val active: (String) -> Boolean) {
    @JavascriptInterface
    fun isOn(host: String?): Boolean = active(host.orEmpty())

    /** The filter lists' ad-box hiding rules for [host]. */
    @JavascriptInterface
    fun css(host: String?): String {
        FilterLists.awaitLoaded()
        return FilterLists.engine?.css(host.orEmpty()).orEmpty()
    }

    companion object {
        const val NAME = "__vgAds"
    }
}

/**
 * The part of ad blocking that request blocking cannot do: ads served by the page's own servers
 * (YouTube, Facebook) and the empty boxes left behind. Runs at document start in every frame.
 * Best effort: these sites change their markup, so a new ad format can slip through.
 */
object AdScripts {
    val PAGE = """
    (function () {
      if (window.__vgAdsRan) return;
      window.__vgAdsRan = true;
      var host = location.hostname;
      try { if (window.__vgAds && !window.__vgAds.isOn(host)) return; } catch (e) {}
      var on = function (domain) { return host === domain || host.endsWith('.' + domain); };
      var youtube = on('youtube.com') || on('youtube-nocookie.com');
      var facebook = on('facebook.com');

      var hide = [
        '.adsbygoogle', '[id^="google_ads_"]', '[id^="div-gpt-ad"]', '[data-ad-slot]',
        'iframe[src*="doubleclick.net"]', 'iframe[src*="googlesyndication.com"]',
        '[id^="taboola-"]', '.OUTBRAIN'
      ];
      if (youtube) hide = hide.concat([
        'ytm-promoted-video-renderer', 'ytm-promoted-sparkles-web-renderer',
        'ytm-companion-ad-renderer', 'ytm-ad-slot-renderer', 'ytd-ad-slot-renderer',
        'ytd-in-feed-ad-layout-renderer', '#masthead-ad', '.ytp-ad-overlay-container',
        'ytm-rich-item-renderer:has(ytm-ad-slot-renderer)',
        'ytd-rich-item-renderer:has(ytd-ad-slot-renderer)'
      ]);
      var addStyle = function () {
        var root = document.head || document.documentElement;
        if (!root) return setTimeout(addStyle, 50);
        // Only into web pages: in an XML document the rules would show up as text.
        if (document.documentElement && !(document.documentElement instanceof HTMLElement)) return;
        var style = document.createElement('style');
        // One rule each, so a selector the engine does not know drops only itself.
        style.textContent = hide.map(function (s) { return s + '{display:none!important}'; }).join('');
        root.appendChild(style);
        // The filter lists' own rules: thousands of selectors, so the page itself only.
        try {
          if (window === window.top && window.__vgAds) {
            var listed = document.createElement('style');
            listed.textContent = window.__vgAds.css(host);
            root.appendChild(listed);
          }
        } catch (e) {}
      };
      addStyle();

      // A see-through link laid over the page: a tap anywhere would open its ad.
      window.addEventListener('click', function (event) {
        var link = event.target && event.target.closest && event.target.closest('a[href]');
        if (!link || link.hostname === host || !/^http/.test(link.protocol)) return;
        var box = link.getBoundingClientRect();
        if (box.width * box.height < innerWidth * innerHeight * 0.6) return;
        if ((link.innerText || '').trim() || link.querySelector('img,video,svg,picture,canvas')) return;
        if (getComputedStyle(link).backgroundImage !== 'none') return;
        event.preventDefault();
        event.stopImmediatePropagation();
        link.remove();
      }, true);

      if (youtube) {
        // Take the ads out of the player's data before the player reads it.
        var strip = function (data) {
          if (!data || typeof data !== 'object') return data;
          [data, data.playerResponse].forEach(function (o) {
            if (!o) return;
            delete o.adPlacements; delete o.adSlots; delete o.playerAds; delete o.adBreakHeartbeatParams;
          });
          return data;
        };
        var parse = JSON.parse;
        JSON.parse = function () { return strip(parse.apply(this, arguments)); };
        if (window.Response) {
          var json = Response.prototype.json;
          Response.prototype.json = function () { return json.apply(this, arguments).then(strip); };
        }
        var initial = strip(window.ytInitialPlayerResponse);
        try {
          Object.defineProperty(window, 'ytInitialPlayerResponse', {
            configurable: true,
            get: function () { return initial; },
            set: function (value) { initial = strip(value); }
          });
        } catch (e) {}
        // An ad that gets through anyway: mute it, jump to its end, press Skip.
        var muted = false;
        setInterval(function () {
          var video = document.querySelector('video');
          var showing = document.querySelector('.ad-showing');
          if (showing && video) {
            if (!video.muted) { video.muted = true; muted = true; }
            if (isFinite(video.duration) && video.duration > 0) video.currentTime = video.duration;
          } else if (muted && video) {
            video.muted = false;
            muted = false;
          }
          var skip = document.querySelector(
            '.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern');
          if (skip) skip.click();
        }, 300);
      }

      if (facebook) {
        var labels = ['Sponsored', 'স্পনসরড', 'স্পন্সরড'];
        setInterval(function () {
          document.querySelectorAll('span, a').forEach(function (el) {
            if (el.children.length || labels.indexOf((el.textContent || '').trim()) < 0) return;
            var post = el.closest('[data-tracking-duration-id], article, [role="article"]');
            if (post) post.style.setProperty('display', 'none', 'important');
          });
        }, 1000);
      }
    })();
    """.trimIndent()
}
