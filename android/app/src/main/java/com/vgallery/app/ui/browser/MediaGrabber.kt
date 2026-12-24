package com.vgallery.app.ui.browser

import android.net.Uri
import android.webkit.WebView
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * One media / MEGA item from the page.
 * [qualityScore] higher = closer to original/raw (progressive file, full-res image).
 */
data class GrabbedMedia(
    val url: String,
    val kind: Kind,
    val title: String,
    val bytesHint: Long = -1L,
    /** 0–100; 100 = original/raw progressive file. */
    val qualityScore: Int = 50,
    val qualityLabel: String = "Original",
) {
    enum class Kind { VIDEO, AUDIO, IMAGE, MEGA_FILE, MEGA_FOLDER, FILE }

    val id: String get() = url
}

/**
 * 1DM-style grabber: DOM scan + network sniff.
 * Always prefers the highest-quality / original URL the page exposes.
 * Downloads themselves stay bit-exact (engine never recompresses).
 */
object MediaGrabber {

    private val sniffed = ConcurrentHashMap<String, ConcurrentHashMap<String, GrabbedMedia>>()

    fun clearSniffed(tabId: String) {
        sniffed.remove(tabId)
    }

    fun sniffedFor(tabId: String): List<GrabbedMedia> =
        sniffed[tabId]?.values?.toList().orEmpty()

    fun sniffedCount(tabId: String): Int = sniffed[tabId]?.size ?: 0

    fun sniffNetwork(tabId: String, url: String?, mimeType: String? = null): GrabbedMedia? {
        if (tabId.isBlank() || url.isNullOrBlank()) return null
        // Only MEGA links are kept ([isGrabbable]). Every request of a page comes through here,
        // so the rest leave before the patterns below.
        if (!url.contains("mega.", ignoreCase = true)) return null
        if (url.startsWith("blob:", true) || url.startsWith("data:", true) ||
            url.startsWith("javascript:", true)
        ) {
            return null
        }
        val upgraded = upgradeToOriginalUrl(url)
        val kind = kindFromUrl(upgraded) ?: kindFromMime(mimeType) ?: return null
        if (!isGrabbable(kind)) return null
        // Skip adaptive stream playlists when we want raw progressive files —
        // still record but with low score so originals win in merge.
        val (score, label) = qualityFor(upgraded, kind)
        val item = GrabbedMedia(
            url = upgraded,
            kind = kind,
            title = labelFromUrl(upgraded),
            bytesHint = -1L,
            qualityScore = score,
            qualityLabel = label,
        )
        val bag = sniffed.getOrPut(tabId) { ConcurrentHashMap() }
        val prev = bag[item.id]
        if (prev == null || item.qualityScore > prev.qualityScore) {
            bag[item.id] = item
        }
        return item
    }

    /** The download button takes MEGA links only; social videos go through [SocialDownloadSheet]. */
    fun isGrabbable(kind: GrabbedMedia.Kind): Boolean =
        kind == GrabbedMedia.Kind.MEGA_FILE || kind == GrabbedMedia.Kind.MEGA_FOLDER

