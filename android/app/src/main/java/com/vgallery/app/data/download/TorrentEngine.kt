package com.vgallery.app.data.download

import android.content.Context
import android.os.Environment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * In-app BitTorrent via libtorrent4j: magnet links, `.torrent` URLs, and local `.torrent` files.
 * Completed files land under public Downloads/VGallery (same as HTTP downloads).
 */
@Singleton
class TorrentEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val sessionLock = Any()
    @Volatile private var session: SessionManager? = null
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()
    private val handles = ConcurrentHashMap<String, TorrentHandle>()
    private val jobs = ConcurrentHashMap<String, Job>()

    private fun ensureSession(): SessionManager = synchronized(sessionLock) {
        session ?: try {
            SessionManager().also { sm ->
                sm.start()
                session = sm
            }
        } catch (e: UnsatisfiedLinkError) {
            throw IOException(
                "Torrent engine unavailable on this device (native library missing).",
                e,
            )
        } catch (e: NoClassDefFoundError) {
            throw IOException("Torrent engine unavailable on this device.", e)
        } catch (e: Exception) {
            throw IOException(e.message?.takeIf { it.isNotBlank() } ?: "Could not start torrent engine.", e)
        }
    }

    fun pause(id: String) {
        pauseFlags[id] = true
        handles[id]?.pause()
        jobs[id]?.cancel()
    }

    fun cancel(id: String) {
        pauseFlags.remove(id)
        handles.remove(id)?.let { handle ->
            runCatching {
                if (handle.isValid) ensureSession().remove(handle)
            }
        }
        jobs[id]?.cancel()
        workDir(id).deleteRecursively()
    }

    fun workDir(id: String): File =
        File(context.filesDir, "vgallery_torrent/$id").also { it.mkdirs() }

    /**
     * @param sourceUrl magnet URI, http(s) `.torrent` URL, or `file://` / absolute path to a `.torrent`
     */
    suspend fun download(
        id: String,
        sourceUrl: String,
        suggestedName: String?,
        onProgress: DownloadProgressCallback,
        onMetaResolved: (fileName: String, mimeType: String?) -> Unit = { _, _ -> },
    ): String = withContext(Dispatchers.IO) {
        pauseFlags.remove(id)
        val sm = ensureSession()
        val saveDir = publicSaveDir().also { it.mkdirs() }
        val work = workDir(id)
        val parentJob = coroutineContext[Job]!!
        jobs[id] = parentJob

        try {
            val info = resolveTorrentInfo(sm, sourceUrl, work)
            val name = suggestedName
                ?.takeIf { it.isNotBlank() && !it.endsWith(".torrent", true) }
                ?: info.name()
            onMetaResolved(name, "application/x-bittorrent")
            onProgress(0L, info.totalSize(), 0L)

            val handle = addTorrent(sm, info, saveDir)
            handles[id] = handle

            var lastBytes = 0L
            var lastAt = System.nanoTime()
            while (isActive) {
                ensureActive()
                if (pauseFlags.remove(id) == true) {
                    if (handle.isValid) handle.pause()
                    throw ParallelDownloadEngine.PauseRequestedException()
                }
                if (!handle.isValid) throw IOException("Torrent handle became invalid.")

                val st = handle.status()
                val done = st.totalDone()
                val wanted = st.totalWanted().takeIf { it > 0L } ?: info.totalSize()
                val now = System.nanoTime()
                val elapsed = (now - lastAt) / 1_000_000_000.0
                val speed = if (elapsed > 0.0) {
                    ((done - lastBytes) / elapsed).toLong().coerceAtLeast(0L)
                } else {
                    st.downloadPayloadRate().toLong()
                }
                lastBytes = done
                lastAt = now
                onProgress(done, wanted, speed)

                if (st.isFinished || (wanted > 0L && done >= wanted)) {
                    onProgress(wanted.coerceAtLeast(done), wanted.coerceAtLeast(done), 0L)
                    break
                }
                delay(750)
            }

            ensureActive()
            if (pauseFlags.remove(id) == true) throw ParallelDownloadEngine.PauseRequestedException()

            resolveCompletedPath(saveDir, name, handle).absolutePath
        } catch (e: CancellationException) {
            if (pauseFlags.remove(id) == true) throw ParallelDownloadEngine.PauseRequestedException()
            throw e
        } finally {
            jobs.remove(id)
            handles.remove(id)
        }
    }

    private fun resolveTorrentInfo(sm: SessionManager, sourceUrl: String, workDir: File): TorrentInfo {
        return when {
            isMagnetUrl(sourceUrl) -> {
                // Blocks until metadata is available (timeout seconds).
                val bytes = sm.fetchMagnet(sourceUrl, 90, workDir)
                    ?: throw IOException("Could not fetch magnet metadata.")
                if (bytes.isEmpty()) throw IOException("Empty magnet metadata.")
                TorrentInfo(bytes)
            }
            sourceUrl.startsWith("file:", ignoreCase = true) -> {
                val path = android.net.Uri.parse(sourceUrl).path
                    ?: throw IOException("Invalid torrent file URI.")
                TorrentInfo(File(path))
            }
            sourceUrl.startsWith("/") || sourceUrl.matches(Regex("""^[A-Za-z]:[\\/].*""")) -> {
                TorrentInfo(File(sourceUrl))
            }
            else -> {
                val torrentFile = fetchTorrentFile(sourceUrl, workDir)
                TorrentInfo(torrentFile)
            }
        }
    }

    private fun addTorrent(sm: SessionManager, info: TorrentInfo, saveDir: File): TorrentHandle {
        val latch = CountDownLatch(1)
        val ref = AtomicReference<TorrentHandle?>(null)
        val listener = object : AlertListener {
            override fun types(): IntArray = intArrayOf(AlertType.ADD_TORRENT.swig())
            override fun alert(alert: Alert<*>) {
                if (alert is AddTorrentAlert) {
                    ref.set(alert.handle())
                    latch.countDown()
                }
            }
        }
        sm.addListener(listener)
        try {
            sm.download(info, saveDir)
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw IOException("Timed out adding torrent.")
            }
            return ref.get()?.takeIf { it.isValid }
                ?: throw IOException("Could not start torrent download.")
        } finally {
            sm.removeListener(listener)
        }
    }

    private fun fetchTorrentFile(url: String, workDir: File): File {
        val dest = File(workDir, "meta.torrent")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/x-bittorrent,*/*")
            setRequestProperty("User-Agent", ParallelDownloadEngine.CHROME_MOBILE_UA)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Failed to fetch .torrent (HTTP $code).")
            connection.inputStream.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            if (!dest.isFile || dest.length() < 16L) {
                throw IOException("Downloaded .torrent file is empty or invalid.")
            }
            // Also keep a copy of the .torrent itself in Downloads/VGallery.
            runCatching {
                val publicTorrent = File(
                    publicSaveDir(),
                    DownloadFileNames.resolve(url, null, "application/x-bittorrent"),
                )
                if (!publicTorrent.exists()) {
                    dest.copyTo(publicTorrent, overwrite = false)
                }
            }
            return dest
        } finally {
            connection.disconnect()
        }
    }

    private fun resolveCompletedPath(saveDir: File, name: String, handle: TorrentHandle): File {
        val ti = runCatching { handle.torrentFile() }.getOrNull()
        if (ti != null && ti.numFiles() == 1) {
            val single = File(saveDir, ti.files().filePath(0))
            if (single.exists()) return single
        }
        val byName = File(saveDir, name)
        if (byName.exists()) return byName
        return saveDir.walkTopDown()
            .filter { it.isFile }
            .maxByOrNull { it.lastModified() }
            ?: byName
    }

    private fun publicSaveDir(): File {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(base, ParallelDownloadEngine.PUBLIC_SUBDIR)
    }
}
