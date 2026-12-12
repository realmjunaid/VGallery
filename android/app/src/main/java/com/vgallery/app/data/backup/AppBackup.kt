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

    suspend fun importJson(preferences: AppPreferences, raw: String): Boolean = runCatching {
        val root = JSONObject(raw)
        val version = root.optInt("version", 0)
        if (version > VERSION) error("Unsupported backup version")

        root.optString("themeMode").takeIf { it.isNotBlank() }?.let { stored ->
            ThemeMode.entries.firstOrNull { it.name == stored }?.let { preferences.updateThemeMode(it) }
        }
        root.optString("accentChoice").takeIf { it.isNotBlank() }?.let { stored ->
            AccentChoice.entries.firstOrNull { it.name == stored }?.let { preferences.updateAccent(it) }
        }
        if (root.has("amoledBlack")) {
            preferences.updateAmoledBlack(root.getBoolean("amoledBlack"))
        }
        if (root.has("groupSimilarFolders")) {
            preferences.updateGroupSimilarFolders(root.getBoolean("groupSimilarFolders"))
        }
        if (root.has("autoAdvanceDelaySeconds")) {
            preferences.updateAutoAdvanceDelay(root.getInt("autoAdvanceDelaySeconds"))
        }
        if (root.has("videoSeekSkipSeconds")) {
            preferences.updateVideoSeekSkipSeconds(root.getInt("videoSeekSkipSeconds"))
        }
        root.optString("tagFoldersJson").takeIf { it.isNotBlank() }?.let {
            preferences.setTagFoldersJson(it)
        }
        root.optString("browserBookmarksJson").takeIf { it.isNotBlank() }?.let {
            preferences.setBrowserBookmarksJson(it)
        }
        root.optString("browserHomeShortcutsJson").takeIf { it.isNotBlank() }?.let {
            preferences.setBrowserHomeShortcutsJson(it)
        }
        root.optString("browserHistoryJson").takeIf { it.isNotBlank() }?.let {
            preferences.setBrowserHistoryJson(it)
        }
        root.optString("browserSavedPagesJson").takeIf { it.isNotBlank() }?.let {
            preferences.setBrowserSavedPagesJson(it)
        }
        if (root.has("browserAdBlock")) {
            preferences.setBrowserAdBlockEnabled(root.getBoolean("browserAdBlock"))
        }
        root.optJSONArray("adBlockExceptions")?.let { arr ->
            preferences.setAdBlockExceptions(jsonArrayToSet(arr))
        }
        root.optJSONArray("desktopSiteHosts")?.let { arr ->
            preferences.setDesktopSiteHosts(jsonArrayToSet(arr))
        }
        root.optJSONArray("popupSiteHosts")?.let { arr ->
            preferences.setPopupSiteHosts(jsonArrayToSet(arr))
        }
        if (root.has("downloadWifiOnly")) {
            preferences.setDownloadWifiOnly(root.getBoolean("downloadWifiOnly"))
        }
        if (root.has("downloadSpeedLimitKbps")) {
            preferences.setDownloadSpeedLimitKbps(root.getInt("downloadSpeedLimitKbps"))
        }
        true
    }.getOrDefault(false)

    private fun jsonArrayToSet(arr: JSONArray): Set<String> =
        buildSet {
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
}