    fun kindFromUrl(url: String): GrabbedMedia.Kind? {
        val u = url.trim()
        if (Regex("""mega\.(?:nz|co\.nz)/folder/""", RegexOption.IGNORE_CASE).containsMatchIn(u) ||
            Regex("""mega\.(?:nz|co\.nz)/#F!""", RegexOption.IGNORE_CASE).containsMatchIn(u)
        ) {
            return GrabbedMedia.Kind.MEGA_FOLDER
        }
        if (Regex("""mega\.(?:nz|co\.nz)/(?:file/|#!)""", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
            return GrabbedMedia.Kind.MEGA_FILE
        }
        val p = u.substringBefore('?').lowercase()
        return when {
            Regex("""\.(mp4|webm|mkv|mov|m4v|avi|ts|m3u8|mpeg|mpg|flv)$""").containsMatchIn(p) ->
                GrabbedMedia.Kind.VIDEO
            Regex("""\.(mp3|m4a|aac|wav|flac|ogg|opus|wma|aiff)$""").containsMatchIn(p) ->
                GrabbedMedia.Kind.AUDIO
            Regex("""\.(jpe?g|png|gif|webp|bmp|avif|heic|tif{1,2})$""").containsMatchIn(p) ->
                GrabbedMedia.Kind.IMAGE
            Regex("""\.(zip|rar|7z|pdf|apk|exe|dmg|iso|tar|gz|xz)$""").containsMatchIn(p) ->
                GrabbedMedia.Kind.FILE
            else -> null
        }
    }

    fun kindFromMime(mime: String?): GrabbedMedia.Kind? {
        val m = mime?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (m.isBlank()) return null
        return when {
            m.startsWith("video/") || m == "application/vnd.apple.mpegurl" ||
                m == "application/x-mpegurl" -> GrabbedMedia.Kind.VIDEO
            m.startsWith("audio/") -> GrabbedMedia.Kind.AUDIO
            m == "image/jpeg" || m == "image/png" || m == "image/webp" ||
                m == "image/gif" || m == "image/bmp" || m == "image/avif" ||
                m == "image/heic" || m == "image/tiff" -> GrabbedMedia.Kind.IMAGE
            m == "application/zip" || m == "application/pdf" ||
                m == "application/vnd.android.package-archive" ||
                m == "application/octet-stream" -> GrabbedMedia.Kind.FILE
            else -> null
        }
    }

    fun merge(dom: List<GrabbedMedia>, network: List<GrabbedMedia>): List<GrabbedMedia> {
        val kindRank = mapOf(
            GrabbedMedia.Kind.MEGA_FOLDER to 0,
            GrabbedMedia.Kind.MEGA_FILE to 1,
            GrabbedMedia.Kind.VIDEO to 2,
            GrabbedMedia.Kind.AUDIO to 3,
            GrabbedMedia.Kind.IMAGE to 4,
            GrabbedMedia.Kind.FILE to 5,
        )
        // Same basename / path stem → keep the higher-quality URL only.
        val byStem = LinkedHashMap<String, GrabbedMedia>()
        (network + dom).forEach { item ->
            val stem = qualityStem(item.url)
            val prev = byStem[stem]
            if (prev == null ||
                item.qualityScore > prev.qualityScore ||
                (item.qualityScore == prev.qualityScore && item.bytesHint > prev.bytesHint)
            ) {
                byStem[stem] = item
            }
        }
        return byStem.values
            .filter { isGrabbable(it.kind) }
            .sortedWith(
                compareBy<GrabbedMedia> { kindRank[it.kind] ?: 9 }
                    .thenByDescending { it.qualityScore }
                    .thenByDescending { it.bytesHint },
            )
            .take(120)
    }

    /** Collapse thumb vs full-size variants of the same asset. */
    fun qualityStem(url: String): String {
        val path = runCatching { Uri.parse(url).path.orEmpty() }.getOrDefault(url)
            .lowercase()
            .replace(Regex("""/(thumb|thumbs|thumbnail|small|medium|large|preview|resized|crop|square)s?/"""), "/")
            .replace(Regex("""[-_](\d+x\d+|w\d+|h\d+|thumb|small|medium|large|preview)(?=\.|$)"""), "")
        return path.ifBlank { url.substringBefore('?').lowercase() }
    }

    fun qualityFor(url: String, kind: GrabbedMedia.Kind): Pair<Int, String> {
        val lower = url.lowercase()
        val path = lower.substringBefore('?')
        when (kind) {
            GrabbedMedia.Kind.MEGA_FILE, GrabbedMedia.Kind.MEGA_FOLDER ->
                return 100 to "Original (MEGA)"
            GrabbedMedia.Kind.VIDEO -> {
                if (path.endsWith(".m3u8") || lower.contains("m3u8")) {
                    return 25 to "Stream (HLS)"
                }
                if (path.endsWith(".mpd")) return 25 to "Stream (DASH)"
                if (Regex("""\.(mkv|mov|avi|m4v)$""").containsMatchIn(path)) {
                    return 100 to "Original"
                }
                if (path.endsWith(".mp4") || path.endsWith(".webm")) {
                    val looksTranscoded = lower.contains("transcode") ||
                        lower.contains("/preview") ||
                        lower.contains("480p") ||
                        lower.contains("360p") ||
                        lower.contains("240p")
                    return if (looksTranscoded) 55 to "Compressed" else 95 to "Original"
                }
                return 70 to "Video"
            }
            GrabbedMedia.Kind.AUDIO -> {
                if (path.endsWith(".flac") || path.endsWith(".wav") || path.endsWith(".aiff")) {
                    return 100 to "Lossless"
                }
                if (path.endsWith(".m3u8")) return 25 to "Stream"
                return 90 to "Original"
            }
            GrabbedMedia.Kind.IMAGE -> {
                if (looksLikeThumbnail(lower)) return 35 to "Thumbnail"
                if (path.endsWith(".png") || path.endsWith(".tif") || path.endsWith(".tiff") ||
                    path.endsWith(".bmp") || path.endsWith(".heic")
                ) {
                    return 100 to "Original"
                }
                return 92 to "Original"
            }
            GrabbedMedia.Kind.FILE -> return 100 to "Original"
        }
    }

    fun looksLikeThumbnail(urlLower: String): Boolean {
        val q = urlLower.substringAfter('?', "")
        return urlLower.contains("/thumb") ||
            urlLower.contains("/thumbnail") ||
            urlLower.contains("/preview") ||
            urlLower.contains("_thumb") ||
            urlLower.contains("-thumb") ||
            urlLower.contains("/s/") ||
            Regex("""(?:^|[?&])(w|width|h|height|s|sz|size|resize|fit|crop)=\d{1,4}\b""")
                .containsMatchIn("?$q") &&
            !Regex("""(?:^|[?&])(w|width)=([2-9]\d{3}|\d{5,})\b""").containsMatchIn("?$q")
    }

    fun isJunkImage(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".svg") ||
            path.contains("/favicon") ||
            path.contains("/icon") ||
            path.contains("sprite") ||
            path.contains("1x1") ||
            path.contains("pixel")
    }

