package com.vgallery.app.data.telegram

import android.content.Context
import android.os.Build
import android.util.Base64
import com.vgallery.app.BuildConfig
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** A TDLib request that failed (`TdApi.Error`), with its numeric code and message. */
class TdException(val code: Int, override val message: String) : Exception(message)

/**
 * The one TDLib connection: owns the native client, the update loop and the authorization
 * handshake (phone → code → optional two-step password), and exposes a suspend `send` for the
 * rest of the app.
 *
 * Credentials come from [AppPreferences]: api_id in clear, api_hash decrypted from the
 * Keystore-protected value. TDLib's database lives under `filesDir/tdlib` and is encrypted with
 * a random key that is itself Keystore-encrypted in the same store.
 *
 * Everything here is lazy: nothing starts until [start] is called (Settings or TeleDrive being
 * opened), and the class is safe to construct in places where TDLib is not (unit tests).
 */
@Singleton
class TelegramClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: AppPreferences,
    private val cipher: TelegramSecretCipher,
    @ApplicationScope private val scope: CoroutineScope,
) {

    /** Where the Telegram session stands; the UI shows one card per state. */
    sealed interface AuthState {
        /** No api_id/api_hash saved yet, or the client was never started. */
        data object Idle : AuthState
        data object Starting : AuthState
        data object WaitTdlibParameters : AuthState
        data object WaitPhoneNumber : AuthState
        data class WaitCode(val phoneNumber: String?, val hint: String?) : AuthState
        data class WaitPassword(val hint: String?) : AuthState

        /**
         * QR login: [link] is Telegram's `tg://login?token=...` (re-sent by TDLib whenever it
         * expires), shown as a QR to scan from an already signed-in Telegram app.
         */
        data class WaitOtherDevice(val link: String) : AuthState
        data object Ready : AuthState
        data object LoggingOut : AuthState
        data object Closed : AuthState
        data class Failed(val message: String) : AuthState
    }

    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _accountName = MutableStateFlow<String?>(null)
    val accountName: StateFlow<String?> = _accountName.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val startMutex = Mutex()
    private val requestId = AtomicLong()
    private val sessionGeneration = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<TdApi.Object>>()
    private val files = ConcurrentHashMap<Int, TdApi.File>()
    private val sentMessages = ConcurrentHashMap<Long, CompletableDeferred<Long>>()
    private val sentResults = ConcurrentHashMap<Long, Result<Long>>()

    @Volatile
    private var client: Client? = null

    /** Completed when TDLib reports AuthorizationStateClosed (restart waits on it). */
    @Volatile
    private var closedSignal: CompletableDeferred<Unit>? = null

    private var apiId: Int = 0
    private var apiHash: String = ""
    private var databaseKey: ByteArray = ByteArray(0)
    private var parametersRequested = false

    /**
     * Creates the TDLib client (once) and sends the parameters when TDLib asks for them.
     * Returns false when there are no usable credentials to start with.
     */
    suspend fun start(): Boolean = startMutex.withLock {
        if (client != null) return@withLock true
        val id = preferences.telegramApiId.first().trim().toIntOrNull() ?: return@withLock false
        val hash = cipher.decrypt(preferences.telegramApiHashEncrypted.first())?.trim().orEmpty()
        if (hash.isEmpty()) return@withLock false

        apiId = id
        apiHash = hash
        databaseKey = runCatching { databaseEncryptionKey() }.getOrElse { error ->
            // Never start with a throwaway key: the encrypted database would be unreadable
            // on the next launch.
            _authState.value = AuthState.Failed(
                error.message ?: "This device could not protect the Telegram session key."
            )
            return@withLock false
        }
        parametersRequested = false
        _authState.value = AuthState.Starting
        runCatching { Client.execute(TdApi.SetLogVerbosityLevel(1)) }
        val generation = sessionGeneration.incrementAndGet()
        val created = runCatching {
            Client.create(
                { update -> onUpdate(generation, update) },
                { throwable -> onUpdateException(throwable) },
                { throwable -> onDefaultException(throwable) },
            )
        }.getOrElse { error ->
            _authState.value = AuthState.Failed(
                "Telegram could not start on this device (${error.javaClass.simpleName})."
            )
            return@withLock false
        }
        client = created
        true
    }

    /**
     * Closes the current client and starts again (after the api credentials changed). The old
     * client is awaited until TDLib reports Closed, so the new one never opens the same
     * database directory while the old one still holds it.
     */
    suspend fun restart(wipeDatabase: Boolean = false) {
        startMutex.withLock {
            val old = client
            if (old != null) {
                // Everything the old client still reports is stale from here on.
                sessionGeneration.incrementAndGet()
                val closed = CompletableDeferred<Unit>()
                closedSignal = closed
                client = null
                parametersRequested = false
                _authState.value = AuthState.Idle
                _accountName.value = null
                _connected.value = false
                pending.values.forEach { it.cancel() }
                pending.clear()
                runCatching { old.send(TdApi.Close(), null, null) }
                withTimeoutOrNull(CLOSE_TIMEOUT_MS) { closed.await() }
                closedSignal = null
            }
            if (wipeDatabase) {
                runCatching { File(context.filesDir, TDLIB_DIR).deleteRecursively() }
            }
        }
        start()
    }

    /** Retries after a failed start/parameters step. */
    suspend fun retry() {
        if (client == null) {
            start()
            return
        }
        if (_authState.value is AuthState.Failed) {
            parametersRequested = false
            runCatching { sendParameters() }
                .onFailure { _lastError.value = it.message ?: "Telegram failed to start" }
        }
    }

    /** Sends a TDLib function and suspends until its typed result arrives. */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T : TdApi.Object> send(function: TdApi.Function<T>): T {
        val active = client ?: throw TdException(0, "Telegram is not connected")
        val id = requestId.incrementAndGet()
        val deferred = CompletableDeferred<TdApi.Object>()
        pending[id] = deferred
        try {
            active.send(function) { result ->
                pending.remove(id)
                if (result is TdApi.Error) {
                    deferred.completeExceptionally(TdException(result.code, result.message))
                } else {
                    deferred.complete(result)
                }
            }
        } catch (t: Throwable) {
            pending.remove(id)
            throw t
        }
        return deferred.await() as T
    }

    // ── Login ───────────────────────────────────────────────────────────────────────────────

    suspend fun sendPhoneNumber(phone: String) {
        send(
            TdApi.SetAuthenticationPhoneNumber(
                phone.trim(),
                TdApi.PhoneNumberAuthenticationSettings(
                    false, false, false, false, false, null, emptyArray(),
                ),
            )
        )
    }

    /**
     * Asks Telegram for a QR login link. TDLib answers with
     * [AuthState.WaitOtherDevice] and pushes a fresh link whenever the token expires.
     */
    suspend fun requestQrCodeLogin() {
        send(TdApi.RequestQrCodeAuthentication(longArrayOf()))
    }

    suspend fun submitCode(code: String) {
        send(TdApi.CheckAuthenticationCode(code.trim()))
    }

    suspend fun submitPassword(password: String) {
        send(TdApi.CheckAuthenticationPassword(password))
    }

    /** Signs out; a TDLib failure is thrown so the caller can show it. */
    suspend fun logout() {
        send(TdApi.LogOut())
        _accountName.value = null
    }

    // ── Drive helpers ───────────────────────────────────────────────────────────────────────

    suspend fun getMessage(chatId: Long, messageId: Long): TdApi.Message =
        send(TdApi.GetMessage(chatId, messageId))

    /**
     * The storage channel with exactly [title], or null. Only channels this account owns or
     * administers count: a channel the user merely joined is not storage (and writing the
     * library into someone else's channel would be worse), so it is never picked.
     *
     * Several channels can share the title (one recreated after a delete). When [indexFileName]
     * is given, the channel holding the newest index message wins, since that is where the
     * library lives; otherwise, or when none has an index, the highest chat id is picked, so
     * every device chooses the same channel.
     */
    suspend fun findChannel(title: String, indexFileName: String? = null): TdApi.Chat? {
        val ids = LinkedHashSet<Long>()
        // Local search first, then the server's (also on an empty local result, or a
        // fresh install whose chat list is not built yet would never find the channel).
        runCatching { send(TdApi.SearchChats(title, null, 50)) }
            .getOrNull()?.let { ids.addAll(it.chatIds.toList()) }
        runCatching { send(TdApi.SearchChatsOnServer(title, null, 50)) }
            .getOrNull()?.let { ids.addAll(it.chatIds.toList()) }
        runCatching { send(TdApi.GetChats(TdApi.ChatListMain(), 200)) }
            .getOrNull()?.let { ids.addAll(it.chatIds.toList()) }
        val candidates = ids.mapNotNull { id ->
            val chat = runCatching { send(TdApi.GetChat(id)) }.getOrNull() ?: return@mapNotNull null
            if (chat.title != title || chat.type !is TdApi.ChatTypeSupergroup) return@mapNotNull null
            if (!isOwnedChannel(chat)) return@mapNotNull null
            chat
        }.distinctBy { it.id }
        if (candidates.isEmpty()) return null
        // Rank by the newest index message (a channel without one sorts last), then by chat
        // id so the choice is deterministic.
        return candidates
            .map { chat ->
                val indexId = indexFileName
                    ?.let { indexMessages(chat.id, it, 1).firstOrNull()?.id }
                    ?: Long.MIN_VALUE
                chat to indexId
            }
            .maxWithOrNull(compareBy({ it.second }, { it.first.id }))
            ?.first
    }

    /**
     * True when this account is the creator or an administrator of [chat] (the test the
     * channel picker uses to hide channels that were merely joined). Falls back to TDLib's
     * permission flags when the member status cannot be read.
     */
    private suspend fun isOwnedChannel(chat: TdApi.Chat): Boolean {
        val me = currentUserId()
        if (me != null) {
            val member = runCatching {
                send(TdApi.GetChatMember(chat.id, TdApi.MessageSenderUser(me)))
            }.getOrNull()
            if (member != null) {
                return member.status is TdApi.ChatMemberStatusCreator ||
                    member.status is TdApi.ChatMemberStatusAdministrator
            }
        }
        return chat.permissions?.canSendBasicMessages == true
    }

    /** This account's user id, asked from TDLib once if the update has not delivered it yet. */
    private suspend fun currentUserId(): Long? {
        myUserId.takeIf { it != 0L }?.let { return it }
        val me = runCatching { send(TdApi.GetMe()) }.getOrNull() ?: return null
        myUserId = me.id
        return me.id
    }

    suspend fun createChannel(title: String, about: String): TdApi.Chat =
        send(TdApi.CreateNewSupergroupChat(title, false, true, about, null, 0, false))

    suspend fun pinMessage(chatId: Long, messageId: Long) {
        send(TdApi.PinChatMessage(chatId, messageId, true, false))
    }

    /** The chat's pinned message, or null (TDLib answers with an empty message when none). */
    suspend fun pinnedMessage(chatId: Long): TdApi.Message? =
        runCatching { send(TdApi.GetChatPinnedMessage(chatId)) }
            .getOrNull()
            ?.takeIf { it.id != 0L }

    suspend fun deleteMessages(chatId: Long, messageIds: LongArray) {
        if (messageIds.isNotEmpty()) send(TdApi.DeleteMessages(chatId, messageIds, true))
    }

    /**
     * The newest `vgallery-indice.json` message: the pinned one or the newest in the channel's
     * history, whichever has the larger id. The index is saved often, so it is not always
     * within the first page: [INDEX_PAGE_SIZE] messages per page are walked back for
     * [INDEX_MAX_PAGES].
     */
    suspend fun newestIndexMessage(chatId: Long, indexFileName: String): TdApi.Message? =
        indexMessages(chatId, indexFileName, 1).firstOrNull()

    /**
     * The most recent `vgallery-indice.json` messages (the pinned one included), newest first,
     * up to [limit]. A save merges all of them: a change from another device that a later
     * upload superseded would otherwise be lost.
     */
    suspend fun indexMessages(
        chatId: Long,
        indexFileName: String,
        limit: Int,
    ): List<TdApi.Message> {
        if (limit <= 0) return emptyList()
        val found = LinkedHashMap<Long, TdApi.Message>()
        pinnedMessage(chatId)?.takeIf { it.documentFileName() == indexFileName }
            ?.let { found[it.id] = it }
        var fromId = 0L
        var pages = 0
        var scanned = 0
        // Newest page first: once [limit] matches are seen, older pages cannot beat them.
        while (pages < INDEX_MAX_PAGES && scanned < limit) {
            val history = runCatching {
                send(TdApi.GetChatHistory(chatId, fromId, 0, INDEX_PAGE_SIZE, false))
            }.getOrNull() ?: break
            history.messages.forEach { message ->
                if (message.documentFileName() == indexFileName) {
                    found[message.id] = message
                    scanned++
                }
            }
            val oldest = history.messages.lastOrNull()?.id ?: break
            if (oldest == fromId || history.messages.size < INDEX_PAGE_SIZE) break
            fromId = oldest
            pages++
        }
        return found.values.sortedByDescending { it.id }.take(limit)
    }

    /**
     * Downloads [file] into TDLib's own file cache and returns the local path, or null.
     * Uses TDLib's synchronous download so the caller can simply await the file.
     */
    suspend fun download(file: TdApi.File): File? {
        files[file.id] = file
        file.local?.takeIf { it.isDownloadingCompleted && it.path.isNotEmpty() }
            ?.let { return File(it.path) }
        runCatching { send(TdApi.DownloadFile(file.id, DOWNLOAD_PRIORITY, 0, 0, true)) }
        val deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val current = files[file.id]
                ?: runCatching { send(TdApi.GetFile(file.id)) }.getOrNull()?.also { files[file.id] = it }
            val local = current?.local
            if (local != null) {
                // Only a completed download is a whole file: a stalled one with some bytes
                // would hand the caller a truncated document.
                if (local.isDownloadingCompleted && local.path.isNotEmpty()) return File(local.path)
                if (!local.isDownloadingActive && local.downloadedSize < current.expectedSize) {
                    _lastError.value =
                        "Telegram stopped downloading ${file.id} at ${local.downloadedSize} of " +
                            "${current.expectedSize} bytes."
                    return null
                }
            }
            delay(200)
        }
        _lastError.value = "Telegram did not finish downloading file ${file.id} in time."
        return null
    }

    /**
     * The [offset, offset + length) stretch of [file] as bytes, read with TDLib's downloadFile
     * offset/limit (the same way a multi-part file is seeked): the range is downloaded on
     * demand, then read back from TDLib's local cache with ReadFilePart.
     */
    suspend fun readFileRange(file: TdApi.File, offset: Long, length: Long): ByteArray {
        files[file.id] = file
        if (length <= 0) return ByteArray(0)
        val aligned = (offset / RANGE_ALIGNMENT) * RANGE_ALIGNMENT
        val extra = offset - aligned
        val limit = ((extra + length + RANGE_ALIGNMENT - 1) / RANGE_ALIGNMENT) * RANGE_ALIGNMENT
        // synchronous: TDLib answers only once that range is in its local cache.
        send(TdApi.DownloadFile(file.id, DOWNLOAD_PRIORITY, aligned, limit, true))
        awaitRange(file.id, offset, length)
        val data = send(TdApi.ReadFilePart(file.id, offset, length)).data
        return if (data.size > length) data.copyOf(length.toInt()) else data
    }

    /**
     * Waits until TDLib can serve [offset, offset + length): either the prefix already covers
     * the range's end (checked with GetFileDownloadedPrefixSize) or the whole file is local.
     */
    private suspend fun awaitRange(fileId: Int, offset: Long, length: Long) {
        val wanted = offset + length
        val deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val local = files[fileId]?.local
            if (local != null) {
                if (local.isDownloadingCompleted && local.path.isNotEmpty()) return
                // downloadedPrefixSize counts readable bytes from downloadOffset (a ranged
                // download starts at the aligned offset), so this is the range's availability.
                val readableEnd = local.downloadOffset + local.downloadedPrefixSize
                if (local.downloadOffset <= offset && readableEnd >= wanted) return
            }
            // Same check through TDLib: prefix size from the given offset, in bytes.
            val prefix = runCatching {
                send(TdApi.GetFileDownloadedPrefixSize(fileId, offset)).size
            }.getOrDefault(0L)
            if (prefix >= length) return
            delay(RANGE_POLL_MS)
        }
        throw TdException(0, "Telegram did not deliver bytes $offset..${wanted - 1} in time.")
    }

    /** Sends a local file as a document and returns the server-confirmed message. */
    suspend fun sendDocument(chatId: Long, file: File, caption: String): TdApi.Message {
        val input = TdApi.InputMessageDocument(
            TdApi.InputDocument(TdApi.InputFileLocal(file.absolutePath), null, false),
            TdApi.FormattedText(caption, emptyArray()),
        )
        val sent: TdApi.Message = send(TdApi.SendMessage(chatId, null, null, null, null, input))
        return awaitSent(chatId, sent)
    }

    /** Waits until TDLib has uploaded [message] and the server accepted it. */
    private suspend fun awaitSent(chatId: Long, message: TdApi.Message): TdApi.Message {
        val state = message.sendingState
        if (state is TdApi.MessageSendingStateFailed) {
            throw TdException(state.error?.code ?: 0, state.error?.message ?: "Telegram could not send it")
        }
        if (state !is TdApi.MessageSendingStatePending) return message

        val settled = sentResults.remove(message.id)
        val newId = if (settled != null) {
            settled.getOrThrow()
        } else {
            val deferred = CompletableDeferred<Long>()
            sentMessages[message.id] = deferred
            try {
                withTimeoutOrNull(SEND_TIMEOUT_MS) { deferred.await() }
                    ?: throw TdException(0, "Telegram did not confirm the upload")
            } finally {
                sentMessages.remove(message.id)
            }
        }
        return send(TdApi.GetMessage(chatId, newId))
    }

    // ── The update loop ────────────────────────────────────────────────────────────────────

    private fun onUpdate(generation: Long, update: TdApi.Object) {
        // TDLib calls this on its own thread from native code: an exception escaping here
        // (a null field in one update, a state race) can take the whole process down.
        runCatching {
            if (update !is TdApi.Update) return
            when (update) {
                is TdApi.UpdateAuthorizationState -> onAuthorizationState(generation, update.authorizationState)
                is TdApi.UpdateConnectionState ->
                    _connected.value = update.state is TdApi.ConnectionStateReady
                is TdApi.UpdateFile -> files[update.file.id] = update.file
                is TdApi.UpdateMessageSendSucceeded -> {
                    val waiter = sentMessages.remove(update.oldMessageId)
                    if (waiter != null) waiter.complete(update.message.id)
                    else sentResults[update.oldMessageId] = Result.success(update.message.id)
                }
                is TdApi.UpdateMessageSendFailed -> {
                    val failure = TdException(
                        update.error?.code ?: 0,
                        update.error?.message ?: "Telegram could not send the message",
                    )
                    val waiter = sentMessages.remove(update.oldMessageId)
                    if (waiter != null) waiter.completeExceptionally(failure)
                    else sentResults[update.oldMessageId] = Result.failure(failure)
                }
                is TdApi.UpdateUser -> {
                    val me = update.user
                    if (me.id == myUserId) _accountName.value = me.displayName()
                }
                else -> Unit
            }
        }.onFailure { onUpdateException(it) }
    }

    private fun onAuthorizationState(generation: Long, state: TdApi.AuthorizationState) {
        if (state is TdApi.AuthorizationStateClosed) {
            // The restart waiting for this client to let go of the database dir hears it
            // before the generation check below ignores the rest of the stale update.
            closedSignal?.complete(Unit)
            closedSignal = null
        }
        // A closed/restarted client can still deliver a last Closing/Closed: ignore it, or it
        // would tear down the session that replaced it.
        if (generation != sessionGeneration.get()) return
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                _authState.value = AuthState.WaitTdlibParameters
                scope.launch {
                    runCatching { sendParameters() }
                        .onFailure {
                            parametersRequested = false
                            _authState.value = AuthState.Failed(
                                it.message ?: "Telegram could not initialise."
                            )
                        }
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> _authState.value = AuthState.WaitPhoneNumber
            is TdApi.AuthorizationStateWaitCode -> _authState.value = AuthState.WaitCode(
                phoneNumber = state.codeInfo?.phoneNumber,
                hint = state.codeInfo?.type?.describe(),
            )
            is TdApi.AuthorizationStateWaitPassword -> _authState.value =
                AuthState.WaitPassword(state.passwordHint?.takeIf { it.isNotBlank() })
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> _authState.value =
                AuthState.WaitOtherDevice(state.link)
            is TdApi.AuthorizationStateWaitRegistration -> _authState.value =
                AuthState.Failed("This phone number has no Telegram account. Create one in the Telegram app first.")
            is TdApi.AuthorizationStateWaitEmailAddress,
            is TdApi.AuthorizationStateWaitEmailCode ->
                _authState.value = AuthState.Failed("Email sign-in is not supported here. Use your phone number.")
            is TdApi.AuthorizationStateWaitPremiumPurchase ->
                _authState.value = AuthState.Failed("Telegram asks for a Premium purchase before signing in.")
            is TdApi.AuthorizationStateReady -> {
                _authState.value = AuthState.Ready
                scope.launch { loadMe() }
            }
            is TdApi.AuthorizationStateLoggingOut -> _authState.value = AuthState.LoggingOut
            is TdApi.AuthorizationStateClosing -> _authState.value = AuthState.Closed
            is TdApi.AuthorizationStateClosed -> {
                _authState.value = AuthState.Closed
                parametersRequested = false
                client = null
                _accountName.value = null
                _connected.value = false
                pending.values.forEach { it.cancel() }
                pending.clear()
            }
            else -> Unit
        }
    }

    /** Sends SetTdlibParameters once TDLib asks for them. */
    private suspend fun sendParameters() {
        if (parametersRequested) return
        parametersRequested = true
        val databaseDir = File(context.filesDir, "$TDLIB_DIR/database").apply { mkdirs() }
        val filesDir = File(context.filesDir, "$TDLIB_DIR/files").apply { mkdirs() }
        val parameters = TdApi.SetTdlibParameters(
            false,
            databaseDir.absolutePath,
            filesDir.absolutePath,
            databaseKey,
            true,
            true,
            true,
            false,
            apiId,
            apiHash,
            "en",
            Build.MODEL ?: "Android",
            "Android ${Build.VERSION.RELEASE}",
            "VGallery ${BuildConfig.VERSION_NAME}",
        )
        try {
            send(parameters)
        } catch (error: TdException) {
            // The database belongs to another encryption key (restored backup, cleared
            // Keystore): nothing in it is readable anyway, so start a clean session.
            if (error.message.contains("encryption key", ignoreCase = true)) {
                databaseDir.deleteRecursively()
                databaseDir.mkdirs()
                send(parameters)
            } else {
                throw error
            }
        }
    }

    private suspend fun loadMe() {
        val me = runCatching { send(TdApi.GetMe()) }.getOrNull() ?: return
        myUserId = me.id
        _accountName.value = me.displayName()
    }

    @Volatile
    private var myUserId: Long = 0L

    private fun TdApi.User.displayName(): String {
        val full = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
        return full.ifBlank {
            usernames?.activeUsernames?.firstOrNull()?.let { "@$it" } ?: "Telegram"
        }
    }

    private fun TdApi.AuthenticationCodeType.describe(): String? = when (this) {
        is TdApi.AuthenticationCodeTypeSms -> "Sent by SMS"
        is TdApi.AuthenticationCodeTypeCall -> "Telegram will call you"
        is TdApi.AuthenticationCodeTypeFlashCall -> "Flash call"
        is TdApi.AuthenticationCodeTypeMissedCall -> "Missed call"
        is TdApi.AuthenticationCodeTypeFragment -> "Sent by Fragment"
        else -> null
    }

    /** The random TDLib database key, protected by the Keystore cipher in DataStore. */
    private suspend fun databaseEncryptionKey(): ByteArray {
        val stored = preferences.telegramDatabaseKeyEncrypted.first()
        stored.takeIf { it.isNotBlank() }
            ?.let { cipher.decrypt(it) }
            ?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            ?.takeIf { it.size >= 32 }
            ?.let { return it }
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        // A key that cannot be persisted is worse than no session: the next launch would
        // generate another one and the encrypted TDLib database would be unreadable.
        val encrypted = cipher.encrypt(Base64.encodeToString(fresh, Base64.NO_WRAP))
            ?: throw IllegalStateException(
                "This device could not protect the Telegram session key (Keystore unavailable)."
            )
        if (!preferences.updateTelegramDatabaseKeyEncrypted(encrypted)) {
            throw IllegalStateException("The Telegram session key could not be saved.")
        }
        return fresh
    }

    private fun onUpdateException(throwable: Throwable) {
        _lastError.value = throwable.message ?: throwable.javaClass.simpleName
    }

    private fun onDefaultException(throwable: Throwable) {
        _lastError.value = throwable.message ?: throwable.javaClass.simpleName
    }

    fun clearError() {
        _lastError.value = null
    }

    private companion object {
        const val TDLIB_DIR = "tdlib"
        const val DOWNLOAD_PRIORITY = 32
        const val DOWNLOAD_TIMEOUT_MS = 10 * 60 * 1000L
        const val SEND_TIMEOUT_MS = 15 * 60 * 1000L
        const val RANGE_ALIGNMENT = 4096L
        const val RANGE_POLL_MS = 100L
        const val CLOSE_TIMEOUT_MS = 10_000L
        const val INDEX_PAGE_SIZE = 100
        const val INDEX_MAX_PAGES = 30
    }
}

/** The document's file name, for messages that carry a document. */
internal fun TdApi.Message.documentFileName(): String? =
    (content as? TdApi.MessageDocument)?.document?.fileName
