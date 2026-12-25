package com.vgallery.app.data.telegram

import com.vgallery.app.data.gallery.naturalCompare
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * TDLib shifts the MTProto server message id left by this many bits
 * (`MessageId::SERVER_ID_SHIFT` in TDLib): a TDLib message id is always a multiple of
 * 2^20 = 1_048_576, and the server id is the quotient.
 */
const val TD_SERVER_ID_SHIFT = 20

/** One server id step in TDLib ids: `1 shl 20` = 1_048_576. */
const val TD_SERVER_ID_MULTIPLIER: Long = 1L shl TD_SERVER_ID_SHIFT

/** The index stores the raw MTProto server ids Windows uses (the `idSpace` marker). */
const val ID_SPACE_SERVER = "server"

/**
 * Internal sentinel for an index written before [DriveIndex.idSpace] existed. Its ids may be
 * TDLib ids, so they are migrated when the index is loaded. Never written back to disk.
 */
const val ID_SPACE_LEGACY = "tdlib-legacy"

/**
 * A TDLib message id as the server id the shared index stores, so Windows can open the
 * file too. Fails loudly for an id that is not server-backed (a local or yet-unsent message):
 * storing it would write an id no other device can resolve.
 */
fun tdlibToServerId(tdlibId: Long): Long {
    require(tdlibId > 0 && tdlibId % TD_SERVER_ID_MULTIPLIER == 0L) {
        "Message id $tdlibId is not a server message id (local or unsent message)."
    }
    return tdlibId / TD_SERVER_ID_MULTIPLIER
}

/** The TDLib message id to use in a request for a stored server id. */
fun serverToTdlibId(serverId: Long): Long {
    require(serverId > 0) { "Message id $serverId is not a valid server message id." }
    return serverId * TD_SERVER_ID_MULTIPLIER
}

/**
 * The TeleDrive index, the document Windows writes:
 * `vgallery-indice.json`, pinned in the "VGallery Drive" channel, with camelCase fields.
 * Both apps merge it by `modifiedAt` per id, so either one can upload without losing the
 * other's changes.
 *
 * [idSpace] records what [DriveEntry.msgId], [DriveEntry.thumbMsgId] and [DrivePart.msgId]
 * mean: `"server"` is the MTProto server id, shared with Windows. A document without the
 * marker predates it (Android wrote TDLib ids) and is migrated by [migrateIdSpace].
 */