    /**
     * Rewrite common CDN/thumbnail URLs toward the full original when safe.
     * Never invents a new host — only strips resize params / thumb path segments.
     */
    fun upgradeToOriginalUrl(url: String): String {
        var u = url.trim()
        if (u.isBlank()) return u
        // Google user content: sNNN- → s0 (full)
        u = u.replace(Regex("""=s\d+(-[a-z]+)?(?=$|[/?#])""", RegexOption.IGNORE_CASE), "=s0")
        // WordPress / common: -NNNxNNN before extension
        u = u.replace(Regex("""-\d{2,4}x\d{2,4}(?=\.[a-z]{3,4}(?:$|\?))""", RegexOption.IGNORE_CASE), "")
        // Strip resize query knobs that force downscale (keep others).
        val uri = runCatching { Uri.parse(u) }.getOrNull() ?: return u
        if (uri.isHierarchical && !uri.query.isNullOrBlank()) {
            val dropKeys = setOf(
                "w", "h", "width", "height", "resize", "fit", "crop", "quality", "q",
                "auto", "format", "fm", "sharpen", "blur", "thumb", "thumbnail",
                "sz", "size", "maxwidth", "maxheight", "rs",
            )
            val keep = uri.queryParameterNames.filterNot { it.lowercase() in dropKeys }
            // If we only had resize params, rebuild without query → original asset path.
            if (keep.size < uri.queryParameterNames.size) {
                val b = uri.buildUpon().clearQuery()
                keep.forEach { key ->
                    uri.getQueryParameters(key).forEach { v -> b.appendQueryParameter(key, v) }
                }
                u = b.build().toString()
            }
        }
        // /thumb/ or /thumbs/ path → parent
        u = u.replace(Regex("""/(thumbs?|previews?|resized)/""", RegexOption.IGNORE_CASE), "/")
        return u
    }

