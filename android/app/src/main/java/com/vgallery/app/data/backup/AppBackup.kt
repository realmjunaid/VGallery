package com.vgallery.app.data.backup

import com.vgallery.app.data.preferences.AccentChoice
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.data.preferences.ThemeMode
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

object AppBackup {
    const val VERSION = 1

    suspend fun exportJson(preferences: AppPreferences): String {
        val theme = preferences.themeSettings.first()
        val settings = preferences.settings.first()
        return JSONObject().apply {
            put("version", VERSION)
            put("themeMode", theme.mode.name)
            put("accentChoice", theme.accent.name)
            put("amoledBlack", theme.amoledBlack)
            put("groupSimilarFolders", settings.groupSimilarFolders)
            put("autoAdvanceDelaySeconds", settings.autoAdvanceDelaySeconds)
            put("videoSeekSkipSeconds", settings.videoSeekSkipSeconds)
            put("tagFoldersJson", preferences.tagFoldersJson.first())
            put("browserBookmarksJson", preferences.browserBookmarksJson.first())
            put(
                "browserHomeShortcutsJson",
                preferences.browserHomeShortcutsJson.first() ?: "[]",
            )
            put("browserHistoryJson", preferences.browserHistoryJson.first())
            put("browserSavedPagesJson", preferences.browserSavedPagesJson.first())
            put("browserAdBlock", preferences.browserAdBlockEnabled.first())
            put("adBlockExceptions", JSONArray(preferences.adBlockExceptions.first().toList()))
            put("desktopSiteHosts", JSONArray(preferences.desktopSiteHosts.first().toList()))
            put("popupSiteHosts", JSONArray(preferences.popupSiteHosts.first().toList()))
            put("downloadWifiOnly", preferences.downloadWifiOnly.first())
            put("downloadSpeedLimitKbps", preferences.downloadSpeedLimitKbps.first())
        }.toString(2)
    }

    /**
     * Everything a backup can restore, already parsed and validated. Applying it is then a
     * plain sequence of writes over a model that cannot fail halfway: a corrupt field rejects
     * the whole file before a single setting has been touched, instead of leaving the app
     * half-imported and reporting failure.
     */
    private data class ImportedSettings(
        val themeMode: ThemeMode?,
        val accent: AccentChoice?,
        val amoledBlack: Boolean?,
        val groupSimilarFolders: Boolean?,
        val autoAdvanceDelaySeconds: Int?,
        val videoSeekSkipSeconds: Int?,
        val tagFoldersJson: String?,
        val browserBookmarksJson: String?,
        val browserHomeShortcutsJson: String?,
        val browserHistoryJson: String?,
        val browserSavedPagesJson: String?,
        val browserAdBlock: Boolean?,
        val adBlockExceptions: Set<String>?,
        val desktopSiteHosts: Set<String>?,
        val popupSiteHosts: Set<String>?,
        val downloadWifiOnly: Boolean?,
        val downloadSpeedLimitKbps: Int?,
    )

    /** Parses and validates the whole backup, or throws. Never touches [AppPreferences]. */
    private fun parse(raw: String): ImportedSettings {
        val root = JSONObject(raw)
        val version = root.optInt("version", 0)
        if (version > VERSION) error("Unsupported backup version")

        // getBoolean/getInt/getString throw on a wrong type, which rejects the file up front.
        fun bool(name: String): Boolean? = if (root.has(name)) root.getBoolean(name) else null
        fun int(name: String): Int? = if (root.has(name)) root.getInt(name) else null
        fun text(name: String): String? =
            if (root.has(name)) root.getString(name).takeIf { it.isNotBlank() } else null

        // JSON payloads restored verbatim must themselves be readable, or the app would
        // come back with a setting it can never parse.
        fun jsonText(name: String): String? = text(name)?.also { value ->
            JSONArray(value)
        }

        return ImportedSettings(
            themeMode = text("themeMode")?.let { stored ->
                ThemeMode.entries.firstOrNull { it.name == stored }
            },
            accent = text("accentChoice")?.let { stored ->
                AccentChoice.entries.firstOrNull { it.name == stored }
            },
            amoledBlack = bool("amoledBlack"),
            groupSimilarFolders = bool("groupSimilarFolders"),
            autoAdvanceDelaySeconds = int("autoAdvanceDelaySeconds"),
            videoSeekSkipSeconds = int("videoSeekSkipSeconds"),
            tagFoldersJson = jsonText("tagFoldersJson"),
            browserBookmarksJson = jsonText("browserBookmarksJson"),
            browserHomeShortcutsJson = jsonText("browserHomeShortcutsJson"),
            browserHistoryJson = jsonText("browserHistoryJson"),
            browserSavedPagesJson = jsonText("browserSavedPagesJson"),
            browserAdBlock = bool("browserAdBlock"),
            adBlockExceptions = root.optJSONArray("adBlockExceptions")?.let(::jsonArrayToSet),
            desktopSiteHosts = root.optJSONArray("desktopSiteHosts")?.let(::jsonArrayToSet),
            popupSiteHosts = root.optJSONArray("popupSiteHosts")?.let(::jsonArrayToSet),
            downloadWifiOnly = bool("downloadWifiOnly"),
            downloadSpeedLimitKbps = int("downloadSpeedLimitKbps"),
        )
    }

    suspend fun importJson(preferences: AppPreferences, raw: String): Boolean {
        val imported = runCatching { parse(raw) }.getOrElse { return false }

        // Each write reports its own outcome; a failing DataStore write still leaves the
        // settings already applied, so the import says so instead of pretending success.
        var ok = true
        fun record(written: Boolean) {
            if (!written) ok = false
        }

        imported.themeMode?.let { record(preferences.updateThemeMode(it)) }
        imported.accent?.let { record(preferences.updateAccent(it)) }
        imported.amoledBlack?.let { record(preferences.updateAmoledBlack(it)) }
        imported.groupSimilarFolders?.let { record(preferences.updateGroupSimilarFolders(it)) }
        imported.autoAdvanceDelaySeconds?.let { record(preferences.updateAutoAdvanceDelay(it)) }
        imported.videoSeekSkipSeconds?.let { record(preferences.updateVideoSeekSkipSeconds(it)) }
        imported.tagFoldersJson?.let { record(preferences.setTagFoldersJson(it)) }
        imported.browserBookmarksJson?.let { record(preferences.setBrowserBookmarksJson(it)) }
        imported.browserHomeShortcutsJson?.let { record(preferences.setBrowserHomeShortcutsJson(it)) }
        imported.browserHistoryJson?.let { record(preferences.setBrowserHistoryJson(it)) }
        imported.browserSavedPagesJson?.let { record(preferences.setBrowserSavedPagesJson(it)) }
        imported.browserAdBlock?.let { record(preferences.setBrowserAdBlockEnabled(it)) }
        imported.adBlockExceptions?.let { record(preferences.setAdBlockExceptions(it)) }
        imported.desktopSiteHosts?.let { record(preferences.setDesktopSiteHosts(it)) }
        imported.popupSiteHosts?.let { record(preferences.setPopupSiteHosts(it)) }
        imported.downloadWifiOnly?.let { record(preferences.setDownloadWifiOnly(it)) }
        imported.downloadSpeedLimitKbps?.let { record(preferences.setDownloadSpeedLimitKbps(it)) }
        return ok
    }

    private fun jsonArrayToSet(arr: JSONArray): Set<String> =
        buildSet {
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
}
