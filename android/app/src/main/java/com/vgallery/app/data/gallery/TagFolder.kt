package com.vgallery.app.data.gallery

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * App-only label / virtual collection. Never creates a folder on device storage —
 * just remembers which MediaStore items and bucket names belong under this tag.
 */
data class TagFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** Content URI strings of individually tagged photos/videos. */
    val mediaUris: Set<String> = emptySet(),
    /** Device album (bucket) names tagged as a whole. */
    val folderNames: Set<String> = emptySet(),
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isEmpty: Boolean get() = mediaUris.isEmpty() && folderNames.isEmpty()

    fun itemCount(allRows: List<DevicePhotoRow>): Int {
        if (isEmpty) return 0
        val folders = folderNames.map { it.ifBlank { "Unknown" } }.toSet()
        return allRows.count { row ->
            row.uri.toString() in mediaUris ||
                row.bucketName.ifBlank { "Unknown" } in folders
        }
    }
}

/** Home navigation key for a tag — never collides with a real bucket name. */
const val TAG_ALBUM_PREFIX = "__vgallery_tag__:"

fun tagAlbumKey(tagId: String): String = "$TAG_ALBUM_PREFIX$tagId"

fun isTagAlbumKey(name: String?): Boolean =
    name?.startsWith(TAG_ALBUM_PREFIX) == true

fun tagIdFromAlbumKey(name: String): String =
    name.removePrefix(TAG_ALBUM_PREFIX)

fun encodeTagFolders(tags: List<TagFolder>): String {
    val arr = JSONArray()
    tags.forEach { tag ->
        val media = JSONArray()
        tag.mediaUris.forEach { media.put(it) }
        val folders = JSONArray()
        tag.folderNames.forEach { folders.put(it) }
        arr.put(
            JSONObject()
                .put("id", tag.id)
                .put("name", tag.name)
                .put("createdAt", tag.createdAt)
                .put("mediaUris", media)
                .put("folderNames", folders),
        )
    }
    return arr.toString()
}

fun decodeTagFolders(json: String): List<TagFolder> = runCatching {
    val arr = JSONArray(json.ifBlank { "[]" })
    buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            if (name.isEmpty()) continue
            val media = buildSet {
                val a = o.optJSONArray("mediaUris") ?: JSONArray()
                for (j in 0 until a.length()) {
                    a.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            val folders = buildSet {
                val a = o.optJSONArray("folderNames") ?: JSONArray()
                for (j in 0 until a.length()) {
                    a.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            add(
                TagFolder(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = name,
                    mediaUris = media,
                    folderNames = folders,
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                ),
            )
        }
    }
}.getOrElse { emptyList() }
