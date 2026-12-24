package com.vgallery.app.ui.browser

import android.webkit.WebView
import com.vgallery.app.data.download.SocialVideo
import com.vgallery.app.data.download.parseYouTubePage
import com.vgallery.app.data.download.youTubeVideoId
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * What the YouTube player open in [webView] already knows about the video at [url]: its title,
 * qualities and sizes. Null when the page does not say. Call on the main thread.
 */
suspend fun readYouTubePage(webView: WebView?, url: String): SocialVideo? {
    val id = youTubeVideoId(url) ?: return null
    // Only ask YouTube's own page; the tab may have moved on since the button was pressed.
    if (webView == null || youTubeVideoId(webView.url.orEmpty()) != id) return null
    val raw = withTimeoutOrNull(PAGE_WAIT_MS) {
        suspendCancellableCoroutine { answer ->
            webView.evaluateJavascript(PLAYER_JS.replace("VIDEO_ID", id)) { if (answer.isActive) answer.resume(it) }
        }
    }
    return parseYouTubePage(raw, id)
}

private const val PAGE_WAIT_MS = 3_000L

/** The player's answer is asked first: in-page navigation leaves the initial one behind. */
private const val PLAYER_JS = """
(function () {
  var found = [];
  function add(get) {
    try { var r = get(); if (typeof r === 'string') r = JSON.parse(r); if (r) found.push(r); } catch (e) {}
  }
  document.querySelectorAll('#movie_player, #shorts-player, .html5-video-player').forEach(function (p) {
    add(function () { return p.getPlayerResponse(); });
  });
  add(function () { return window.ytInitialPlayerResponse; });
  for (var i = 0; i < found.length; i++) {
    try {
      var d = found[i].videoDetails, f = found[i].streamingData.adaptiveFormats;
      if (d.videoId !== 'VIDEO_ID' || !f.length) continue;
      return {
        id: d.videoId, title: d.title, author: d.author, seconds: d.lengthSeconds,
        formats: f.slice(0, 300).map(function (x) {
          var t = x.audioTrack || {};
          return {
            mime: x.mimeType, width: x.width, height: x.height, fps: x.fps,
            bitrate: x.averageBitrate || x.bitrate, size: x.contentLength,
            audioQuality: x.audioQuality, channels: x.audioChannels, drc: !!x.isDrc,
            track: t.displayName, mainTrack: !!t.audioIsDefault
          };
        })
      };
    } catch (e) {}
  }
  return null;
})()
"""
