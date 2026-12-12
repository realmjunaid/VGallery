package com.vgallery.app.data.download

import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Resolve a human-readable download filename from Content-Disposition / URL / MIME,
 * preferring the real title over CDN hashes or "download.bin".
 */
object DownloadFileNames {

    fun resolve(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        suggested: String? = null,
    ): String {
        suggested?.trim()?.takeIf { it.isNotBlank() && !looksGenerated(it) }?.let {
            return ensureExtension(sanitize(it), mimeType, url)
        }
        parseContentDisposition(contentDisposition)?.let {
            return ensureExtension(sanitize(it), mimeType, url)
        }
        // URLUtil often yields "downloadfile.bin" / UUID stems for query-heavy CDN links.
        val fromUtil = runCatching {
            URLUtil.guessFileName(url, contentDisposition, mimeType)
        }.getOrNull()?.trim().orEmpty()
        if (fromUtil.isNotBlank() && !looksGenerated(fromUtil)) {
            return ensureExtension(sanitize(fromUtil), mimeType, url)
        }
        pathSegmentName(url)?.let {
            return ensureExtension(sanitize(it), mimeType, url)
        }
        if (fromUtil.isNotBlank()) {
            return ensureExtension(sanitize(fromUtil), mimeType, url)
        }
        val ext = extensionForMime(mimeType) ?: "bin"
        return "download.$ext"
    }

    fun parseContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        // filename*=UTF-8''encoded%20name.ext
        Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?.trim('"', '\'')
            ?.let { raw ->
                decodeUrl(raw).takeIf { it.isNotBlank() }?.let { return it }
            }
        // filename="name.ext" or filename=name.ext
        Regex("""filename\s*=\s*("?)([^";]+)\1""", RegexOption.IGNORE_CASE)
            .find(header)
            ?.groupValues
            ?.getOrNull(2)
            ?.trim()
            ?.trim('"', '\'')
            ?.takeIf { it.isNotBlank() }
            ?.let { return decodeUrl(it) }
        return null
    }

    private fun pathSegmentName(url: String): String? {
        val path = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()
            ?: return null
        val decoded = decodeUrl(path).substringBefore('?').substringBefore('#')
        if (decoded.isBlank() || decoded == "/" || looksGenerated(decoded)) return null
        return decoded
    }

    private fun looksGenerated(name: String): Boolean {
        val stem = name.substringBeforeLast('.').ifBlank { name }
        if (stem.equals("download", true) || stem.equals("downloadfile", true)) return true
        if (stem.length >= 24 && stem.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
            // UUID / hash-like stems without spaces or readable words
            val hasVowelWord = Regex("""[aeiouAEIOU]{1,}[a-zA-Z]{2,}""").containsMatchIn(stem)
            if (!hasVowelWord && stem.count { it.isDigit() } >= stem.length / 3) return true
        }
        return false
    }

    private fun sanitize(name: String): String =
        name.trim().replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").ifBlank { "download" }

    private fun ensureExtension(name: String, mimeType: String?, url: String): String {
        if (name.contains('.')) return name
        val fromMime = extensionForMime(mimeType)
        if (fromMime != null) return "$name.$fromMime"
        val fromUrl = runCatching {
            MimeTypeMap.getFileExtensionFromUrl(url.substringBefore('?'))
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return if (fromUrl != null) "$name.$fromUrl" else name
    }

    private fun extensionForMime(mimeType: String?): String? {
        if (mimeType.isNullOrBlank()) return null
        return MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: when {
                mimeType.contains("jpeg", true) || mimeType.contains("jpg", true) -> "jpg"
                mimeType.contains("png", true) -> "png"
                mimeType.contains("webp", true) -> "webp"
                mimeType.contains("gif", true) -> "gif"
                mimeType.contains("mp4", true) -> "mp4"
                mimeType.contains("webm", true) -> "webm"
                mimeType.contains("pdf", true) -> "pdf"
                mimeType.contains("zip", true) -> "zip"
                mimeType.contains("apk", true) -> "apk"
                mimeType.contains("bittorrent", true) -> "torrent"
                else -> null
            }
    }

    /** Best-effort display name from a magnet `dn=` (display name) parameter. */
    fun magnetDisplayName(magnetUrl: String): String? {
        val raw = Regex("""[?&]dn=([^&]+)""", RegexOption.IGNORE_CASE)
            .find(magnetUrl)
            ?.groupValues
            ?.getOrNull(1)
            ?: return null
        return decodeUrl(raw).trim().takeIf { it.isNotBlank() }?.let { sanitize(it) }
    }

    private fun decodeUrl(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
}
