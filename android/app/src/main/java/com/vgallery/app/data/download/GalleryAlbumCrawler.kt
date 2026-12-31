package com.vgallery.app.data.download

import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext

/**
 * Crawls multi-file gallery / creator posts:
 * - e-hentai / exhentai (`/g/.../`) — paginated viewer pages
 * - pawchive.pw Fanbox (and similar) posts — `.post__files` original CDN links
 *
 * Always prefers original/raw URLs (never thumbnails). Saved under
 * Downloads/VGallery/<post title>/.
 */
object GalleryAlbumCrawler {

    data class AlbumFile(
        val index: Int,
        val pageUrl: String,
        /** Direct original/raw media URL (image, gif, or video). */
        val mediaUrl: String,
        val fileName: String,
        val mimeType: String,
    )

    data class Album(
        /** Sanitized post/gallery title — used as the device folder name. */
        val title: String,
        val galleryUrl: String,
        val files: List<AlbumFile>,
    )

    private enum class Site { EHENTAI, PAWCHIVE }

    private val EHENTAI_RE = Regex(
        """https?://(?:e-hentai\.org|exhentai\.org)/g/(\d+)/([0-9a-fA-F]+)/?""",
        RegexOption.IGNORE_CASE,
    )
    /** e.g. https://pawchive.pw/fanbox/user/17721277/post/13088743 */
    private val PAWCHIVE_RE = Regex(
        """https?://(?:www\.)?pawchive\.pw/([a-z0-9_-]+)/user/(\d+)/post/(\d+)/?""",
        RegexOption.IGNORE_CASE,
    )

    fun isGalleryAlbumUrl(url: String): Boolean {
        val u = url.trim()
        return EHENTAI_RE.containsMatchIn(u) || PAWCHIVE_RE.containsMatchIn(u)
    }

    fun isSupportedHost(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull().orEmpty()
        return host == "e-hentai.org" || host == "exhentai.org" ||
            host == "pawchive.pw" || host.endsWith(".pawchive.pw") ||
            isGalleryAlbumUrl(url)
    }

