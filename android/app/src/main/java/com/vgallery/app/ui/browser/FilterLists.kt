package com.vgallery.app.ui.browser

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The public lists uBlock Origin itself uses, downloaded to the device and refreshed when a few
 * days old. Until the first download finishes only the small built-in list blocks.
 */
object FilterLists {
    private val SOURCES = mapOf(
        "easylist.txt" to "https://easylist.to/easylist/easylist.txt",
        "easyprivacy.txt" to "https://easylist.to/easylist/easyprivacy.txt",
        // The ".min" files are whole; filters.txt only names the files that hold most of its rules.
        "ublock-filters.txt" to "https://ublockorigin.github.io/uAssets/filters/filters.min.txt",
        "ublock-badware.txt" to "https://ublockorigin.github.io/uAssets/filters/badware.min.txt",
        "ublock-privacy.txt" to "https://ublockorigin.github.io/uAssets/filters/privacy.min.txt",
        "ublock-quick-fixes.txt" to "https://ublockorigin.github.io/uAssets/filters/quick-fixes.min.txt",
        "ublock-unbreak.txt" to "https://ublockorigin.github.io/uAssets/filters/unbreak.min.txt",
    )
    private val MAX_AGE_MS = TimeUnit.DAYS.toMillis(4)
    private val RETRY_MS = TimeUnit.HOURS.toMillis(1)
    private const val LOAD_WAIT_MS = 5_000L
    private const val MAX_BYTES = 20L * 1024 * 1024

    @Volatile
    var engine: FilterEngine? = null
        private set

    private val running = AtomicBoolean(false)
    @Volatile private var checkedAt = 0L

    /** Set while saved lists are being read; opens once they are in use. */
    @Volatile private var loading: CountDownLatch? = null

    /**
     * Waits for the saved lists, so the first page after the app starts is filtered too. Not for a
     * download. Never call it on the main thread.
     */
    fun awaitLoaded() {
        loading?.await(LOAD_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    /** Cheap to call often: loads what is saved, then downloads what is missing or old. */
    fun refresh(context: Context) {
        val now = System.currentTimeMillis()
        if (engine != null && now - checkedAt < RETRY_MS) return
        if (!running.compareAndSet(false, true)) return
        checkedAt = now
        val dir = File(context.applicationContext.filesDir, "filters")
        val firstLoad = if (engine == null) CountDownLatch(1).also { loading = it } else null
        Thread {
            try {
                dir.mkdirs()
                if (engine == null) load(dir)
                firstLoad?.countDown()
                // Lists an earlier version of the app kept under another name.
                File(dir, "ublock.txt").delete()
                val stale = SOURCES.filterKeys { name ->
                    val file = File(dir, name)
                    !file.exists() || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS
                }
                val changed = stale.count { (name, url) -> download(url, File(dir, name)) }
                if (changed > 0) load(dir)
            } catch (_: Exception) {
                // No network or a full disk: the saved or built-in rules keep working.
            } catch (_: OutOfMemoryError) {
                engine = null
            } finally {
                firstLoad?.countDown()
                running.set(false)
            }
        }.start()
    }

    private fun load(dir: File) {
        val files = SOURCES.keys.map { File(dir, it) }.filter { it.exists() }
        if (files.isEmpty()) return
        val builder = FilterEngine.Builder()
        files.forEach { file ->
            file.useLines { lines -> lines.forEach { builder.add(it) } }
            builder.endOfList()
        }
        engine = builder.build()
    }

    private fun download(url: String, target: File): Boolean {
        val temp = File(target.parentFile, target.name + ".part")
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            try {
                if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
                connection.inputStream.use { input ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_BYTES) throw IOException("List too large")
                            out.write(buffer, 0, read)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            // A Wi-Fi login page answers 200 too: a filter list starts with a header or a comment.
            val first = temp.useLines { it.firstOrNull().orEmpty() }
            if (!first.startsWith("[") && !first.startsWith("!")) throw IOException("Not a filter list")
            temp.renameTo(target) || run { temp.copyTo(target, overwrite = true); true }
        } catch (_: Exception) {
            false
        } finally {
            temp.delete()
        }
    }
}