    private const val SCAN_JS = """
(function(){
  var out = [];
  var seen = {};
  function kindFromUrl(u) {
    var p = (u||'').split('?')[0].toLowerCase();
    if (/mega\.nz\/folder\//i.test(u) || /mega\.co\.nz\/folder\//i.test(u) || /#F!/i.test(u)) return 'MEGA_FOLDER';
    if (/mega\.nz\/file\//i.test(u) || /mega\.co\.nz\/file\//i.test(u) || /mega\.nz\/#!/i.test(u)) return 'MEGA_FILE';
    if (/\.(mp4|webm|mkv|mov|m4v|avi|ts|m3u8|mpeg|mpg|flv)(\?|$)/i.test(p)) return 'VIDEO';
    if (/\.(mp3|m4a|aac|wav|flac|ogg|opus|wma|aiff)(\?|$)/i.test(p)) return 'AUDIO';
    if (/\.(jpe?g|png|gif|webp|bmp|avif|heic|tiff?)(\?|$)/i.test(p)) return 'IMAGE';
    if (/\.(zip|rar|7z|pdf|apk|exe|dmg|iso|tar|gz|xz)(\?|$)/i.test(p)) return 'FILE';
    return null;
  }
  function upgrade(u) {
    if (!u) return u;
    u = u.replace(/=s\d+(-[a-z]+)?(?=$|[\/?#])/ig, '=s0');
    u = u.replace(/-\d{2,4}x\d{2,4}(?=\.[a-z]{3,4}(?:$|\?))/ig, '');
    u = u.replace(/\/(thumbs?|previews?|resized)\//ig, '/');
    try {
      var a = document.createElement('a');
      a.href = u;
      if (a.search) {
        var drop = {w:1,h:1,width:1,height:1,resize:1,fit:1,crop:1,quality:1,q:1,auto:1,format:1,fm:1,sharpen:1,blur:1,thumb:1,thumbnail:1,sz:1,size:1,maxwidth:1,maxheight:1,rs:1};
        var parts = a.search.slice(1).split('&').filter(function(p){
          var k = decodeURIComponent((p.split('=')[0]||'')).toLowerCase();
          return k && !drop[k];
        });
        a.search = parts.length ? ('?' + parts.join('&')) : '';
        u = a.href;
      }
    } catch(e) {}
    return u;
  }
  function scoreOf(u, k) {
    var p = (u||'').split('?')[0].toLowerCase();
    var q = (u||'').toLowerCase();
    if (k==='MEGA_FILE'||k==='MEGA_FOLDER') return [100,'Original (MEGA)'];
    if (k==='VIDEO') {
      if (/\.m3u8(\?|$)/i.test(p) || /m3u8/i.test(q)) return [25,'Stream (HLS)'];
      if (/\.mpd(\?|$)/i.test(p)) return [25,'Stream (DASH)'];
      if (/\.(mkv|mov|avi|m4v)(\?|$)/i.test(p)) return [100,'Original'];
      if (/\.(mp4|webm)(\?|$)/i.test(p)) {
        if (/transcode|preview|480p|360p|240p/i.test(q)) return [55,'Compressed'];
        return [95,'Original'];
      }
      return [70,'Video'];
    }
    if (k==='AUDIO') {
      if (/\.(flac|wav|aiff)(\?|$)/i.test(p)) return [100,'Lossless'];
      if (/\.m3u8(\?|$)/i.test(p)) return [25,'Stream'];
      return [90,'Original'];
    }
    if (k==='IMAGE') {
      if (/\/thumb|\/thumbnail|\/preview|_thumb|-thumb|\/s\//i.test(q)) return [35,'Thumbnail'];
      if (/\.(png|tiff?|bmp|heic)(\?|$)/i.test(p)) return [100,'Original'];
      return [92,'Original'];
    }
    return [100,'Original'];
  }
  function add(url, kind, title, bytes, scoreBonus) {
    if (!url || typeof url !== 'string') return;
    url = upgrade(url.trim());
    if (!url || url.indexOf('blob:')===0 || url.indexOf('data:')===0 || url.indexOf('javascript:')===0) return;
    try {
      if (url.indexOf('//')===0) url = location.protocol + url;
      else if (url.indexOf('/')===0) url = location.origin + url;
      else if (!/^https?:/i.test(url) && url.indexOf('mega:')!==0) {
        url = new URL(url, location.href).href;
      }
    } catch(e) { return; }
    var k = kind || kindFromUrl(url);
    if (!k) return;
    if (k==='IMAGE' && (/favicon|\/icon|sprite|1x1|pixel|\.svg(\?|$)/i.test(url))) return;
    var sc = scoreOf(url, k);
    var score = sc[0] + (scoreBonus||0);
    if (score > 100) score = 100;
    var key = url.split('#')[0];
    var name = (title||'').trim();
    if (!name) {
      try { name = decodeURIComponent(url.split('/').pop().split('?')[0]); } catch(e) { name = url; }
    }
    if (!name) name = k;
    var prev = seen[key];
    if (prev && prev.score >= score) return;
    var row = { url: url, kind: k, title: name.slice(0,120), bytes: bytes|| -1, score: score, quality: sc[1] };
    seen[key] = row;
    if (!prev) out.push(row);
    else {
      for (var i=0;i<out.length;i++) if (out[i].url.split('#')[0]===key) { out[i]=row; break; }
    }
  }
  function pickSrcset(el) {
    var ss = el.getAttribute('srcset') || el.getAttribute('data-srcset');
    if (!ss) return null;
    var best = null, bestW = 0;
    ss.split(',').forEach(function(part){
      var bits = part.trim().split(/\s+/);
      var u = bits[0];
      var w = 0;
      if (bits[1] && /w$/i.test(bits[1])) w = parseInt(bits[1],10)||0;
      else if (bits[1] && /x$/i.test(bits[1])) w = (parseFloat(bits[1])||1)*4000;
      if (u && w >= bestW) { bestW = w; best = u; }
    });
    return best ? { url: best, w: bestW } : null;
  }
  function imgOriginal(img) {
    var attrs = ['data-original','data-full','data-full-url','data-zoom-src','data-lazy-src','data-src','data-large_image','data-large-file','data-orig-file','data-url'];
    for (var i=0;i<attrs.length;i++) {
      var v = img.getAttribute(attrs[i]);
      if (v && !/^data:/i.test(v)) return v;
    }
    var ss = pickSrcset(img);
    if (ss) return ss.url;
    return img.currentSrc || img.src;
  }
  // Prefer progressive <source> with highest declared size / non-HLS.
  document.querySelectorAll('video').forEach(function(v){
    var sources = Array.prototype.slice.call(v.querySelectorAll('source'));
    sources.sort(function(a,b){
      var ra = /\.m3u8/i.test(a.src||'') ? 0 : 1;
      var rb = /\.m3u8/i.test(b.src||'') ? 0 : 1;
      if (ra!==rb) return rb-ra;
      var sa = parseInt(a.getAttribute('data-bandwidth')||a.getAttribute('size')||'0',10);
      var sb = parseInt(b.getAttribute('data-bandwidth')||b.getAttribute('size')||'0',10);
      return sb-sa;
    });
    sources.forEach(function(s, idx){
      add(s.src, 'VIDEO', s.getAttribute('type')||'video', -1, idx===0 ? 5 : 0);
    });
    add(v.currentSrc || v.src, 'VIDEO', v.getAttribute('title')||document.title, -1, 0);
  });
  document.querySelectorAll('audio').forEach(function(a){
    a.querySelectorAll('source').forEach(function(s){ add(s.src, 'AUDIO', 'audio', -1, 0); });
    add(a.currentSrc || a.src, 'AUDIO', a.getAttribute('title')||'audio', -1, 0);
  });
  document.querySelectorAll('img').forEach(function(img){
    var u = imgOriginal(img);
    var bonus = 0;
    try {
      var nw = img.naturalWidth||0, nh = img.naturalHeight||0;
      if (nw*nh >= 1920*1080) bonus = 8;
      else if (nw*nh >= 1280*720) bonus = 4;
    } catch(e) {}
    add(u, 'IMAGE', img.alt || img.title || 'image', -1, bonus);
  });
  document.querySelectorAll('picture source').forEach(function(s){
    var ss = pickSrcset(s);
    add((ss && ss.url) || s.srcset || s.src, 'IMAGE', 'picture', -1, 6);
  });
  document.querySelectorAll('meta[property="og:image"], meta[property="og:image:secure_url"], meta[name="twitter:image"], meta[property="og:video"], meta[property="og:video:url"], meta[property="og:video:secure_url"]').forEach(function(el){
    var u = el.content || el.getAttribute('content');
    var k = /video/i.test(el.getAttribute('property')||'') ? 'VIDEO' : 'IMAGE';
    add(u, k, el.getAttribute('property')||'og', -1, 10);
  });
  document.querySelectorAll('a[href]').forEach(function(a){
    var h = a.href;
    var k = kindFromUrl(h);
    if (k) add(h, k, a.textContent || a.title || '', -1, 0);
  });
  // Open Graph / JSON-LD contentUrl
  document.querySelectorAll('script[type="application/ld+json"]').forEach(function(s){
    try {
      var j = JSON.parse(s.textContent||'null');
      var list = Array.isArray(j) ? j : [j];
      list.forEach(function(o){
        if (!o) return;
        ['contentUrl','url','thumbnailUrl','image'].forEach(function(key){
          var v = o[key];
          if (typeof v === 'string') add(v, null, key, -1, 8);
          else if (v && typeof v === 'object' && typeof v.url === 'string') add(v.url, null, key, -1, 8);
        });
      });
    } catch(e) {}
  });
  add(location.href, null, document.title || location.hostname, -1, 0);
  out.sort(function(a,b){
    var rank = {MEGA_FOLDER:0,MEGA_FILE:1,VIDEO:2,AUDIO:3,IMAGE:4,FILE:5};
    var dr = (rank[a.kind]||9)-(rank[b.kind]||9);
    if (dr) return dr;
    return (b.score||0)-(a.score||0);
  });
  return JSON.stringify(out.slice(0, 100));
})();
"""