    /** Merge CookieManager cookies across page + CDN hosts. */
    fun mergeCookiesFor(vararg urls: String): String? {
        val map = LinkedHashMap<String, String>()
        val cm = CookieManager.getInstance()
        for (u in urls) {
            if (u.isBlank()) continue
            val raw = runCatching { cm.getCookie(u) }.getOrNull() ?: continue
            raw.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { part ->
                val name = part.substringBefore('=').trim()
                val value = part.substringAfter('=').trim()
                if (name.isNotEmpty()) map[name] = value
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
            .takeIf { it.isNotBlank() }
    }

    private val ARCHIVE_EXT_RE = Regex(
        """\.(zip|rar|7z|tar|gz|bz2|xz|cbz|cbr)(?:$|\?|#)""",
        RegexOption.IGNORE_CASE,
    )

    /** Zip / rar / archiver.php — never grabbed or queued. */
    fun isArchiveUrlOrName(urlOrName: String): Boolean {
        val s = urlOrName.lowercase()
        if (s.contains("archiver.php") || s.contains("/archiver?")) return true
        if (ARCHIVE_EXT_RE.containsMatchIn(s)) return true
        val f = runCatching { Uri.parse(urlOrName).getQueryParameter("f") }.getOrNull().orEmpty()
        return f.isNotBlank() && ARCHIVE_EXT_RE.containsMatchIn(f)
    }

    /**
     * Collect original/raw media URLs for the post. Folder name = post title.
     *
     * [onMeta] fires once the folder title is known.
     * [onFile] fires for each media file as soon as it is resolved so downloads can start
     * while the rest of the album is still being grabbed. Zip/rar are never emitted.
     */
    suspend fun crawl(
        galleryUrl: String,
        cookies: String? = null,
        userAgent: String? = null,
        onProgress: (phase: String, done: Int, total: Int) -> Unit = { _, _, _ -> },
        onMeta: (title: String, galleryUrl: String) -> Unit = { _, _ -> },
        onFile: (AlbumFile) -> Unit = {},
    ): Album = withContext(Dispatchers.IO) {
        when (detectSite(galleryUrl)) {
            Site.PAWCHIVE -> crawlPawchive(
                galleryUrl, cookies, userAgent, onProgress, onMeta, onFile,
            )
            Site.EHENTAI -> crawlEhentai(
                galleryUrl, cookies, userAgent, onProgress, onMeta, onFile,
            )
            null -> throw IOException("Not a supported gallery album link")
        }
    }

    private fun detectSite(url: String): Site? = when {
        PAWCHIVE_RE.containsMatchIn(url.trim()) -> Site.PAWCHIVE
        EHENTAI_RE.containsMatchIn(url.trim()) -> Site.EHENTAI
        else -> null
    }

    fun normalizeGalleryUrl(raw: String): String? {
        val trimmed = raw.trim()
        PAWCHIVE_RE.find(trimmed)?.let { m ->
            val service = m.groupValues[1].lowercase()
            return "https://pawchive.pw/$service/user/${m.groupValues[2]}/post/${m.groupValues[3]}"
        }
        EHENTAI_RE.find(trimmed)?.let { m ->
            val host = Uri.parse(trimmed).host?.lowercase() ?: "e-hentai.org"
            return "https://$host/g/${m.groupValues[1]}/${m.groupValues[2]}/"
        }
        return null
    }

    /**
     * Pawchive Fanbox (etc.): originals are direct `n*.pawchive.pw/data/...` hrefs
     * inside `.post__files` / `.fileThumb` — never use `img.pawchive.pw/thumbnail/`.
     */
    private suspend fun crawlPawchive(
        galleryUrl: String,
        cookies: String?,
        userAgent: String?,
        onProgress: (phase: String, done: Int, total: Int) -> Unit,
        onMeta: (title: String, galleryUrl: String) -> Unit,
        onFile: (AlbumFile) -> Unit,
    ): Album {
        val base = normalizeGalleryUrl(galleryUrl)
            ?: throw IOException("Not a pawchive post link")
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA
        val cookieHeader = cookies?.takeIf { it.isNotBlank() }

        onProgress("Reading pawchive post…", 0, 0)
        val html = fetchHtml(base, referer = base, cookies = cookieHeader, userAgent = ua)
        val title = sanitizeFolder(
            extractPawchiveTitle(html).ifBlank { "pawchive-${System.currentTimeMillis()}" },
        )
        onMeta(title, base)
        val rawFiles = extractPawchiveFiles(html, base)
            .filterNot { (url, name) -> isArchiveUrlOrName(url) || isArchiveUrlOrName(name) }
        if (rawFiles.isEmpty()) {
            throw IOException("No files found on this pawchive post")
        }
        onProgress("Found ${rawFiles.size} original files", 0, rawFiles.size)

        val files = ArrayList<AlbumFile>(rawFiles.size)
        rawFiles.forEachIndexed { idx, (mediaUrl, suggestedName) ->
            coroutineContext.ensureActive()
            onProgress("Grabbing original ${idx + 1} / ${rawFiles.size}", idx + 1, rawFiles.size)
            val ext = guessExt(mediaUrl, html, suggestedName).ifBlank {
                suggestedName.substringAfterLast('.', "jpg")
            }
            if (isArchiveExt(ext)) return@forEachIndexed
            val name = suggestedName.takeIf { it.contains('.') }
                ?: String.format("%03d.%s", idx + 1, ext)
            val file = AlbumFile(
                index = idx + 1,
                pageUrl = base,
                mediaUrl = mediaUrl,
                fileName = sanitizeFileName(name, idx + 1, ext),
                mimeType = mimeForExt(ext),
            )
            files += file
            onFile(file)
        }
        onProgress("Queued ${files.size} originals", files.size, files.size)
        return Album(title = title, galleryUrl = base, files = files)
    }

    private fun extractPawchiveTitle(html: String): String {
        Regex(
            """"headline"\s*:\s*"((?:\\.|[^"\\])*)"""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            val t = decodeJsonString(it).trim()
            if (t.isNotBlank()) return t
        }
        Regex(
            """<h1[^>]*class=["'][^"']*post__title[^"']*["'][^>]*>(.*?)</h1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            val t = decodeHtml(it).trim()
            if (t.isNotBlank()) return t
        }
        Regex("""<meta\s+property=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let {
                return decodeHtml(it)
                    .removeSurrounding("\"")
                    .substringBefore(" by ")
                    .substringBefore(" | Pawchive")
                    .trim()
            }
        Regex("""<title>(.*?)</title>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let {
                return decodeHtml(it)
                    .removeSurrounding("\"")
                    .substringBefore(" by ")
                    .substringBefore(" | ")
                    .trim()
            }
        return ""
    }

    /**
     * ONLY original post files (`a.fileThumb` → `n*.pawchive.pw/data/...`).
     * Never picks ads, banners, icons, emoji, menu SVGs, or thumbnail CDN images.
     *
     * Scans the whole document but keeps the strict CDN + fileThumb filters —
     * nested `</div>` inside `.post__files` made section-bounded regexes miss files.
     */
    internal fun extractPawchiveFiles(html: String, pageUrl: String): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>() // mediaUrl -> fileName
        Regex(
            """<a\b([^>]*\bfileThumb\b[^>]*)>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).forEach { tag ->
            val attrs = tag.groupValues[1]
            val href = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1) ?: return@forEach
            val download = Regex("""download=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1)
            addPawchiveFile(out, href, download, pageUrl)
        }
        // Original CDN only (never img.pawchive.pw/thumbnail)
        Regex(
            """href=["'](https?://n\d+\.pawchive\.pw/data/[^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).findAll(html).forEach { m ->
            addPawchiveFile(out, m.groupValues[1], null, pageUrl)
        }
        return out.entries.map { it.key to it.value }
    }

    private fun addPawchiveFile(
        out: LinkedHashMap<String, String>,
        hrefRaw: String,
        downloadAttr: String?,
        pageUrl: String,
    ) {
        val href = absolutize(decodeHtml(hrefRaw.trim()), pageUrl)
        if (href.isBlank()) return
        val lower = href.lowercase()
        // Reject UI / ads / thumbs / emoji — only original post file CDN.
        if (!Regex("""https?://n\d+\.pawchive\.pw/data/""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
            return
        }
        if (lower.contains("thumbnail") ||
            lower.contains("img.pawchive.pw") ||
            lower.contains("/static/") ||
            lower.contains("/icons/") ||
            lower.contains("/banners/") ||
            lower.contains("emoji")
        ) {
            return
        }
        val fromQuery = Uri.parse(href).getQueryParameter("f")?.takeIf { it.isNotBlank() }
        val name = downloadAttr?.takeIf { it.isNotBlank() }
            ?: fromQuery
            ?: labelFromUrl(href)
        // Skip zip / rar / 7z — gallery grab is media-only.
        if (isArchiveUrlOrName(href) || isArchiveUrlOrName(name)) return
        out.putIfAbsent(href.substringBefore('#'), name)
    }

    private fun sanitizeFileName(name: String, index: Int, ext: String): String {
        val cleaned = name
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .take(120)
        return if (cleaned.contains('.')) cleaned
        else String.format("%03d.%s", index, ext.ifBlank { "jpg" })
    }

    private fun decodeJsonString(s: String): String =
        runCatching {
            Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { m ->
                m.groupValues[1].toInt(16).toChar().toString()
            }
                .replace("\\\"", "\"")
                .replace("\\n", " ")
                .replace("\\\\", "\\")
        }.getOrDefault(s)

    private fun labelFromUrl(url: String): String =
        runCatching {
            Uri.parse(url).lastPathSegment?.substringBefore('?')?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "file"

    /** e-hentai / exhentai paginated gallery. */
    private suspend fun crawlEhentai(
        galleryUrl: String,
        cookies: String?,
        userAgent: String?,
        onProgress: (phase: String, done: Int, total: Int) -> Unit,
        onMeta: (title: String, galleryUrl: String) -> Unit,
        onFile: (AlbumFile) -> Unit,
    ): Album {
        val base = normalizeGalleryUrl(galleryUrl)
            ?: throw IOException("Not a supported gallery album link")
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA
        val cookieHeader = cookies?.takeIf { it.isNotBlank() }

        onProgress("Reading post…", 0, 0)
        val firstHtml = fetchHtml(base, referer = base, cookies = cookieHeader, userAgent = ua)
        val title = sanitizeFolder(
            extractEhentaiTitle(firstHtml).ifBlank { "gallery-${System.currentTimeMillis()}" },
        )
        onMeta(title, base)
        val totalFiles = extractTotalImages(firstHtml)
        val pageCount = extractGalleryPageCount(firstHtml, totalFiles)
        if (totalFiles > 0) {
            onProgress("Found $totalFiles files", 0, totalFiles)
        }

        val viewerLinks = LinkedHashSet<String>()
        viewerLinks += extractViewerLinks(firstHtml, base)
        onProgress(
            "Listing pages… ${viewerLinks.size}" + if (totalFiles > 0) " / $totalFiles" else "",
            viewerLinks.size,
            totalFiles.coerceAtLeast(viewerLinks.size),
        )

        for (p in 1 until pageCount) {
            coroutineContext.ensureActive()
            delay(PAGE_DELAY_MS)
            val pageUrl = if (base.contains("?")) "$base&p=$p" else "$base?p=$p"
            val html = fetchHtml(pageUrl, referer = base, cookies = cookieHeader, userAgent = ua)
            viewerLinks += extractViewerLinks(html, base)
            onProgress(
                "Listing pages… ${viewerLinks.size}" + if (totalFiles > 0) " / $totalFiles" else "",
                viewerLinks.size,
                totalFiles.coerceAtLeast(viewerLinks.size),
            )
            if (totalFiles > 0 && viewerLinks.size >= totalFiles) break
        }

        if (viewerLinks.isEmpty()) {
            throw IOException("No files found on this post")
        }

        val ordered = viewerLinks.toList()
        val expected = totalFiles.coerceAtLeast(ordered.size)
        val files = ArrayList<AlbumFile>(ordered.size)
        ordered.forEachIndexed { idx, pageUrl ->
            coroutineContext.ensureActive()
            onProgress("Grabbing original ${idx + 1} / $expected", idx + 1, expected)
            if (idx > 0) delay(VIEWER_DELAY_MS)
            val html = fetchHtml(pageUrl, referer = base, cookies = cookieHeader, userAgent = ua)
            val mediaUrl = extractBestMediaUrl(html, pageUrl, cookies = cookieHeader)
                ?: throw IOException("Could not find media on page ${idx + 1}")
            // Never queue Archive Download / zip / rar.
            if (isArchiveUrlOrName(mediaUrl)) return@forEachIndexed
            val ext = guessExt(mediaUrl, html)
            if (isArchiveExt(ext)) return@forEachIndexed
            val name = String.format("%03d.%s", idx + 1, ext)
            val file = AlbumFile(
                index = idx + 1,
                pageUrl = pageUrl,
                mediaUrl = mediaUrl,
                fileName = name,
                mimeType = mimeForExt(ext),
            )
            files += file
            onFile(file)
        }

        onProgress("Queued ${files.size} originals", files.size, files.size)
        return Album(title = title, galleryUrl = base, files = files)
    }

    private fun extractEhentaiTitle(html: String): String {
        // Prefer Japanese / English gallery name
        Regex("""<h1\s+id=["']gn["'][^>]*>(.*?)</h1>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let { return decodeHtml(it).trim() }
        Regex("""<h1\s+id=["']gj["'][^>]*>(.*?)</h1>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let {
                val t = decodeHtml(it).trim()
                if (t.isNotBlank()) return t
            }
        Regex("""<title>(.*?)</title>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let {
                return decodeHtml(it).substringBefore(" - ").trim()
            }
        return ""
    }

    private fun extractTotalImages(html: String): Int {
        // "Length:" ... "79 pages"
        Regex(
            """Length:</[^>]+>\s*<[^>]+>(\d+)\s*pages?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(html)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        Regex("""(\d+)\s*pages?""", RegexOption.IGNORE_CASE).find(html)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return 0
    }

    private fun extractGalleryPageCount(html: String, totalImages: Int): Int {
        // Pagination table: highest ?p=N (0-based) + 1
        val pages = Regex("""[?&]p=(\d+)""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toList()
        val fromPager = if (pages.isEmpty()) 1 else (pages.maxOrNull() ?: 0) + 1
        if (totalImages > 0) {
            val fromCount = ((totalImages + 19) / 20).coerceAtLeast(1)
            return maxOf(fromPager, fromCount)
        }
        return fromPager.coerceAtLeast(1)
    }

    private fun extractViewerLinks(html: String, galleryUrl: String): List<String> {
        val host = Uri.parse(galleryUrl).host ?: "e-hentai.org"
        val gid = EHENTAI_RE.find(galleryUrl)?.groupValues?.getOrNull(1)
            ?: Regex("""/g/(\d+)/""").find(galleryUrl)?.groupValues?.getOrNull(1)
        // IMPORTANT: do NOT slice #gdt with a non-greedy </div> — each thumb is a nested
        // <div>, so that regex stopped after page 1 and only queued ~1 file per listing page.
        val byPage = sortedMapOf<Int, String>()
        fun consider(raw: String) {
            val url = raw.substringBefore('#').trim()
            val m = Regex(
                """/s/[0-9a-fA-F-]+/(\d+)-(\d+)$""",
                RegexOption.IGNORE_CASE,
            ).find(url) ?: return
            val linkGid = m.groupValues[1]
            val page = m.groupValues[2].toIntOrNull() ?: return
            if (gid != null && linkGid != gid) return
            byPage.putIfAbsent(page, url)
        }
        Regex(
            """https?://${Regex.escape(host)}/s/[0-9a-fA-F-]+/\d+-\d+""",
            RegexOption.IGNORE_CASE,
        ).findAll(html).forEach { consider(it.value) }
        Regex(
            """href=["'](/s/[0-9a-fA-F-]+/\d+-\d+)["']""",
            RegexOption.IGNORE_CASE,
        ).findAll(html).forEach {
            consider("https://$host${it.groupValues[1]}")
        }
        return byPage.values.toList()
    }

    /**
     * Resolve the best downloadable media on a viewer page.
     *
     * `fullimg` / "Download original" needs a logged-in account (else bounce_login HTML).
     * Logged-out: use `#img` (Hath) so downloads actually complete.
     * Never picks thumbnail (/t/) paths.
     */
    private fun extractBestMediaUrl(
        html: String,
        pageUrl: String,
        cookies: String? = null,
    ): String? {
        val loggedIn = cookies.orEmpty().contains("ipb_member_id=")
        val fullOriginal = extractFullOriginalUrl(html, pageUrl)
        val mainImg = extractMainImgUrl(html, pageUrl)

        if (loggedIn && fullOriginal != null) return fullOriginal

        // 1) Direct video / animated file on the viewer page
        Regex(
            """<(?:video|source)[^>]+src=["'](https?://[^"']+\.(?:mp4|webm|mkv|mov|m4v)(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let { return decodeHtml(it) }
        Regex(
            """src=["'](https?://[^"']+\.(?:mp4|webm|mkv|mov|m4v)(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let { return decodeHtml(it) }

        // 2) Main #img — works without GP / login
        if (mainImg != null) return mainImg

        // 3) fullimg only as last resort (often bounce_login when anonymous)
        if (fullOriginal != null) return fullOriginal

        // 4) Largest non-thumb media URL on the page (gif/png/jpg/webp/video)
        Regex(
            """(?:src|href)=["'](https?://[^"']+\.(?:jpe?g|png|gif|webp|bmp|mp4|webm|mkv|mov)(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE,
        ).findAll(html)
            .map { decodeHtml(it.groupValues[1]) }
            .filterNot {
                it.contains("favicon", true) ||
                    it.contains("/t/", true) ||
                    it.contains("/thumb", true) ||
                    it.contains("_thumb", true) ||
                    it.contains("bounce_login", true)
            }
            .maxByOrNull { qualityRank(it) }
            ?.let { return it }

        return null
    }

    private fun extractFullOriginalUrl(html: String, pageUrl: String): String? {
        Regex(
            """href=["']((?:https?:)?//[^"']*fullimg[^"']*|https?://[^"']+)["'][^>]*>\s*Download\s+original""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            return absolutize(decodeHtml(it), pageUrl)
        }
        Regex(
            """href=["']([^"']*fullimg\.php[^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            return absolutize(decodeHtml(it), pageUrl)
        }
        Regex(
            """href=["']((?:https?:)?//(?:e-hentai|exhentai)\.org/fullimg/[^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            return absolutize(decodeHtml(it), pageUrl)
        }
        Regex(
            """href=["'](/fullimg/[^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            return absolutize(decodeHtml(it), pageUrl)
        }
        return null
    }

    private fun extractMainImgUrl(html: String, pageUrl: String): String? {
        Regex(
            """<img[^>]+id=["']img["'][^>]+src=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            return absolutize(decodeHtml(it), pageUrl)
        }
        Regex(
            """<img[^>]+src=["']([^"']+)["'][^>]+id=["']img["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let {
            return absolutize(decodeHtml(it), pageUrl)
        }
        return null
    }

    /** Prefer originals / larger containers / video over tiny thumbs. */
    private fun qualityRank(url: String): Long {
        val u = url.lowercase()
        var score = url.length.toLong()
        if (u.contains("fullimg")) score += 1_000_000
        if (Regex("""\.(mp4|webm|mkv|mov)(\?|$)""").containsMatchIn(u)) score += 500_000
        if (u.endsWith(".gif") || u.contains(".gif?")) score += 200_000
        if (u.endsWith(".png") || u.contains(".png?")) score += 150_000
        if (u.contains("/t/") || u.contains("thumb")) score -= 500_000
        return score
    }

    private fun isArchiveExt(ext: String): Boolean =
        ext.lowercase() in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "cbz", "cbr")

    private fun guessExt(mediaUrl: String, html: String, suggestedName: String? = null): String {
        suggestedName?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() && it.length <= 5 }
            ?.lowercase()?.let { return if (it == "jpeg") "jpg" else it }
        val path = mediaUrl.substringBefore('?').lowercase()
        when {
            path.endsWith(".png") -> return "png"
            path.endsWith(".gif") -> return "gif"
            path.endsWith(".webp") -> return "webp"
            path.endsWith(".bmp") -> return "bmp"
            path.endsWith(".mp4") -> return "mp4"
            path.endsWith(".webm") -> return "webm"
            path.endsWith(".mkv") -> return "mkv"
            path.endsWith(".mov") -> return "mov"
            path.endsWith(".m4v") -> return "m4v"
            path.endsWith(".zip") -> return "zip"
            path.endsWith(".rar") -> return "rar"
            path.endsWith(".7z") -> return "7z"
            path.endsWith(".jpeg") || path.endsWith(".jpg") -> return "jpg"
            "fullimg.php" in path || "/fullimg/" in path -> {
                // Original download — extension often only in Content-Disposition later;
                // sniff from page fileinfo panel: "File: foo.png"
                Regex(
                    """File:\s*</[^>]+>\s*<[^>]+>([^<]+\.(jpe?g|png|gif|webp|bmp|mp4|webm))""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                ).find(html)?.groupValues?.getOrNull(2)?.lowercase()?.let {
                    return if (it == "jpeg") "jpg" else it
                }
                Regex(
                    """\.(jpe?g|png|gif|webp|bmp|mp4|webm)\b""",
                    RegexOption.IGNORE_CASE,
                ).find(html)?.groupValues?.getOrNull(1)?.lowercase()?.let {
                    return if (it == "jpeg") "jpg" else it
                }
                return "jpg"
            }
        }
        runCatching { Uri.parse(mediaUrl).getQueryParameter("f") }.getOrNull()
            ?.substringAfterLast('.')?.takeIf { it.isNotBlank() && it.length <= 5 }
            ?.lowercase()?.let { return if (it == "jpeg") "jpg" else it }
        Regex("""\.(jpe?g|png|gif|webp|bmp|mp4|webm|mkv|mov|zip|rar|7z)""", RegexOption.IGNORE_CASE)
            .find(mediaUrl)?.groupValues?.getOrNull(1)?.lowercase()?.let {
                return if (it == "jpeg") "jpg" else it
            }
        return "jpg"
    }

    fun mimeForExt(ext: String): String = when (ext.lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "zip" -> "application/zip"
        "rar" -> "application/vnd.rar"
        "7z" -> "application/x-7z-compressed"
        else -> "image/jpeg"
    }

    fun categoryForExt(ext: String): DownloadCategory {
        val e = ext.lowercase()
        return when {
            e in setOf("mp4", "webm", "mkv", "mov", "m4v") -> DownloadCategory.VIDEO
            isArchiveExt(e) -> DownloadCategory.ARCHIVE
            else -> DownloadCategory.IMAGE
        }
    }

    private fun sanitizeFolder(title: String): String =
        title
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(80)
            .ifBlank { "gallery" }

    private fun absolutize(url: String, base: String): String {
        if (url.startsWith("http", true)) return url
        return runCatching { URL(URL(base), url).toString() }.getOrDefault(url)
    }

    private fun decodeHtml(s: String): String =
        s.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("""<[^>]+>"""), "")

    private fun fetchHtml(
        url: String,
        referer: String?,
        cookies: String?,
        userAgent: String,
    ): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            referer?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Referer", it) }
            cookies?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.readBytes() ?: ByteArray(0)
            if (code !in 200..299) {
                throw IOException(
                    if (code == 403 || code == 503) {
                        "The site wants a browser check ($code). Open the post in Browser once, then grab again."
                    } else {
                        "Gallery HTTP $code for $url"
                    },
                )
            }
            val charset = charsetFromContentType(conn.contentType) ?: Charsets.UTF_8
            return String(bytes, charset)
        } finally {
            conn.disconnect()
        }
    }

    private fun charsetFromContentType(contentType: String?): Charset? {
        val raw = contentType ?: return null
        val m = Regex("""charset=([^\s;]+)""", RegexOption.IGNORE_CASE).find(raw) ?: return null
        return runCatching { Charset.forName(m.groupValues[1].trim().removeSurrounding("\"")) }
            .getOrNull()
    }

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val PAGE_DELAY_MS = 450L
    private const val VIEWER_DELAY_MS = 550L
}