data class DriveIndex(
    val version: Int = 1,
    val rev: Long = 0,
    val updatedAt: Long = 0,
    val entries: List<DriveEntry> = emptyList(),
    val tags: List<DriveTag> = emptyList(),
    val folders: List<DriveFolder> = emptyList(),
    val idSpace: String = ID_SPACE_SERVER,
) {
    fun toJson(): String = JSONObject().apply {
        put("version", version)
        put("rev", rev)
        put("updatedAt", updatedAt)
        put("entries", JSONArray(entries.map { it.toJson() }))
        put("tags", JSONArray(tags.map { it.toJson() }))
        put("folders", JSONArray(folders.map { it.toJson() }))
        // Only a migrated index claims the marker; omitting it makes the next load migrate.
        if (idSpace == ID_SPACE_SERVER) put("idSpace", ID_SPACE_SERVER)
    }.toString()

    /**
     * Converts an old index's TDLib message ids to server ids, once. The whole index must be
     * TDLib-shaped for that: every positive id is a multiple of 2^20 (a TDLib id). One ordinary
     * server id proves the index is already in the shared space, so nothing is divided: a
     * genuine server id that happens to be a multiple of 2^20 must survive, and Windows
     * dropping the marker must not make this run again and corrupt it.
     */
    fun migrateIdSpace(): DriveIndex {
        if (idSpace == ID_SPACE_SERVER) return this
        val ids = buildList {
            entries.forEach { entry ->
                add(entry.msgId)
                entry.thumbMsgId?.let { add(it) }
                entry.parts.forEach { add(it.msgId) }
            }
        }.filter { it > 0 }
        val tdlibShaped = ids.isNotEmpty() &&
            ids.all { it % TD_SERVER_ID_MULTIPLIER == 0L } &&
            ids.any { it >= TD_SERVER_ID_MULTIPLIER }
        if (!tdlibShaped) {
            // Nothing is TDLib-shaped: the ids are already server ids and only the marker was
            // lost. Claiming it back stops this check from running on every load.
            return copy(idSpace = ID_SPACE_SERVER)
        }
        fun migrate(id: Long): Long =
            if (id > 0) id / TD_SERVER_ID_MULTIPLIER else id
        val migratedEntries = entries.map { entry ->
            val parts = entry.parts.map { it.copy(msgId = migrate(it.msgId)) }
            entry.copy(
                // The entry's id is its first part's by convention: keep them consistent.
                id = if (parts.isNotEmpty()) "m${parts.first().msgId}" else entry.id,
                msgId = migrate(entry.msgId),
                thumbMsgId = entry.thumbMsgId?.let(::migrate)?.takeIf { it > 0 },
                parts = parts,
            )
        }
        return copy(idSpace = ID_SPACE_SERVER, entries = migratedEntries)
    }

    companion object {
        fun parse(raw: String): DriveIndex? = runCatching {
            val root = JSONObject(raw)
            DriveIndex(
                version = root.optInt("version", 1),
                rev = root.optLong("rev", 0L),
                updatedAt = root.optLong("updatedAt", 0L),
                entries = root.optJSONArray("entries").objects { DriveEntry.fromJson(it) },
                tags = root.optJSONArray("tags").objects { DriveTag.fromJson(it) },
                folders = root.optJSONArray("folders").objects { DriveFolder.fromJson(it) },
                // A missing marker (or an unknown one) means "migrate on load".
                idSpace = if (root.optString("idSpace", "") == ID_SPACE_SERVER) {
                    ID_SPACE_SERVER
                } else {
                    ID_SPACE_LEGACY
                },
            )
        }.getOrNull()
    }
}

private inline fun <T> JSONArray?.objects(parse: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val out = mutableListOf<T>()
    for (i in 0 until length()) {
        optJSONObject(i)?.let { out += parse(it) }
    }
    return out
}

