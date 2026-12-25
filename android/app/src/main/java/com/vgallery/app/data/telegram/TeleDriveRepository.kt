package com.vgallery.app.data.telegram

import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.runBlocking
import android.media.MediaDataSource
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.vgallery.app.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** What an upload or download is doing right now (shown as a thin bar in the UI). */
data class TeleDriveProgress(
    val phase: String,
    val name: String,
    val done: Long,
    val total: Long,
)

/**
 * TeleDrive: the Telegram-backed library.
 *
 * One broadcast channel ("VGallery Drive") holds the media as documents and a pinned JSON
 * index; the index is the source of truth for folders, tags and file metadata, so Windows and
 * Android signed into the same account see the same library. Both sides merge the index by
 * `modifiedAt` per id, so a change made on either appears on the other within one poll.
 *
 * Files larger than Telegram's 2 GB per-file limit are sent as several parts (1.9 GB each) and
 * stitched back together on download: [DriveEntry.parts] maps global offsets to messages.
 */
@Singleton
class TeleDriveRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: TelegramClient,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val indexMutex = Mutex()
    private val uploadMutex = Mutex()
    private val channelMutex = Mutex()
    private val indexFile = File(context.filesDir, "telegram/index.json")
    private val channelFile = File(context.filesDir, "telegram/channel.json")
    private val uploadDir = File(context.cacheDir, "teldrive-upload")
    private val mediaDir = File(context.cacheDir, "teldrive-media")
    private val thumbDir = File(context.cacheDir, "teldrive-thumbs")
    private val thumbLocks = ConcurrentHashMap<String, Mutex>()

    /** Index message ids already merged into the local index this session (never re-downloaded). */
    private val mergedIndexMessages = ConcurrentHashMap.newKeySet<Long>()

    @Volatile
    private var chatId: Long? = null

    @Volatile
    private var indexMessageId: Long? = null

    private val _index = MutableStateFlow(readLocalIndex())
    val index: StateFlow<DriveIndex> = _index.asStateFlow()

    private val _channelTitle = MutableStateFlow<String?>(null)
    val channelTitle: StateFlow<String?> = _channelTitle.asStateFlow()

    private val _progress = MutableStateFlow<TeleDriveProgress?>(null)
    val progress: StateFlow<TeleDriveProgress?> = _progress.asStateFlow()

    /** A non-fatal problem worth showing (the index saved but could not be pinned). */
    private val _indexWarning = MutableStateFlow<String?>(null)
    val indexWarning: StateFlow<String?> = _indexWarning.asStateFlow()

    fun clearIndexWarning() {
        _indexWarning.value = null
    }

    private val _cacheSize = MutableStateFlow(0L)
    val cacheSize: StateFlow<Long> = _cacheSize.asStateFlow()

    /** Bumped when the cache is cleared, so every thumbnail reloads on the next render. */
    private val _cacheGeneration = MutableStateFlow(0)
    val cacheGeneration: StateFlow<Int> = _cacheGeneration.asStateFlow()

    init {
        scope.launch { refreshCacheSize() }
        // One-time: write the server-id migration of an index left by an older build back
        // to disk, so it never runs again.
        scope.launch { persistIdSpaceMigration() }
        // A new login (or a sign-out) belongs to a different session: forget the channel.
        scope.launch {
            client.authState.collect { state ->
                when (state) {
                    is TelegramClient.AuthState.WaitPhoneNumber,
                    is TelegramClient.AuthState.LoggingOut,
                    is TelegramClient.AuthState.Closed,
                    -> {
                        if (state is TelegramClient.AuthState.LoggingOut) {
                            withContext(Dispatchers.IO) { runCatching { channelFile.delete() } }
                        }
                        chatId = null
                        indexMessageId = null
                        mergedIndexMessages.clear()
                        _channelTitle.value = null
                    }
                    else -> Unit
                }
            }
        }
    }

    /**
     * Persists the id-space migration of [readLocalIndex] under the index lock, so it can
     * never overwrite a newer index another coroutine saved in the meantime.
     */
    private suspend fun persistIdSpaceMigration() {
        runCatching {
            indexMutex.withLock {
                val raw = withContext(Dispatchers.IO) {
                    runCatching { indexFile.readText() }.getOrNull()
                } ?: return@withLock
                val parsed = DriveIndex.parse(raw) ?: return@withLock
                if (parsed.idSpace == ID_SPACE_SERVER) return@withLock
                val migrated = parsed.migrateIdSpace()
                withContext(Dispatchers.IO) { writeLocalIndex(migrated) }
            }
        }
    }

    // ── The storage channel ────────────────────────────────────────────────────────────────

    /**
     * Finds "VGallery Drive", creating it only when it really does not exist, and returns its
     * chat id. A channel is never created while the chat list may simply not be loaded yet (a
     * fresh login, a slow connection): that made a second, empty "VGallery Drive" that the
     * other device never saw, so nothing synced.
     */
    suspend fun ensureChannel(): Long {
        if (client.authState.value !is TelegramClient.AuthState.Ready) {
            throw IllegalStateException("Connect your Telegram account first.")
        }
        chatId?.let { return it }
        // Serialized: concurrent thumbnails must not each create their own channel.
        return channelMutex.withLock {
            chatId?.let { return@withLock it }
            val me = client.currentUserId()
            var chat = client.findChannel(CHANNEL_TITLE, INDEX_FILE_NAME)
            if (chat == null) chat = savedChannel(me)
            if (chat == null) {
                // Not found: wait for a real connection and look once more before creating.
                if (!client.awaitConnected(CONNECT_WAIT_MS)) {
                    throw IllegalStateException("Telegram is not connected")
                }
                delay(RECHECK_DELAY_MS)
                chat = client.findChannel(CHANNEL_TITLE, INDEX_FILE_NAME)
            }
            val resolved = chat ?: client.createChannel(CHANNEL_TITLE, CHANNEL_ABOUT)
            chatId = resolved.id
            _channelTitle.value = resolved.title
            withContext(Dispatchers.IO) { runCatching { saveChannelChoice(resolved.id, me) } }
            resolved.id
        }
    }

    /** The channel remembered from an earlier run, if this account can still open it. */
    private suspend fun savedChannel(userId: Long?): TdApi.Chat? {
        val raw = withContext(Dispatchers.IO) {
            runCatching { channelFile.readText() }.getOrNull()
        } ?: return null
        val saved = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return null
        if (userId != null && saved.optLong("userId", 0L) != userId) return null
        val chat = runCatching { client.getChat(saved.optLong("chatId", 0L)) }.getOrNull() ?: return null
        return chat.takeIf { it.title == CHANNEL_TITLE && it.type is TdApi.ChatTypeSupergroup }
    }

    private fun saveChannelChoice(chat: Long, userId: Long?) {
        channelFile.parentFile?.mkdirs()
        channelFile.writeText(
            org.json.JSONObject().put("chatId", chat).put("userId", userId ?: 0L).toString(),
        )
    }

    // ── Cache ─────────────────────────────────────────────────────────────────────────────

    /** Re-measures the downloaded media and thumbnail folders. */
    suspend fun refreshCacheSize() {
        _cacheSize.value = runCatching {
            withContext(Dispatchers.IO) { directorySize(mediaDir) + directorySize(thumbDir) }
        }.getOrDefault(_cacheSize.value)
    }

    /**
     * Deletes the downloaded media and thumbnails only. The TeleDrive index (in filesDir) and
     * everything stored in Telegram stay; thumbnails simply download again when next shown.
     */
    suspend fun clearCache() {
        withContext(Dispatchers.IO) {
            runCatching {
                mediaDir.deleteRecursively()
                thumbDir.deleteRecursively()
                mediaDir.mkdirs()
                thumbDir.mkdirs()
            }
        }
        _cacheSize.value = 0L
        _cacheGeneration.value += 1
    }

    private fun directorySize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    // ── The shared index ───────────────────────────────────────────────────────────────────

    /**
     * Reads the index: the local cache merged with the newest copy in the channel.
     * [force] re-downloads even if the pinned index message has not changed.
     */
    suspend fun loadIndex(force: Boolean = false): DriveIndex = indexMutex.withLock {
        val chat = ensureChannel()
        val message = client.newestIndexMessage(chat, INDEX_FILE_NAME)
        if (message != null && (force || message.id != indexMessageId)) {
            val remote = downloadIndex(message)
            if (remote != null) {
                // A fresh install only has an empty local index; merging the channel's copy
                // back in restores every folder, file and tag.
                val merged = mergeIndex(_index.value, remote)
                withContext(Dispatchers.IO) { writeLocalIndex(merged) }
                _index.value = merged
                indexMessageId = message.id
                // Older installs uploaded without pinning: pin the copy we found (best effort).
                if (!message.isPinned) runCatching { client.pinMessage(chat, message.id) }
            }
        }
        _index.value
    }

    /**
     * Keeps the index in sync while the screen is visible: a poll every [intervalMs], plus an
     * immediate refresh the moment Telegram reports a new index document in the channel (the
     * channel is "opened" so TDLib receives its updates live). Repeated failures surface in
     * [indexWarning] instead of leaving the screen silently stale.
     */
    fun pollIndex(intervalMs: Long = POLL_INTERVAL_MS): Flow<DriveIndex> = flow {
        val trigger = Channel<Unit>(Channel.CONFLATED)
        coroutineScope {
            val watcher = launch {
                client.incomingMessages.collect { message ->
                    if (message.chatId == chatId && message.documentFileName() == INDEX_FILE_NAME) {
                        trigger.trySend(Unit)
                    }
                }
            }
            var opened: Long? = null
            var failures = 0
            try {
                while (currentCoroutineContext().isActive) {
                    val result = runCatching { loadIndex() }
                    result.onSuccess {
                        failures = 0
                        clearSyncWarning()
                    }.onFailure { error ->
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        failures++
                        // Not signed in is a state, not a sync failure: the screen already
                        // asks the user to connect.
                        val signedIn = client.authState.value is TelegramClient.AuthState.Ready
                        if (signedIn && failures >= SYNC_FAILURES_BEFORE_WARNING) {
                            raiseSyncWarning("TeleDrive can't sync: ${error.message ?: "unknown error"}")
                        }
                    }
                    val current = chatId
                    if (current != null && current != opened) {
                        opened?.let { client.closeChat(it) }
                        client.openChat(current)
                        opened = current
                    }
                    emit(result.getOrDefault(_index.value))
                    // A failing sync retries sooner than a healthy one polls.
                    val wait = if (result.isSuccess) intervalMs else RETRY_INTERVAL_MS
                    withTimeoutOrNull(wait) { trigger.receive() }
                }
            } finally {
                watcher.cancel()
                withContext(NonCancellable) { opened?.let { client.closeChat(it) } }
            }
        }
    }.conflate()

    @Volatile
    private var syncWarningActive = false

    private fun raiseSyncWarning(text: String) {
        syncWarningActive = true
        _indexWarning.value = text
    }

    /** Clears only a warning the sync itself raised; a pin warning stays until dismissed. */
    private fun clearSyncWarning() {
        if (syncWarningActive) {
            syncWarningActive = false
            _indexWarning.value = null
        }
    }

    /**
     * Merges the channel's recent copies, bumps the revision, uploads and pins the index.
     * Every recent copy is merged, not only the newest: an upload from another device that a
     * later one superseded still holds changes this device has not seen.
     *
     * Pinning is what makes [loadIndex] find it instantly on a fresh install, so it is retried
     * and verified; older index messages are deleted only once the new pin is confirmed, so a
     * failed pin never loses a copy whose content was not merged.
     */
    suspend fun saveIndex(index: DriveIndex): DriveIndex = indexMutex.withLock {
        val chat = ensureChannel()
        // Merged with the library as it is now, so a delete made while an upload batch was
        // running is not undone by that batch's final save.
        var next = mergeIndex(index, _index.value)
        var mergedRev = 0L
        for (message in client.indexMessages(chat, INDEX_FILE_NAME, INDEX_MESSAGES_TO_MERGE)) {
            // Its content is already in the local index: download it only once per session.
            if (message.id in mergedIndexMessages) continue
            val remote = runCatching { downloadIndex(message) }.getOrNull() ?: continue
            mergedIndexMessages += message.id
            mergedRev = maxOf(mergedRev, remote.rev)
            next = mergeIndex(next, remote)
        }
        // The revision is one past the merged maximum, so every device sees a new number.
        val revision = maxOf(next.rev, mergedRev) + 1
        next = next.pruneTombstones().copy(
            version = next.version.coerceAtLeast(1),
            rev = revision,
            updatedAt = System.currentTimeMillis(),
        )
        val temp = withContext(Dispatchers.IO) {
            uploadDir.mkdirs()
            writeLocalIndex(next)
            File(uploadDir, INDEX_FILE_NAME).apply { writeText(next.toJson()) }
        }
        // The local copy is the merged truth even if the upload below fails; the next save
        // merges it back and tries again.
        _index.value = next
        val message = try {
            client.sendDocument(chat, temp, INDEX_CAPTION)
        } finally {
            withContext(Dispatchers.IO) { temp.delete() }
        }
        val pinned = pinIndex(chat, message.id)
        val previous = indexMessageId
        indexMessageId = message.id
        if (pinned) {
            // The new copy is pinned and verified: every older merged copy is redundant now.
            val toDelete = (mergedIndexMessages + listOfNotNull(previous))
                .filter { it != message.id }
                .distinct()
            if (toDelete.isNotEmpty()) {
                val deleted = runCatching {
                    client.deleteMessages(chat, toDelete.toLongArray())
                }.isSuccess
                // Only forget them once they are gone; otherwise the next save retries.
                if (deleted) mergedIndexMessages.removeAll(toDelete.toSet())
            }
        }
        next
    }

    /**
     * Pins the index message and verifies it (GetChatPinnedMessage), retrying a few times.
     * Returns whether the pin is confirmed. An unverified pin is reported in [indexWarning]:
     * the index itself is safe, but a fresh install would have to scan the whole channel
     * history to find it.
     */
    private suspend fun pinIndex(chatId: Long, messageId: Long): Boolean {
        repeat(PIN_ATTEMPTS) { attempt ->
            val sent = runCatching { client.pinMessage(chatId, messageId) }.isSuccess
            // TDLib answers PinChatMessage only once the server accepted it. GetChatPinnedMessage
            // can still return the previous pin for a moment, so a clean send is a confirmed pin.
            if (sent) return true
            if (attempt < PIN_ATTEMPTS - 1) delay(PIN_RETRY_MS)
        }
        _indexWarning.value =
            "The index was saved, but Telegram did not confirm pinning it. " +
                "A new install may not find the library until it is pinned again."
        return false
    }

    private suspend fun downloadIndex(message: TdApi.Message?): DriveIndex? {
        if (message == null) return null
        val file = message.media()?.file ?: return null
        val local = client.download(file)
            ?: throw IllegalStateException("The TeleDrive index could not be downloaded from Telegram.")
        val parsed = withContext(Dispatchers.IO) { DriveIndex.parse(local.readText()) }
        if (parsed == null) {
            // One banner, not one per poll: a StateFlow only emits when the value changes.
            _indexWarning.value = "A TeleDrive index from another device could not be read."
            return null
        }
        return parsed.migrateIdSpace()
    }

    // ── Browsing ──────────────────────────────────────────────────────────────────────────

    /** Live entries of one folder, optionally of one kind ("image"/"video") and one tag. */
    fun entries(folder: String, kind: String? = null, tagId: String? = null): List<DriveEntry> {
        val current = _index.value
        val tagIds = tagId?.let { id ->
            current.tags.firstOrNull { it.id == id && !it.deleted }?.mediaIds?.toSet()
        }
        return current.entries
            .filter { !it.deleted }
            // One tile per id: a duplicated id would crash the lazy grid's key check.
            .distinctBy { it.id }
            .filter { kind == null || it.kind == kind }
            .filter { hostFolder(it.folder) == hostFolder(folder) }
            .filter { tagIds == null || it.id in tagIds }
            .inLocalOrder()
    }

    fun subfolders(folder: String): List<String> = folderChildren(_index.value, folder)

    // ── Uploading ─────────────────────────────────────────────────────────────────────────

    /** Uploads picked documents into [folder]. */
    suspend fun uploadUris(uris: List<Uri>, folder: String): DriveIndex {
        val jobs = uris.map { uri ->
            UploadJob(uri = uri, name = displayName(uri) ?: "file", folder = hostFolder(folder))
        }
        return uploadJobs(jobs)
    }

    /** Walks a picked folder tree and uploads every file, keeping the tree's folders. */
    suspend fun uploadFolder(treeUri: Uri, folder: String): DriveIndex {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val rootName = treeDisplayName(treeUri) ?: "Folder"
        val root = joinFolder(folder, rootName)
        val flat = mutableListOf<Pair<Uri, String>>()
        withContext(Dispatchers.IO) {
            collectTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri), "", flat)
        }
        val jobs = flat.map { (uri, relative) ->
            UploadJob(
                uri = uri,
                name = displayName(uri) ?: "file",
                folder = if (relative.isEmpty()) root else joinFolder(root, relative),
            )
        }
        return uploadJobs(jobs)
    }

    private data class UploadJob(val uri: Uri, val name: String, val folder: String)

    /**
     * Uploads one batch at a time: [_progress] and the index it edits are single values, so two
     * concurrent batches would overwrite each other's progress and upload order.
     */
    private suspend fun uploadJobs(jobs: List<UploadJob>): DriveIndex = uploadMutex.withLock {
        if (jobs.isEmpty()) return _index.value
        val chat = ensureChannel()
        var index = loadIndex()
        var changed = false
        var failure: Throwable? = null
        try {
            jobs.forEachIndexed { position, job ->
                _progress.value = TeleDriveProgress(
                    phase = "Uploading",
                    name = job.name,
                    done = position.toLong(),
                    total = jobs.size.toLong(),
                )
                val temp = withContext(Dispatchers.IO) { copyToUploadDir(job.uri, job.name) }
                    ?: return@forEachIndexed
                try {
                    index = index.ensureFolder(job.folder)
                    val entry = uploadEntry(chat, temp, job.name, hostFolder(job.folder))
                        .copy(fileModifiedAt = withContext(Dispatchers.IO) { fileModifiedAt(job.uri) })
                    index = index.withUploaded(entry)
                    changed = true
                    // Show the file in the library right away: the tab must not stay empty
                    // until the whole batch (and the index upload) has finished. The batch's
                    // final saveIndex still merges and publishes it.
                    _index.value = mergeIndex(_index.value, index)
                } catch (t: Throwable) {
                    failure = failure ?: t
                } finally {
                    withContext(Dispatchers.IO) { temp.delete() }
                }
            }
        } finally {
            _progress.value = null
        }
        if (changed) index = saveIndex(index)
        failure?.let { throw it }
        return index
    }

    /**
     * Sends one file as one or more documents (1.9 GB parts above Telegram's 2 GB limit),
     * plus a thumbnail, and returns the index entry. `msgId` is the first part's message id.
     */
    private suspend fun uploadEntry(
        chatId: Long,
        source: File,
        name: String,
        folder: String,
    ): DriveEntry {
        val total = source.length()
        val partCount = if (total <= MAX_PART_BYTES) 1 else ((total + MAX_PART_BYTES - 1) / MAX_PART_BYTES).toInt()
        val parts = mutableListOf<DrivePart>()
        var offset = 0L
        for (number in 1..partCount) {
            val length = minOf(MAX_PART_BYTES, total - offset)
            val partFile = if (partCount == 1) source else withContext(Dispatchers.IO) {
                uploadDir.mkdirs()
                File(uploadDir, "part-${System.nanoTime()}-$number-${sanitizeFileName(name)}").also {
                    copyRange(source, offset, length, it)
                }
            }
            try {
                val folderLabel = folder.trimEnd('/')
                val caption = if (partCount == 1) {
                    "#vgallery $folderLabel/$name"
                } else {
                    "#vgallery $folderLabel/$name (part $number/$partCount)"
                }
                // Documents keep the original bytes; Telegram never recompresses
                // them (photo/video media messages would be re-encoded).
                val message = client.sendDocument(chatId, partFile, caption)
                // The shared index stores the server id Windows uses, not TDLib's shifted one.
                parts += DrivePart(msgId = tdlibToServerId(message.id), size = length)
            } finally {
                if (partCount > 1) withContext(Dispatchers.IO) { partFile.delete() }
            }
            offset += length
        }
        val (kind, mime) = kindAndMime(name)
        val thumb = runCatching { uploadThumbnail(chatId, source, kind) }.getOrNull()
        val now = System.currentTimeMillis()
        return DriveEntry(
            id = "m${parts.first().msgId}",
            folder = folder,
            name = name,
            mime = mime,
            kind = kind,
            size = total,
            msgId = parts.first().msgId,
            thumbMsgId = thumb?.messageId,
            createdAt = now,
            modifiedAt = now,
            deleted = false,
            parts = parts,
            width = thumb?.width ?: 0,
            height = thumb?.height ?: 0,
        )
    }

    /** An uploaded thumbnail: its message id and the source image's pixel size. */
    private data class UploadedThumb(val messageId: Long, val width: Int, val height: Int)

    /** The newest upload of a name replaces older copies in the same folder. */
    private fun DriveIndex.withUploaded(entry: DriveEntry): DriveIndex {
        val now = entry.modifiedAt
        val kept = entries.map { old ->
            if (!old.deleted && old.folder == entry.folder && old.name == entry.name && old.id != entry.id) {
                old.copy(deleted = true, modifiedAt = now)
            } else {
                old
            }
        }
        return copy(entries = kept + entry, version = version.coerceAtLeast(1), updatedAt = now)
    }

    private suspend fun uploadThumbnail(chatId: Long, source: File, kind: String): UploadedThumb? =
        withContext(Dispatchers.IO) {
            val bitmap = when (kind) {
                "image" -> decodeSampled(source, THUMB_MAX_SIDE)
                "video" -> videoFrame(source)
                else -> null
            } ?: return@withContext null
            uploadDir.mkdirs()
            val file = File(uploadDir, "thumb-${System.nanoTime()}.jpg")
            try {
                val ok = FileOutputStream(file).use {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, it)
                }
                if (!ok) return@withContext null
                // Windows stores width/height per entry; keeping them here too means a merge
                // from this device never drops them.
                UploadedThumb(
                    messageId = tdlibToServerId(client.sendDocument(chatId, file, "#vgallery-thumb").id),
                    width = bitmap.width,
                    height = bitmap.height,
                )
            } finally {
                bitmap.recycle()
                file.delete()
            }
        }

    // ── Downloading and opening ───────────────────────────────────────────────────────────

    /**
     * Downloads every part (in order) and stitches them into one cache file, so a file larger
     * than Telegram's limit opens as a single video. Returns the cached file.
     */
    suspend fun downloadFile(entryId: String): File {
        val entry = requireEntry(entryId)
        val chat = ensureChannel()
        val expected = if (entry.size > 0) entry.size else entry.totalPartSize()
        val target = File(mediaDir, "${entry.msgId}-${sanitizeFileName(entry.name)}")
        if (target.exists() && expected > 0 && target.length() == expected) return target
        val alreadyCached = if (target.exists()) target.length() else 0L

        val temp = File(target.parentFile, target.name + ".part")
        // Resume a previous attempt: the bytes in .part are the file's first ones, in order.
        // Only trusted when the expected size is known and the partial is not larger.
        val resumeAt = withContext(Dispatchers.IO) {
            when {
                !temp.exists() -> 0L
                expected <= 0 || temp.length() > expected -> { temp.delete(); 0L }
                temp.length() == expected -> temp.length()
                else -> temp.length()
            }
        }
        _progress.value = TeleDriveProgress("Downloading", entry.name, resumeAt, expected)
        try {
            if (resumeAt < expected || expected <= 0) withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                FileOutputStream(temp, resumeAt > 0).use { out ->
                    var partStart = 0L
                    var written = resumeAt
                    for (part in entry.effectiveParts()) {
                        val partSize = part.size
                        if (resumeAt >= partStart + partSize && partSize > 0) {
                            partStart += partSize
                            continue
                        }
                        val message = client.getMessage(chat, serverToTdlibId(part.msgId))
                        val media = message.media()
                            ?: throw IllegalStateException("Part ${part.msgId} has no file in Telegram.")
                        val local = client.download(media.file)
                            ?: throw IllegalStateException("Telegram could not download ${entry.name}.")
                        val skip = (resumeAt - partStart).coerceIn(0L, local.length())
                        written += copySkipping(local, out, skip)
                        partStart += if (partSize > 0) partSize else local.length()
                        _progress.value = TeleDriveProgress(
                            "Downloading", entry.name, written, maxOf(expected, written),
                        )
                    }
                }
            }
            withContext(Dispatchers.IO) {
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
            }
            _cacheSize.update { it + (target.length() - alreadyCached).coerceAtLeast(0L) }
        } finally {
            // On failure the .part stays: the next attempt continues where this one stopped.
            _progress.value = null
        }
        return target
    }

    /** Copies [source] into [out], discarding its first [skip] bytes; returns the copied count. */
    private fun copySkipping(source: File, out: FileOutputStream, skip: Long): Long {
        var copied = 0L
        source.inputStream().use { input ->
            var toSkip = skip
            val discard = ByteArray(DEFAULT_BUFFER_SIZE)
            while (toSkip > 0) {
                val read = input.read(discard, 0, minOf(discard.size.toLong(), toSkip).toInt())
                if (read <= 0) return copied
                toSkip -= read
            }
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                copied += read
            }
        }
        return copied
    }

    /**
     * Reads [length] bytes at global [start] straight from Telegram, one part at a time
     * (TDLib's downloadFile offset/limit is per part's file id), so a video can seek without
     * downloading all of it first.
     */
    suspend fun readRange(entryId: String, start: Long, length: Long): ByteArray {
        val entry = requireEntry(entryId)
        val chat = ensureChannel()
        val out = ByteArrayOutputStream()
        for (slice in entry.partSlices(start, length)) {
            val message = client.getMessage(chat, serverToTdlibId(slice.part.msgId))
            val media = message.media() ?: continue
            var done = 0L
            while (done < slice.length) {
                val chunk = minOf(slice.length - done, RANGE_BUFFER)
                val bytes = client.readFileRange(media.file, slice.partOffset + done, chunk)
                if (bytes.isEmpty()) break
                out.write(bytes)
                done += bytes.size
            }
        }
        return out.toByteArray()
    }

    /**
     * The thumbnail of an entry, downloaded automatically: its own thumbnail message, else the
     * document's Telegram thumbnail, else its embedded minithumbnail preview, else a first frame
     * of a video that is already downloaded.
     */
    suspend fun downloadThumbnail(entryId: String): File? {
        val entry = _index.value.entries.firstOrNull { it.id == entryId && !it.deleted } ?: return null
        val target = File(thumbDir, "${entry.msgId}.thumb")
        if (target.exists() && target.length() > 0) return target
        val lock = thumbLocks.getOrPut(entry.id) { Mutex() }
        return lock.withLock {
            if (target.exists() && target.length() > 0) return@withLock target
            val chat = ensureChannel()
            val message = runCatching { client.getMessage(chat, serverToTdlibId(entry.msgId)) }.getOrNull()
            val document = message?.media()
            // Our own thumbnail message first, then Telegram's preview of the document.
            val ownThumbnail = entry.thumbMsgId?.takeIf { it > 0 }?.let { thumbId ->
                runCatching { client.getMessage(chat, serverToTdlibId(thumbId)) }.getOrNull()
                    ?.let { it.media()?.file }
            }
            // A preview that will not download must not end the search: try the next source.
            for (preview in listOfNotNull(ownThumbnail, document?.thumbnail)) {
                val local = runCatching { client.download(preview) }.getOrNull() ?: continue
                withContext(Dispatchers.IO) {
                    target.parentFile?.mkdirs()
                    local.copyTo(target, overwrite = true)
                }
                _cacheSize.update { it + target.length() }
                return@withLock target
            }
            // A photo sent without any preview: shrink the photo itself.
            if (entry.kind == "image") {
                thumbnailFromImage(entry, document?.file, target)?.let { return@withLock it }
            }
            // The minithumbnail is a tiny blurred JPEG preview.
            val mini = document?.minithumbnail
            if (mini != null && mini.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    target.parentFile?.mkdirs()
                    target.writeBytes(mini)
                }
                _cacheSize.update { it + target.length() }
                return@withLock target
            }
            // A video with no thumbnail anywhere: take a frame from it, from disk if it is
            // already there, else by reading just the parts the decoder asks for.
            if (entry.kind == "video") return@withLock firstFrame(entry, target)
            null
        }
    }

    /**
     * A thumbnail made from the photo itself, for one that has none in Telegram (documents
     * carry no preview unless the sender attached one). Very large or split files are skipped.
     */
    private suspend fun thumbnailFromImage(entry: DriveEntry, file: TdApi.File?, target: File): File? {
        if (entry.size > THUMB_SOURCE_MAX_BYTES || entry.effectiveParts().size > 1) return null
        val cached = File(mediaDir, "${entry.msgId}-${sanitizeFileName(entry.name)}")
        val source = cached.takeIf { it.exists() }
            ?: file?.let { runCatching { client.download(it) }.getOrNull() }
            ?: return null
        return withContext(Dispatchers.IO) {
            try {
                // ImageDecoder applies the photo's EXIF rotation.
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    decoder.setTargetSampleSize((longest / THUMB_MAX_SIDE).coerceAtLeast(1))
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, it) }
                bitmap.recycle()
                _cacheSize.update { it + target.length() }
                target
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
    }

    /** A folder tile's cover: the first thumbnail that can be had among the files inside it. */
    suspend fun downloadFolderCover(folder: String, kind: String? = null): File? =
        folderCoverCandidates(_index.value, folder, kind)
            .take(COVER_ATTEMPTS)
            .firstNotNullOfOrNull { downloadThumbnail(it.id) }

    /** At most two videos are probed for a frame at a time: each one reads from Telegram. */
    private val frameProbes = Semaphore(2)

    private suspend fun firstFrame(entry: DriveEntry, target: File): File? =
        frameProbes.withPermit {
            withContext(Dispatchers.IO) {
                val media = File(mediaDir, "${entry.msgId}-${sanitizeFileName(entry.name)}")
                val retriever = MediaMetadataRetriever()
                try {
                    if (media.exists()) {
                        retriever.setDataSource(media.absolutePath)
                    } else {
                        retriever.setDataSource(TelegramVideoSource(entry))
                    }
                    // A scaled frame, not a full 4K one: a full-size bitmap is tens of MB and
                    // an OOM would take the whole app down (this runs in the UI's thumbnail).
                    val frame = retriever.scaledFrame(THUMB_MAX_SIDE)
                        ?: return@withContext null
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { frame.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                    frame.recycle()
                    _cacheSize.update { it + target.length() }
                    target
                } catch (_: Exception) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }

    /**
     * A video in Telegram as the frame grabber sees it: ranged reads in blocks, stopping after
     * [FRAME_PROBE_BUDGET] so an awkward file never turns a thumbnail into a full download.
     */
    private inner class TelegramVideoSource(private val entry: DriveEntry) : MediaDataSource() {
        private val total = if (entry.size > 0) entry.size else entry.totalPartSize()
        private var block = ByteArray(0)
        private var blockStart = 0L
        private var fetched = 0L

        override fun getSize(): Long = total

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= total) return -1
            if (size == 0) return 0
            if (position < blockStart || position >= blockStart + block.size) {
                if (fetched >= FRAME_PROBE_BUDGET) return -1
                val want = minOf(maxOf(size.toLong(), FRAME_PROBE_BLOCK), total - position)
                block = runBlocking { readRange(entry.id, position, want) }
                blockStart = position
                fetched += block.size
                if (block.isEmpty()) return -1
            }
            val from = (position - blockStart).toInt()
            val count = minOf(size, block.size - from)
            System.arraycopy(block, from, buffer, offset, count)
            return count
        }

        override fun close() {
            block = ByteArray(0)
        }
    }

    // ── Deleting ──────────────────────────────────────────────────────────────────────────

    /** Tombstones entries, then removes every part message and the thumbnail from Telegram. */
    suspend fun deleteEntries(ids: List<String>): DriveIndex = deleteItems(ids.toSet(), emptySet())

    /**
     * Permanently deletes files and whole folders: tombstones in the index, then the Telegram
     * messages themselves (every part and thumbnail), for everyone.
     */
    suspend fun deleteItems(ids: Set<String>, folderPaths: Set<String>): DriveIndex {
        if (ids.isEmpty() && folderPaths.isEmpty()) return _index.value
        val chat = ensureChannel()
        val (index, removed) = loadIndex().tombstone(ids, folderPaths)
        // The index holds server ids; TDLib's requests need its shifted ids.
        val messageIds = removed
            .flatMap { entry -> entry.effectiveParts().map { it.msgId } + listOfNotNull(entry.thumbMsgId) }
            .mapNotNull { runCatching { serverToTdlibId(it) }.getOrNull() }
            .distinct()
        // Save first (the tombstone is what other devices merge), then drop the messages:
        // deleting before the index is safe would leave entries pointing at missing parts.
        val saved = saveIndex(index)
        var failure: Throwable? = null
        messageIds.chunked(100).forEach { batch ->
            runCatching { client.deleteMessages(chat, batch.toLongArray()) }
                .onFailure { failure = failure ?: it }
        }
        failure?.let {
            throw IllegalStateException(
                "Removed from TeleDrive, but Telegram did not delete every message: ${it.message}", it,
            )
        }
        return saved
    }

    // ── Helpers ────────────────────────────────────────────────────────────────────────────

    fun requireEntry(entryId: String): DriveEntry =
        _index.value.entries.firstOrNull { it.id == entryId && !it.deleted }
            ?: throw IllegalStateException("That file is no longer in TeleDrive.")

    /** The size of an entry (all parts added up), for a streaming player's content length. */
    fun entrySize(entryId: String): Long {
        val entry = requireEntry(entryId)
        return if (entry.size > 0) entry.size else entry.totalPartSize()
    }

    private fun readLocalIndex(): DriveIndex =
        runCatching { DriveIndex.parse(indexFile.readText()) }.getOrNull()
            // Old builds wrote TDLib ids; the shared index must hold server ids.
            ?.migrateIdSpace()
            ?: DriveIndex()

    private fun writeLocalIndex(index: DriveIndex) {
        indexFile.parentFile?.mkdirs()
        indexFile.writeText(index.toJson())
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    /** The file's own date in milliseconds, or 0: a picked document and MediaStore name it differently. */
    private fun fileModifiedAt(uri: Uri): Long {
        if (uri.scheme == "file") return File(uri.path.orEmpty()).lastModified()
        fun read(column: String): Long = runCatching {
            context.contentResolver.query(uri, arrayOf(column), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
        }.getOrNull() ?: 0L
        return read(MediaStore.MediaColumns.DATE_MODIFIED).takeIf { it > 0 }?.times(1000)
            ?: read(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
    }

    private fun treeDisplayName(treeUri: Uri): String? = runCatching {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri),
        )
        context.contentResolver.query(
            docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private fun collectTree(
        treeUri: Uri,
        parentDocId: String,
        relative: String,
        out: MutableList<Pair<Uri, String>>,
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2) ?: ""
                val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val next = if (relative.isEmpty()) name else "$relative/$name"
                    collectTree(treeUri, docId, next, out)
                } else {
                    out += childUri to relative
                }
            }
        }
    }

    private fun copyToUploadDir(uri: Uri, name: String): File? = runCatching {
        uploadDir.mkdirs()
        val target = File(uploadDir, "${System.nanoTime()}-${sanitizeFileName(name)}")
        val stream = context.contentResolver.openInputStream(uri)
            ?: error("Cannot read $uri")
        stream.use { input -> target.outputStream().use { input.copyTo(it) } }
        target
    }.getOrNull()

    /** Copies [length] bytes of [source] starting at [offset] into [target]. */
    private fun copyRange(source: File, offset: Long, length: Long, target: File) {
        RandomAccessFile(source, "r").use { input ->
            input.seek(offset)
            FileOutputStream(target).use { out ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var remaining = length
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    remaining -= read
                }
            }
        }
    }

    private fun decodeSampled(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    private fun videoFrame(file: File): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.scaledFrame(THUMB_MAX_SIDE)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * One frame at the start, at most [maxSide] pixels on its longest side. Asking the
     * retriever for a scaled frame avoids allocating a full-resolution bitmap (a 4K frame is
     * ~33 MB) just to shrink it.
     */
    private fun MediaMetadataRetriever.scaledFrame(maxSide: Int): Bitmap? {
        val width = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val longest = maxOf(width, height)
        return if (longest > maxSide && width > 0 && height > 0) {
            val scale = maxSide.toFloat() / longest
            getScaledFrameAtTime(
                0,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
            )
        } else {
            getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    }

    companion object {
        const val CHANNEL_TITLE = "VGallery Drive"
        const val CHANNEL_ABOUT =
            "VGallery TeleDrive storage. Do not delete messages here. #vgallery-teledrive-v1"
        const val INDEX_FILE_NAME = "vgallery-indice.json"
        const val INDEX_CAPTION = "#vgallery-teledrive-v1 index"
        const val POLL_INTERVAL_MS = 3_000L
        private const val RETRY_INTERVAL_MS = 3_000L
        private const val SYNC_FAILURES_BEFORE_WARNING = 3
        private const val CONNECT_WAIT_MS = 20_000L
        private const val RECHECK_DELAY_MS = 2_000L

        /** How many recent index copies a save merges before uploading its own. */
        private const val INDEX_MESSAGES_TO_MERGE = 10

        /** Telegram refuses files over 2 GB; each part stays under 1.9 GB. */
        const val MAX_PART_BYTES = 1900L * 1024 * 1024

        private const val COVER_ATTEMPTS = 3
        private const val FRAME_PROBE_BLOCK = 512L * 1024
        private const val FRAME_PROBE_BUDGET = 24L * 1024 * 1024
        private const val THUMB_MAX_SIDE = 320
        private const val THUMB_SOURCE_MAX_BYTES = 20L * 1024 * 1024
        private const val THUMB_QUALITY = 80
        private const val RANGE_BUFFER = 1L shl 20
        private const val PIN_RETRY_MS = 1_500L
        private const val PIN_ATTEMPTS = 3
    }
}
