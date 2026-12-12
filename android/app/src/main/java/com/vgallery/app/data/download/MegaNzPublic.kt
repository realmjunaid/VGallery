package com.vgallery.app.data.download

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * Public MEGA.nz file / folder link resolver + AES helpers.
 * Downloads stay bit-exact after CTR decrypt (no recompress).
 */
object MegaNzPublic {

    data class ResolvedFile(
        val name: String,
        val size: Long,
        val downloadUrl: String,
        /** 32-byte file key (raw). */
        val fileKey: ByteArray,
        val handle: String,
    )

    data class ParsedLink(
        val isFolder: Boolean,
        val handle: String,
        val key: ByteArray,
    )

    fun isMegaUrl(url: String): Boolean =
        url.contains("mega.nz", ignoreCase = true) ||
            url.contains("mega.co.nz", ignoreCase = true)

    fun parseLink(url: String): ParsedLink? {
        val trimmed = url.trim()
        // https://mega.nz/folder/HANDLE#KEY  or /file/HANDLE#KEY
        val modern = Regex(
            """mega\.(?:nz|co\.nz)/(folder|file)/([A-Za-z0-9_-]+)(?:#([A-Za-z0-9_-]+))?""",
            RegexOption.IGNORE_CASE,
        ).find(trimmed)
        if (modern != null) {
            val kind = modern.groupValues[1].lowercase()
            val handle = modern.groupValues[2]
            val keyPart = modern.groupValues[3].ifBlank {
                UriFragmentKey(trimmed)
            } ?: return null
            val key = b64Decode(keyPart) ?: return null
            return ParsedLink(isFolder = kind == "folder", handle = handle, key = key)
        }
        // Legacy: https://mega.nz/#!HANDLE!KEY  or #F!HANDLE!KEY (folder)
        val legacy = Regex(
            """[#](F)?!([A-Za-z0-9_-]+)(?:!([A-Za-z0-9_-]+))?""",
            RegexOption.IGNORE_CASE,
        ).find(trimmed)
        if (legacy != null) {
            val isFolder = legacy.groupValues[1].equals("F", ignoreCase = true)
            val handle = legacy.groupValues[2]
            val keyPart = legacy.groupValues[3].ifBlank { return null }
            val key = b64Decode(keyPart) ?: return null
            return ParsedLink(isFolder = isFolder, handle = handle, key = key)
        }
        return null
    }

    private fun UriFragmentKey(url: String): String? {
        val hash = url.substringAfter('#', "").substringBefore('?')
        if (hash.isBlank()) return null
        return hash.trimStart('!')
            .substringAfter('!', missingDelimiterValue = hash)
            .takeIf { it.isNotBlank() && !it.contains('/') }
    }

    /**
     * Resolves a public file or folder link into downloadable file entries.
     * Folder links expand recursively to every file in the tree.
     */
    fun resolve(url: String): List<ResolvedFile> {
        val link = parseLink(url) ?: throw IOException("Not a valid MEGA public link")
        return if (link.isFolder) resolveFolder(link) else listOf(resolveFile(link))
    }

    private fun resolveFile(link: ParsedLink): ResolvedFile {
        val fileKey = normalizeFileKey(link.key)
        val resp = api(JSONArray().put(JSONObject().put("a", "g").put("g", 1).put("p", link.handle)))
        val obj = resp.optJSONObject(0) ?: throw IOException("MEGA file lookup failed")
        if (obj.has("e")) throw IOException("MEGA error ${obj.optInt("e")}")
        val dl = obj.optString("g").ifBlank { throw IOException("MEGA download URL missing") }
        val size = obj.optLong("s", -1L)
        val name = decryptAttributes(obj.optString("at"), aesKeyFromFileKey(fileKey))
            ?: "mega-${link.handle}"
        return ResolvedFile(
            name = name,
            size = size,
            downloadUrl = dl,
            fileKey = fileKey,
            handle = link.handle,
        )
    }