data class DriveEntry(
    val id: String,
    val folder: String,
    val name: String,
    val mime: String,
    val kind: String,
    val size: Long,
    val msgId: Long,
    val thumbMsgId: Long? = null,
    val createdAt: Long,
    val modifiedAt: Long,
    val deleted: Boolean = false,
    /**
     * The messages that make up the file, in order. A file above Telegram's per-file limit is
     * sent as several documents (1.9 GB each); [msgId] is always the first part's message id.
     * Empty for entries written before parts existed: then the entry is one part of [size].
     */
    val parts: List<DrivePart> = emptyList(),
    /**
     * Windows also stores the pixel size and any JSON keys this app does not model. Both are
     * kept verbatim so a merge here never rewrites (and loses) them on the other device.
     */
    val width: Int = 0,
    val height: Int = 0,
    val extras: Map<String, String> = emptyMap(),
    /** When the file itself was last changed, not when it was uploaded; 0 when unknown. */
    val fileModifiedAt: Long = 0,
) {
    /** The parts to use, treating an older entry with no parts as a single one. */
    fun effectiveParts(): List<DrivePart> {
        val stored = parts.ifEmpty { listOf(DrivePart(msgId, size)) }
        return if (stored.size == 1 && stored[0].size <= 0 && size > 0) {
            listOf(DrivePart(stored[0].msgId, size))
        } else {
            stored
        }
    }

    fun totalPartSize(): Long = effectiveParts().sumOf { it.size }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("folder", folder)
        put("name", name)
        put("mime", mime)
        put("kind", kind)
        put("size", size)
        put("msgId", msgId)
        put("thumbMsgId", thumbMsgId ?: JSONObject.NULL)
        put("createdAt", createdAt)
        put("modifiedAt", modifiedAt)
        put("deleted", deleted)
        put("parts", JSONArray(parts.map { it.toJson() }))
        if (width > 0) put("width", width)
        if (height > 0) put("height", height)
        if (fileModifiedAt > 0) put("fileModifiedAt", fileModifiedAt)
        // Written back exactly as read (string, number, object…), so nothing is lost.
        extras.forEach { (key, value) -> put(key, decodeJsonValue(value)) }
    }

    companion object {
        private val KNOWN_KEYS = setOf(
            "id", "folder", "name", "mime", "kind", "size", "msgId", "thumbMsgId",
            "createdAt", "modifiedAt", "deleted", "parts", "width", "height",
            "fileModifiedAt",
        )

        fun fromJson(obj: JSONObject) = DriveEntry(
            id = obj.optString("id"),
            folder = obj.optString("folder"),
            name = obj.optString("name"),
            mime = obj.optString("mime"),
            kind = obj.optString("kind"),
            size = obj.optLong("size", 0L),
            msgId = obj.optLong("msgId", 0L),
            // 0 means "no thumbnail", the same as a missing field.
            thumbMsgId = if (obj.isNull("thumbMsgId")) null else obj.optLong("thumbMsgId", 0L).takeIf { it > 0 },
            createdAt = obj.optLong("createdAt", 0L),
            modifiedAt = obj.optLong("modifiedAt", 0L),
            deleted = obj.optBoolean("deleted", false),
            parts = obj.optJSONArray("parts").objects { DrivePart.fromJson(it) },
            width = obj.optInt("width", 0),
            height = obj.optInt("height", 0),
            fileModifiedAt = obj.optLong("fileModifiedAt", 0L),
            extras = obj.keys().asSequence()
                .filter { it !in KNOWN_KEYS }
                .associateWith { encodeJsonValue(obj.get(it)) },
        )
    }
}

/** A JSON value as text, keeping strings quoted (`"x"`) and everything else as JSON. */
private fun encodeJsonValue(value: Any?): String = when (value) {
    null -> "null"
    is String -> buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
    else -> value.toString()
}

/** Parses back [encodeJsonValue]'s text (wrapped so any JSON value type is accepted). */
private fun decodeJsonValue(encoded: String): Any? =
    JSONObject("{\"v\":$encoded}").get("v")

/** One message of a (possibly split) file: its message id and its byte size. */
data class DrivePart(val msgId: Long, val size: Long) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("msgId", msgId)
        put("size", size)
    }

    companion object {
        fun fromJson(obj: JSONObject) = DrivePart(
            msgId = obj.optLong("msgId", 0L),
            size = obj.optLong("size", 0L),
        )
    }
}

/** A stretch of a file: which part holds it, and where inside that part it starts. */
data class PartSlice(
    val part: DrivePart,
    val partOffset: Long,
    val length: Long,
    val globalOffset: Long,
)

/**
 * Maps a global byte range of [entry] onto its parts, using each part's size (the contract
 * Windows and Android share). A part with an unknown size is treated as the rest of the file.
 */
fun DriveEntry.partSlices(start: Long = 0L, length: Long = Long.MAX_VALUE): List<PartSlice> {
    val parts = effectiveParts()
    val slices = mutableListOf<PartSlice>()
    var partStart = 0L
    var wanted = length
    for ((index, part) in parts.withIndex()) {
        val partSize = when {
            part.size > 0 -> part.size
            index == parts.lastIndex -> Long.MAX_VALUE - partStart
            else -> 0L
        }
        val partEnd = partStart + partSize
        if (partEnd > start && partSize > 0) {
            val from = (start - partStart).coerceIn(0L, partSize)
            val available = partSize - from
            val take = minOf(available, wanted)
            if (take > 0) {
                slices += PartSlice(part, from, take, partStart + from)
                wanted -= take
            }
        }
        partStart = partEnd
        if (wanted <= 0) break
    }
    return slices
}

