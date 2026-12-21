/**
 * Scripts the browser runs inside a tab's page (through DevTools `Runtime.evaluate`).
 * Each builder returns an expression that evaluates to a JSON-able value.
 */

const lit = (value: unknown): string => JSON.stringify(value);

export interface FindResult {
  found: boolean;
  total: number;
  index: number;
}

/** Selects the next/previous match of `query` (window.find) and counts all matches. */
export function findScript(query: string, backwards: boolean, count: boolean): string {
  return `(function (q, back, withCount) {
    if (!q) { try { getSelection().removeAllRanges(); } catch (e) {} return { found: false, total: 0, index: 0 }; }
    var found = false;
    try { found = window.find(q, false, back, true, false, false, false); } catch (e) {}
    var total = 0, index = 0;
    if (withCount) {
      var text = (document.body && document.body.innerText || "").toLowerCase();
      var needle = q.toLowerCase();
      var at = 0;
      while ((at = text.indexOf(needle, at)) !== -1) { total++; at += needle.length; }
      var sel = getSelection();
      if (found && sel && sel.rangeCount) {
        try {
          var r = document.createRange();
          r.setStart(document.body, 0);
          var m = sel.getRangeAt(0);
          r.setEnd(m.startContainer, m.startOffset);
          var before = r.toString().toLowerCase(), n = 0, p = 0;
          while ((p = before.indexOf(needle, p)) !== -1) { n++; p += needle.length; }
          index = Math.min(total, n + 1);
        } catch (e) { index = 1; }
      }
    }
    return { found: found, total: total, index: index };
  })(${lit(query)}, ${lit(backwards)}, ${lit(count)})`;
}

/** Drops the match selection when the find bar closes. */
export const clearFindScript = `(function(){ try { getSelection().removeAllRanges(); } catch (e) {} return true; })()`;

export interface PageInfo {
  title: string;
  url: string;
}

/**
 * Replaces the page with a clean, readable copy of its main article.
 * Returns `{ ok: false }` when the page has no article-like text.
 */
export const readerScript = `(function () {
  var best = null, bestScore = 0;
  var candidates = document.querySelectorAll("article, main, [role=main], .post, .entry-content, .article-body, #content, .content, body");
  Array.prototype.forEach.call(candidates, function (el) {
    var score = 0;
    Array.prototype.forEach.call(el.querySelectorAll("p"), function (p) { score += (p.innerText || "").length; });
    if (score > bestScore) { bestScore = score; best = el; }
  });
  if (!best || bestScore < 400) return { ok: false };
  var headline = document.querySelector("h1");
  var title = (headline && headline.innerText.trim()) || document.title || location.hostname;
  var clone = best.cloneNode(true);
  Array.prototype.forEach.call(clone.querySelectorAll(
    "script, style, nav, aside, footer, form, iframe, noscript, button, svg, canvas, video, audio, [aria-hidden=true], [class*=share], [class*=comment], [id*=comment], [class*=advert], [class*=promo], [class*=related], [class*=newsletter]"
  ), function (n) { n.remove(); });
  var h1 = clone.querySelector("h1");
  if (h1 && h1.innerText.trim() === title) h1.remove();
  Array.prototype.forEach.call(clone.querySelectorAll("img"), function (img) {
    var lazy = img.getAttribute("data-src") || img.getAttribute("data-original");
    if (lazy) img.setAttribute("src", lazy);
  });
  Array.prototype.forEach.call(clone.querySelectorAll("*"), function (n) {
    Array.prototype.forEach.call(Array.prototype.slice.call(n.attributes), function (a) {
      if (["href", "src", "alt", "colspan", "rowspan"].indexOf(a.name) === -1) n.removeAttribute(a.name);
    });
  });
  var site = location.hostname.replace(/^www\\./, "");
  var css = "html{background:#f4f1ea;color:#1c1b19}" +
    "body{max-width:42rem;margin:0 auto;padding:3.5rem 1.5rem 6rem;font:1.18rem/1.75 Georgia,'Iowan Old Style',serif;-webkit-font-smoothing:antialiased}" +
    ".vg-site{font:600 .72rem/1 'Segoe UI',system-ui,sans-serif;letter-spacing:.14em;text-transform:uppercase;color:#7a746a;margin:0 0 1.2rem}" +
    "h1.vg-title{font:700 2.3rem/1.15 'Segoe UI Variable Display','Segoe UI',system-ui,sans-serif;letter-spacing:-.02em;margin:0 0 2rem}" +
    "h2,h3,h4{font-family:'Segoe UI',system-ui,sans-serif;line-height:1.25;margin:2.2rem 0 .8rem}" +
    "p{margin:0 0 1.25rem}img{max-width:100%;height:auto;display:block;margin:1.8rem auto}" +
    "a{color:inherit;text-decoration-thickness:1px;text-underline-offset:3px}" +
    "blockquote{margin:1.6rem 0;padding-left:1.2rem;border-left:3px solid #c9c2b4;color:#4a463f}" +
    "pre,code{font:.92rem Consolas,monospace;background:#e9e4d9}pre{padding:1rem;overflow:auto}" +
    "table{border-collapse:collapse;max-width:100%}td,th{border:1px solid #cfc8ba;padding:.4rem .6rem}" +
    "@media (prefers-color-scheme:dark){html{background:#131211;color:#e9e6df}.vg-site{color:#8d877c}blockquote{border-color:#4a463f;color:#bdb7aa}pre,code{background:#1d1b19}td,th{border-color:#3a3732}}";
  document.head.innerHTML = '<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">';
  var style = document.createElement("style");
  style.textContent = css;
  document.head.appendChild(style);
  document.title = title;
  document.body.removeAttribute("style");
  document.body.className = "";
  document.body.innerHTML = '<p class="vg-site"></p><h1 class="vg-title"></h1>';
  document.body.querySelector(".vg-site").textContent = site;
  document.body.querySelector(".vg-title").textContent = title;
  document.body.appendChild(clone);
  window.scrollTo(0, 0);
  return { ok: true, title: title };
})()`;

