package app.circleselect.core.search

import java.net.URLEncoder

/** Where selected text is searched. [template] has %s where the text goes. */
enum class TextEngine(val id: String, val label: String, val template: String) {
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
    BRAVE("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
    STARTPAGE("startpage", "Startpage", "https://www.startpage.com/do/search?query=%s"),
    CUSTOM("custom", "Custom", "");

    companion object {
        val DEFAULT = DUCKDUCKGO
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Where a circled image is searched. Each gets the image through its own upload form. */
enum class ImageEngine(val id: String, val label: String, val origin: String) {
    BING("bing", "Bing Visual Search", "https://www.bing.com/"),
    LENS("lens", "Google Lens", "https://lens.google.com/"),
    YANDEX("yandex", "Yandex Images", "https://yandex.com/"),
    TINEYE("tineye", "TinEye", "https://tineye.com/");

    /** The short name used in the search sheet and the question before sending. */
    val shortLabel: String get() = when (this) {
        BING -> "Bing"
        LENS -> "Google Lens"
        YANDEX -> "Yandex"
        TINEYE -> "TinEye"
    }

    companion object {
        val DEFAULT = BING
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

object SearchUrls {
    /** A custom address is usable when it is a web address with %s in it. */
    fun isValidTemplate(template: String): Boolean {
        val t = template.trim()
        return (t.startsWith("https://") || t.startsWith("http://")) && t.contains("%s") && t.length > "https://%s".length
    }

    /** The address that searches [query], or null when [template] isn't usable. */
    fun text(template: String, query: String): String? {
        if (!isValidTemplate(template)) return null
        val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        return template.trim().replace("%s", q)
    }
}