data class DriveTag(
    val id: String,
    val name: String,
    val mediaIds: List<String> = emptyList(),
    val folderPaths: List<String> = emptyList(),
    val createdAt: Long,
    val modifiedAt: Long,
    val deleted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("mediaIds", JSONArray(mediaIds))
        put("folderPaths", JSONArray(folderPaths))
        put("createdAt", createdAt)
        put("modifiedAt", modifiedAt)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(obj: JSONObject) = DriveTag(
            id = obj.optString("id"),
            name = obj.optString("name"),
            mediaIds = obj.optJSONArray("mediaIds").strings(),
            folderPaths = obj.optJSONArray("folderPaths").strings(),
            createdAt = obj.optLong("createdAt", 0L),
            modifiedAt = obj.optLong("modifiedAt", 0L),
            deleted = obj.optBoolean("deleted", false),
        )
    }
}

data class DriveFolder(
    val path: String,
    val createdAt: Long,
    val modifiedAt: Long,
    val deleted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("path", path)
        put("createdAt", createdAt)
        put("modifiedAt", modifiedAt)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(obj: JSONObject) = DriveFolder(
            path = obj.optString("path"),
            createdAt = obj.optLong("createdAt", 0L),
            modifiedAt = obj.optLong("modifiedAt", 0L),
            deleted = obj.optBoolean("deleted", false),
        )
    }
}

/** Tombstones stay this long so a delete still wins over an older copy on another device. */
const val TOMBSTONE_TTL_MS: Long = 30L * 24 * 60 * 60 * 1000

/**
 * Keeps the newest version of every entry, tag and folder (Windows' merge: the remote wins
 * only when it is strictly newer; on an equal `modifiedAt` a deleted tombstone wins over a
 * live item, so both devices pick the same copy, and otherwise the local copy is kept), then
 * drops tombstones older than 30 days. `rev`/`updatedAt` advance to the larger of the two.
 */
fun mergeIndex(
    local: DriveIndex,
    remote: DriveIndex,
    nowMs: Long = System.currentTimeMillis(),
): DriveIndex {
    // Both sides are in server ids before they are compared: an old TDLib-id index and a
    // Windows one would otherwise look like different files (and merge into duplicates).
    val safeLocal = local.migrateIdSpace()
    val safeRemote = remote.migrateIdSpace()
    val cutoff = nowMs - TOMBSTONE_TTL_MS
    fun <T> mergeBy(
        localItems: List<T>,
        remoteItems: List<T>,
        key: (T) -> String,
        modified: (T) -> Long,
        deleted: (T) -> Boolean,
    ): List<T> {
        val merged = LinkedHashMap<String, T>()
        localItems.forEach { merged[key(it)] = it }
        remoteItems.forEach { item ->
            val current = merged[key(item)]
            val takeRemote = current == null ||
                modified(item) > modified(current) ||
                // A tie must resolve the same way on both devices, or they would keep
                // different copies and diverge forever: the tombstone wins.
                (modified(item) == modified(current) && deleted(item) && !deleted(current))
            if (takeRemote) merged[key(item)] = item
        }
        return merged.values.toList()
    }

    // A tag or folder record is a label/tree node: losing it loses what it groups, so it
    // outlives the tombstone window while a media entry (which is also deleted in Telegram)
    // does not need to.
    val entries = mergeBy(
        safeLocal.entries, safeRemote.entries, { it.id }, { it.modifiedAt }, { it.deleted },
    ).filter { !it.deleted || it.modifiedAt >= cutoff }
    val tags = mergeBy(
        safeLocal.tags, safeRemote.tags, { it.id }, { it.modifiedAt }, { it.deleted },
    )
    val folders = mergeBy(
        safeLocal.folders, safeRemote.folders, { it.path }, { it.modifiedAt }, { it.deleted },
    )
    return DriveIndex(
        version = maxOf(safeLocal.version, safeRemote.version).coerceAtLeast(1),
        rev = maxOf(safeLocal.rev, safeRemote.rev),
        updatedAt = maxOf(safeLocal.updatedAt, safeRemote.updatedAt),
        entries = entries,
        tags = tags,
        folders = folders,
        idSpace = ID_SPACE_SERVER,
    )
}