export interface PageMedia {
  url: string;
  kind: "image" | "video";
  width: number;
  height: number;
}

/** Every real image and video on the page (largest candidate each), deduplicated. */
export const mediaScanScript = `(function () {
  var seen = {}, out = [];
  function abs(u) { try { return new URL(u, location.href).href; } catch (e) { return ""; } }
  function add(u, kind, w, h) {
    var url = abs(u);
    if (!url || !/^https?:/i.test(url) || seen[url]) return;
    seen[url] = 1;
    out.push({ url: url, kind: kind, width: w || 0, height: h || 0 });
  }
  function biggest(srcset) {
    var best = "", bw = -1;
    String(srcset || "").split(",").forEach(function (part) {
      var bits = part.trim().split(/\\s+/);
      if (!bits[0]) return;
      var w = parseFloat(bits[1]) || 1;
      if (w > bw) { bw = w; best = bits[0]; }
    });
    return best;
  }
  Array.prototype.forEach.call(document.images, function (img) {
    var w = img.naturalWidth || img.width, h = img.naturalHeight || img.height;
    if (w && h && (w < 160 || h < 160)) return;
    var src = biggest(img.srcset) || img.getAttribute("data-src") || img.currentSrc || img.src;
    if (img.parentElement && img.parentElement.tagName === "PICTURE") {
      var pic = biggest(Array.prototype.map.call(img.parentElement.querySelectorAll("source"), function (s) { return s.srcset; }).join(","));
      if (pic) src = pic;
    }
    add(src, "image", w, h);
  });
  Array.prototype.forEach.call(document.querySelectorAll("video"), function (v) {
    var src = v.currentSrc || v.src;
    if (!src) { var s = v.querySelector("source[src]"); src = s && s.src; }
    if (src && src.indexOf("blob:") !== 0) add(src, "video", v.videoWidth, v.videoHeight);
  });
  Array.prototype.forEach.call(document.querySelectorAll("a[href]"), function (a) {
    var href = a.href || "";
    if (/\\.(jpe?g|png|webp|gif|avif)(\\?|#|$)/i.test(href)) add(href, "image", 0, 0);
    else if (/\\.(mp4|webm|mkv|mov|m4v)(\\?|#|$)/i.test(href)) add(href, "video", 0, 0);
  });
  var og = document.querySelector("meta[property='og:image']");
  if (og && og.content && out.length === 0) add(og.content, "image", 0, 0);
  return out.slice(0, 400);
})()`;

/** A real desktop and a phone user agent for the per-tab "request desktop site" switch. */
export const DESKTOP_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0";
export const MOBILE_UA =
  "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
