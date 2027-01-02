package app.circleselect.search

import android.content.Context
import app.circleselect.core.search.ImageEngine
import app.circleselect.core.search.SearchUrls
import app.circleselect.core.search.TextEngine

/** The search engines picked in settings, and whether to ask before sending an image. */
class SearchPrefs(context: Context) {
    private val p = context.getSharedPreferences("search", Context.MODE_PRIVATE)

    var textEngine: TextEngine
        get() = TextEngine.byId(p.getString("text", null))
        set(v) = p.edit().putString("text", v.id).apply()

    /** A search address with %s where the text goes, for the Custom text engine. */
    var customTemplate: String
        get() = p.getString("custom", "").orEmpty()
        set(v) = p.edit().putString("custom", v.trim()).apply()

    var imageEngine: ImageEngine
        get() = ImageEngine.byId(p.getString("image", null))
        set(v) = p.edit().putString("image", v.id).apply()

    /** Ask before the first image is sent to an engine. On until Don't ask again is ticked. */
    var askBeforeImage: Boolean
        get() = p.getBoolean("ask_image", true)
        set(v) = p.edit().putBoolean("ask_image", v).apply()

    /** The address template for [engine], falling back to DuckDuckGo when Custom isn't usable. */
    fun template(engine: TextEngine): String =
        if (engine == TextEngine.CUSTOM) customTemplate.takeIf(SearchUrls::isValidTemplate) ?: TextEngine.DEFAULT.template else engine.template
}