/**
 * Drops media tombstones past their 30-day life (they are only kept to out-vote other
 * devices). Deleted tags and folders are kept, like in [mergeIndex]: a restored library must
 * still know every tag and folder.
 */
fun DriveIndex.pruneTombstones(nowMs: Long = System.currentTimeMillis()): DriveIndex {
    val cutoff = nowMs - TOMBSTONE_TTL_MS
    return copy(entries = entries.filter { !it.deleted || it.modifiedAt >= cutoff })
}

// ── Folder paths ─────────────────────────────────────────────────────────────────────────────
// The same shape Windows uses: always rooted, "/" for the top, no trailing slash.

fun hostFolder(path: String): String {
    val trimmed = path.trim().trimEnd('/')
    return if (trimmed.isEmpty()) "/" else if (trimmed.startsWith("/")) trimmed else "/$trimmed"
}

fun parentFolder(path: String): String {
    val normalized = hostFolder(path)
    if (normalized == "/") return "/"
    val cut = normalized.lastIndexOf('/')
    return if (cut <= 0) "/" else normalized.substring(0, cut)
}

fun joinFolder(base: String, name: String): String {
    val root = hostFolder(base)
    val child = name.trim().trim('/')
    return when {
        child.isEmpty() -> root
        root == "/" -> "/$child"
        else -> "$root/$child"
    }
}

fun folderParts(path: String): List<String> =
    hostFolder(path).split('/').filter { it.isNotEmpty() }

/**
 * The order a Local folder shows its files in: by name, numbers counted as numbers. Upload
 * times say nothing about it, and a merge may hand the entries over in any order.
 */
fun List<DriveEntry>.inLocalOrder(): List<DriveEntry> =
    sortedWith { a, b -> naturalCompare(a.name, b.name).takeIf { it != 0 } ?: a.id.compareTo(b.id) }

/** All folders directly under [path], from folder records and from where files live. */
fun folderChildren(index: DriveIndex, path: String): List<String> {
    val base = hostFolder(path)
    val found = java.util.TreeSet<String>(::naturalCompare)
    val all = index.folders.filter { !it.deleted }.map { it.path } +
        index.entries.filter { !it.deleted }.map { it.folder }
    for (raw in all) {
        val folder = hostFolder(raw)
        if (folder == base) continue
        val prefix = if (base == "/") "/" else "$base/"
        if (!folder.startsWith(prefix)) continue
        val rest = folder.substring(prefix.length)
        val child = rest.substringBefore('/')
        if (child.isNotEmpty()) found += joinFolder(base, child)
    }
    return found.toList()
}

/** Adds every missing parent record for [path] (Windows' ensureFolder). */
fun DriveIndex.ensureFolder(path: String, nowMs: Long = System.currentTimeMillis()): DriveIndex {
    val normalized = hostFolder(path)
    if (normalized == "/") return this
    val missing = mutableListOf<DriveFolder>()
    var current = ""
    for (part in folderParts(normalized)) {
        current = "$current/$part"
        if (folders.none { it.path == current && !it.deleted }) {
            missing += DriveFolder(current, nowMs, nowMs, deleted = false)
        }
    }
    return if (missing.isEmpty()) this else copy(folders = folders + missing, updatedAt = nowMs)
}

/**
 * Tombstones the entries in [ids] and everything inside [folderPaths] (files and subfolders).
 * Returns the new index and the entries that were removed, whose messages must be deleted.
 */