    private fun resolveFolder(link: ParsedLink): List<ResolvedFile> {
        val folderKey = when {
            link.key.size >= 32 -> link.key.copyOfRange(0, 16)
            link.key.size >= 16 -> link.key.copyOfRange(0, 16)
            else -> throw IOException("Invalid MEGA folder key")
        }
        val resp = api(
            JSONArray().put(
                JSONObject()
                    .put("a", "f")
                    .put("c", 1)
                    .put("r", 1)
                    .put("ca", 1)
                    .put("n", link.handle),
            ),
            node = link.handle,
        )
        val root = resp.optJSONObject(0) ?: throw IOException("MEGA folder listing failed")
        if (root.has("e")) throw IOException("MEGA error ${root.optInt("e")}")
        val nodes = root.optJSONArray("f") ?: throw IOException("MEGA folder empty")
        val out = ArrayList<ResolvedFile>()
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            val type = n.optInt("t", -1)
            if (type != 0) continue // files only
            val handle = n.optString("h")
            if (handle.isBlank()) continue
            val encKeyField = n.optString("k").substringAfter(':', n.optString("k"))
            val encKey = b64Decode(encKeyField) ?: continue
            val fileKey = try {
                decryptKey(encKey, folderKey)
            } catch (_: Exception) {
                continue
            }
            if (fileKey.size < 32) continue
            val aes = aesKeyFromFileKey(fileKey)
            val name = decryptAttributes(n.optString("a"), aes) ?: "file-$handle"
            val size = n.optLong("s", -1L)
            val gResp = api(
                JSONArray().put(JSONObject().put("a", "g").put("g", 1).put("n", handle)),
                node = link.handle,
            )
            val gObj = gResp.optJSONObject(0) ?: continue
            if (gObj.has("e")) continue
            val dl = gObj.optString("g")
            if (dl.isBlank()) continue
            out.add(
                ResolvedFile(
                    name = name,
                    size = gObj.optLong("s", size),
                    downloadUrl = dl,
                    fileKey = fileKey.copyOf(32),
                    handle = handle,
                ),
            )
        }
        if (out.isEmpty()) throw IOException("No files found in MEGA folder")
        return out
    }

    private fun api(body: JSONArray, node: String? = null): JSONArray {
        val id = Random.nextInt(0, 1_000_000_000)
        val url = buildString {
            append("https://g.api.mega.co.nz/cs?id=")
            append(id)
            if (!node.isNullOrBlank()) {
                append("&n=")
                append(node)
            }
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "Mozilla/5.0 VGallery")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw IOException("MEGA API HTTP $code")
            // API may return a bare error int, e.g. -9
            val trimmed = text.trim()
            if (trimmed.toIntOrNull() != null) {
                throw IOException("MEGA API error $trimmed")
            }
            return JSONArray(trimmed)
        } finally {
            conn.disconnect()
        }
    }

    fun aesKeyFromFileKey(fileKey: ByteArray): ByteArray {
        require(fileKey.size >= 32)
        val k = ByteArray(16)
        for (i in 0 until 16) {
            k[i] = (fileKey[i].toInt() xor fileKey[i + 16].toInt()).toByte()
        }
        return k
    }

    fun normalizeFileKey(key: ByteArray): ByteArray {
        return when {
            key.size >= 32 -> key.copyOf(32)
            key.size == 16 -> {
                // Unusual; pad — public file keys are normally 32 bytes (43 char b64)
                key + ByteArray(16)
            }
            else -> throw IOException("Invalid MEGA file key length ${key.size}")
        }
    }

    fun decryptAttributes(at: String?, aesKey: ByteArray): String? {
        if (at.isNullOrBlank()) return null
        val raw = b64Decode(at) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(ByteArray(16)))
            val plain = cipher.doFinal(raw)
            val str = plain.toString(Charsets.UTF_8).trimEnd('\u0000')
            if (!str.startsWith("MEGA")) return null
            val json = JSONObject(str.removePrefix("MEGA"))
            json.optString("n").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun decryptKey(encrypted: ByteArray, folderKey: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(folderKey.copyOf(16), "AES"),
            IvParameterSpec(ByteArray(16)),
        )
        return cipher.doFinal(encrypted)
    }

    /** AES-CTR decrypt MEGA file stream into [out], bit-exact payload. */
    fun decryptCtrTo(
        encrypted: java.io.InputStream,
        out: java.io.OutputStream,
        fileKey: ByteArray,
        totalBytes: Long,
        onProgress: ((Long, Long) -> Unit)? = null,
    ) {
        val aesKey = aesKeyFromFileKey(fileKey)
        val nonce = fileKey.copyOfRange(16, 24)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        // Initial counter: nonce (8) + 0 (8)
        val iv = ByteArray(16)
        System.arraycopy(nonce, 0, iv, 0, 8)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(iv))
        val buf = ByteArray(64 * 1024)
        var done = 0L
        while (true) {
            val n = encrypted.read(buf)
            if (n < 0) break
            val dec = cipher.update(buf, 0, n)
            if (dec != null && dec.isNotEmpty()) {
                out.write(dec)
                done += dec.size
                onProgress?.invoke(done, totalBytes)
            }
        }
        val final = cipher.doFinal()
        if (final != null && final.isNotEmpty()) {
            out.write(final)
            done += final.size
            onProgress?.invoke(done, totalBytes)
        }
        out.flush()
    }

    fun fileKeyToB64(fileKey: ByteArray): String = b64Encode(fileKey)

    fun fileKeyFromB64(b64: String): ByteArray? = b64Decode(b64)

    fun b64Decode(s: String): ByteArray? {
        var t = s.replace('-', '+').replace('_', '/')
        while (t.length % 4 != 0) t += "="
        return try {
            android.util.Base64.decode(t, android.util.Base64.DEFAULT)
        } catch (_: Exception) {
            null
        }
    }

    fun b64Encode(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            .replace('+', '-')
            .replace('/', '_')
            .trimEnd('=')

    fun guessMime(name: String): String {
        val n = name.lowercase()
        return when {
            n.endsWith(".mp4") || n.endsWith(".m4v") -> "video/mp4"
            n.endsWith(".webm") -> "video/webm"
            n.endsWith(".mkv") -> "video/x-matroska"
            n.endsWith(".mp3") -> "audio/mpeg"
            n.endsWith(".m4a") -> "audio/mp4"
            n.endsWith(".flac") -> "audio/flac"
            n.endsWith(".jpg") || n.endsWith(".jpeg") -> "image/jpeg"
            n.endsWith(".png") -> "image/png"
            n.endsWith(".webp") -> "image/webp"
            n.endsWith(".gif") -> "image/gif"
            n.endsWith(".zip") -> "application/zip"
            n.endsWith(".pdf") -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    /** Stable id for a mega handle (for duplicate checks). */
    fun syntheticUrl(handle: String): String = "mega://node/$handle"
}