    fun scan(webView: WebView, onResult: (List<GrabbedMedia>) -> Unit) {
        webView.evaluateJavascript(SCAN_JS) { raw ->
            onResult(parse(raw))
        }
    }

    fun parse(raw: String?): List<GrabbedMedia> {
        if (raw.isNullOrBlank() || raw == "null") return emptyList()
        val json = raw.trim()
            .removeSurrounding("\"")
            .replace("\\\"", "\"")
            .replace("\\n", "")
            .replace("\\\\", "\\")
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = upgradeToOriginalUrl(o.optString("url").trim())
                    if (url.isBlank()) continue
                    val kind = runCatching {
                        GrabbedMedia.Kind.valueOf(o.optString("kind", "FILE"))
                    }.getOrDefault(GrabbedMedia.Kind.FILE)
                    val (fallbackScore, fallbackLabel) = qualityFor(url, kind)
                    add(
                        GrabbedMedia(
                            url = url,
                            kind = kind,
                            title = o.optString("title").ifBlank { labelFromUrl(url) },
                            bytesHint = o.optLong("bytes", -1L),
                            qualityScore = o.optInt("score", fallbackScore).coerceIn(0, 100),
                            qualityLabel = o.optString("quality").ifBlank { fallbackLabel },
                        ),
                    )
                }
            }.distinctBy { it.url }
        }.getOrElse { emptyList() }
    }

    fun labelFromUrl(url: String): String =
        runCatching {
            Uri.parse(url).lastPathSegment?.substringBefore('?')?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: url

    fun kindLabel(kind: GrabbedMedia.Kind): String = when (kind) {
        GrabbedMedia.Kind.VIDEO -> "Video"
        GrabbedMedia.Kind.AUDIO -> "Audio"
        GrabbedMedia.Kind.IMAGE -> "Photo"
        GrabbedMedia.Kind.MEGA_FILE -> "MEGA file"
        GrabbedMedia.Kind.MEGA_FOLDER -> "MEGA folder"
        GrabbedMedia.Kind.FILE -> "File"
    }
}