fun DriveIndex.tombstone(
    ids: Set<String>,
    folderPaths: Set<String>,
    nowMs: Long = System.currentTimeMillis(),
): Pair<DriveIndex, List<DriveEntry>> {
    val roots = folderPaths.map { hostFolder(it) }.filter { it != "/" }
    fun inside(path: String): Boolean {
        val folder = hostFolder(path)
        return roots.any { folder == it || folder.startsWith("$it/") }
    }
    val removed = entries.filter { !it.deleted && (it.id in ids || inside(it.folder)) }
    val removedIds = removed.mapTo(HashSet()) { it.id }
    val nextEntries = entries.map {
        if (it.id in removedIds) it.copy(deleted = true, modifiedAt = nowMs) else it
    }
    // A folder that exists only because files live in it still needs a tombstone record, or a
    // device with an older copy would bring its record back.
    val known = folders.mapTo(HashSet()) { hostFolder(it.path) }
    val nextFolders = folders.map {
        if (inside(it.path)) it.copy(deleted = true, modifiedAt = nowMs) else it
    } + roots.filter { it !in known }.map { DriveFolder(it, nowMs, nowMs, deleted = true) }
    return copy(entries = nextEntries, folders = nextFolders, updatedAt = nowMs) to removed
}

/**
 * The files that can stand for [folder] on its card, best first: its own files before those of
 * its subfolders, by name. [kind] limits them to the tab being looked at.
 */
fun folderCoverCandidates(index: DriveIndex, folder: String, kind: String? = null): List<DriveEntry> {
    val base = hostFolder(folder)
    val prefix = if (base == "/") "/" else "$base/"
    return index.entries
        .filter {
            val at = hostFolder(it.folder)
            !it.deleted && (at == base || at.startsWith(prefix)) && (kind == null || it.kind == kind)
        }
        .inLocalOrder()
        .sortedBy { hostFolder(it.folder) != base }
}

/**
 * The folders a Photos or Videos tab lists under [path]: those holding something of that [kind],
 * and empty ones. The grid and "Select all" must agree on this, or a hidden folder gets deleted.
 */
fun folderChildrenOfKind(index: DriveIndex, path: String, kind: String): List<String> =
    folderChildren(index, path).filter { child ->
        val inside = index.entries.filter {
            !it.deleted && (hostFolder(it.folder) == child || hostFolder(it.folder).startsWith("$child/"))
        }
        inside.isEmpty() || inside.any { it.kind == kind }
    }

// ── File kinds ───────────────────────────────────────────────────────────────────────────────

/** The kind/mime pair Windows stores, decided from the file name. */
fun kindAndMime(name: String): Pair<String, String> {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg" -> "image" to "image/jpeg"
        "png" -> "image" to "image/png"
        "gif" -> "image" to "image/gif"
        "webp" -> "image" to "image/webp"
        "bmp" -> "image" to "image/bmp"
        "tif", "tiff" -> "image" to "image/tiff"
        "heic" -> "image" to "image/heic"
        "mp4", "m4v" -> "video" to "video/mp4"
        "webm" -> "video" to "video/webm"
        "mkv" -> "video" to "video/x-matroska"
        "mov" -> "video" to "video/quicktime"
        "avi" -> "video" to "video/x-msvideo"
        "3gp" -> "video" to "video/3gpp"
        "mp3" -> "audio" to "audio/mpeg"
        "pdf" -> "file" to "application/pdf"
        "zip" -> "file" to "application/zip"
        "apk" -> "file" to "application/vnd.android.package-archive"
        else -> "file" to "application/octet-stream"
    }
}

/** Strips anything a file system or Telegram could choke on, keeping the extension. */
fun sanitizeFileName(name: String): String {
    val cleaned = name.map { c ->
        if (c.isLetterOrDigit() || c in ".-_ ") c else '_'
    }.joinToString("").trim().trim('.').ifEmpty { "file" }
    return cleaned.take(120)
}

/** "12.3 MB" style size for the TeleDrive cache, shared by the screen and Settings. */
fun formatDriveSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0 || value >= 10) {
        "${value.roundToInt()} ${units[unit]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}

private fun JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    val out = mutableListOf<String>()
    for (i in 0 until length()) {
        val value = optString(i)
        if (value.isNotEmpty()) out += value
    }
    return out
}
