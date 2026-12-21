package com.vgallery.app.ui.browser

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** The search engine the omnibox uses when the typed text is not an address. */
enum class SearchEngine(val id: String, val label: String, private val template: String) {
    GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BRAVE("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
    BING("bing", "Bing", "https://www.bing.com/search?q=%s"),
    STARTPAGE("startpage", "Startpage", "https://www.startpage.com/do/search?query=%s"),
    ECOSIA("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s");

    fun searchUrl(query: String): String = template.replace("%s", Uri.encode(query))

    companion object {
        fun fromId(id: String?): SearchEngine =
            entries.firstOrNull { it.id == id } ?: GOOGLE
    }
}

/** One tab of the saved browser session. */
data class SavedTab(val url: String, val title: String, val muted: Boolean)

/** The tabs to bring back on the next launch, and which one was open. */
data class SavedSession(val tabs: List<SavedTab>, val activeIndex: Int) {
    fun toJson(): String = JSONObject().apply {
        put("active", activeIndex)
        put(
            "tabs",
            JSONArray(
                tabs.map {
                    JSONObject().apply {
                        put("url", it.url)
                        put("title", it.title)
                        put("muted", it.muted)
                    }
                },
            ),
        )
    }.toString()

    companion object {
        private const val MAX_TABS = 30

        /** Only real web pages are worth restoring; the new-tab page is not. */
        fun isRestorable(url: String): Boolean =
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

        fun parse(raw: String): SavedSession? = runCatching {
            if (raw.isBlank()) return null
            val root = JSONObject(raw)
            val array = root.optJSONArray("tabs") ?: return null
            val tabs = buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val url = obj.optString("url")
                    if (!isRestorable(url)) continue
                    add(SavedTab(url, obj.optString("title"), obj.optBoolean("muted", false)))
                }
            }.take(MAX_TABS)
            if (tabs.isEmpty()) null
            else SavedSession(tabs, root.optInt("active", 0).coerceIn(0, tabs.lastIndex))
        }.getOrNull()
    }
}
