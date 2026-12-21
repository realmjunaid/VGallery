package com.vgallery.app.data.update

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Finds the newest published release.
 *
 * Sources (all tried; highest final Android version wins):
 * 1. GitHub releases/latest JSON (assets + digests)
 * 2. GitHub public Atom feed (survives API rate limits)
 * 3. GitLab releases API (APK uploaded there as fallback host)
 * 4. GitLab repository tags (version only → APK URL rebuilt for GitHub then GitLab)
 *
 * Everything here is best-effort: no network, a proxy, a rate limit or a malformed reply all end in
 * `null`, which the UI reports as "could not check" and never as a crash.
 */
@Singleton
class UpdateChecker @Inject constructor() {

    private val abi = releaseAbi(Build.SUPPORTED_ABIS?.toList().orEmpty())

    /** The newest release, or null when no host could be reached or understood. */
    suspend fun latest(): AppRelease? = withContext(Dispatchers.IO) {
        newestRelease(
            listOfNotNull(
                fetchGitHub(),
                fetchGitHubAtom(),
                fetchGitLabRelease(),
                fetchGitLabTag(),
            ),
        )
    }

    private fun fetchGitHub(): AppRelease? {
        val body = try {
            read(UPDATE_RELEASE_API, "application/vnd.github+json")
        } catch (_: Exception) {
            return null
        }
        return try {
            val json = JSONObject(body)
            releaseFromTag(
                tag = json.optString("tag_name").trim(),
                notes = json.optString("body").takeIf { it.isNotBlank() }?.let { clamp(it) },
                assets = json.optJSONArray("assets").toAssetList(),
                source = "GitHub",
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Public Atom feed — not under the unauthenticated REST rate limit. Only the tag is read; the
     * APK URL is rebuilt to the same path GitHub always publishes under.
     */
    private fun fetchGitHubAtom(): AppRelease? {
        val body = try {
            read(UPDATE_RELEASE_ATOM, "application/atom+xml")
        } catch (_: Exception) {
            return null
        }
        return try {
            val version = newestVersionName(parseAtomReleaseTags(body)) ?: return null
            val tag = releaseTag(version)
            AppRelease(
                versionName = version,
                tag = tag,
                notes = null,
                apkUrl = preferredApkUrl(null, tag, version, abi),
                apkSha256 = null,
                source = "GitHub feed",
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchGitLabRelease(): AppRelease? {
        val body = try {
            read(UPDATE_GITLAB_API, "application/json")
        } catch (_: Exception) {
            return null
        }
        return try {
            val releases = JSONArray(body)
            val candidates = (0 until releases.length()).mapNotNull { index ->
                val release = releases.optJSONObject(index) ?: return@mapNotNull null
                releaseFromTag(
                    tag = release.optString("tag_name").trim(),
                    notes = release.optString("description").takeIf { it.isNotBlank() }?.let { clamp(it) },
                    assets = release.optJSONObject("assets")?.optJSONArray("links").toAssetList(),
                    source = "GitLab",
                )
            }
            newestRelease(candidates)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The last resort: the mirror's tags, which are pushed with every release even when no GitLab
     * release object exists there. Only the version is read — the APK still comes from GitHub, under
     * the same tag — and this is what keeps a check working when GitHub's API is rate limited.
     */
    private fun fetchGitLabTag(): AppRelease? {
        val body = try {
            read(UPDATE_GITLAB_TAGS_API, "application/json")
        } catch (_: Exception) {
            return null
        }
        return try {
            val tags = JSONArray(body)
            val names = (0 until tags.length()).mapNotNull { index ->
                tags.optJSONObject(index)?.optString("name")?.takeIf { it.isNotBlank() }
            }
            val version = newestVersionName(names) ?: return null
            val tag = releaseTag(version)
            // Prefer GitLab-hosted APK when GitHub discovery failed; installer still accepts GitHub.
            AppRelease(
                versionName = version,
                tag = tag,
                notes = null,
                apkUrl = gitlabApkUrl(tag, version, abi),
                apkSha256 = null,
                source = "GitLab tag",
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Builds an [AppRelease] only for a final Android tag (`v1.2.6`, not `v1.0.2-windows` /
     * `v1.1.0-rc1`). Non-final tags are ignored so a platform-specific or pre-release "latest"
     * cannot be offered as an update.
     */
    private fun releaseFromTag(
        tag: String,
        notes: String?,
        assets: List<ReleaseAsset>,
        source: String,
    ): AppRelease? {
        if (tag.isEmpty()) return null
        val version = tag.removePrefix("v").removePrefix("V").trim()
        if (!isFinalReleaseName(version)) return null
        val canonicalTag = releaseTag(version)
        val apk = pickApkAsset(assets, abi)
        val fromAsset = apk?.url?.takeIf(::isTrustedDownloadUrl)
        val apkUrl = when {
            fromAsset != null -> fromAsset
            source.startsWith("GitLab") -> gitlabApkUrl(canonicalTag, version, abi)
            else -> preferredApkUrl(null, canonicalTag, version, abi)
        }
        return AppRelease(
            versionName = version,
            tag = canonicalTag,
            notes = notes,
            apkUrl = apkUrl,
            apkSha256 = sha256Hex(apk?.digest),
            source = source,
        )
    }

    /** Normalises GitHub (`browser_download_url`, `digest`) and GitLab (`direct_asset_url`) assets. */
    private fun JSONArray?.toAssetList(): List<ReleaseAsset> {
        if (this == null) return emptyList()
        val assets = mutableListOf<ReleaseAsset>()
        for (index in 0 until length()) {
            val item = optJSONObject(index) ?: continue
            val name = item.optString("name").trim()
            val url = item.optString("browser_download_url").takeIf { it.isNotBlank() }
                ?: item.optString("direct_asset_url").takeIf { it.isNotBlank() }
            if (name.isEmpty() || url == null) continue
            assets += ReleaseAsset(
                name = name,
                url = url,
                digest = item.optString("digest").takeIf { it.isNotBlank() },
            )
        }
        return assets
    }

    /** A release body is only ever shown in a dialog, so it is clamped rather than trusted. */
    private fun clamp(text: String): String =
        if (text.length > MAX_NOTES_CHARS) text.take(MAX_NOTES_CHARS) + "…" else text

    private fun read(url: String, accept: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code from ${connection.url?.host}")
            val reader = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8))
            reader.use {
                val builder = StringBuilder()
                val buffer = CharArray(8 * 1024)
                while (true) {
                    val read = it.read(buffer)
                    if (read < 0) break
                    builder.append(buffer, 0, read)
                    if (builder.length > MAX_RESPONSE_CHARS) throw IOException("Reply too large")
                }
                return builder.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000
        const val MAX_RESPONSE_CHARS = 256 * 1024
        const val MAX_NOTES_CHARS = 1_500
        const val USER_AGENT = "VGallery-Android"
    }
}
