package app.circleselect.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    @Test
    fun textAddressesEncodeTheQuery() {
        assertEquals("https://duckduckgo.com/?q=caf%C3%A9%20%26%20tea", SearchUrls.text(TextEngine.DUCKDUCKGO.template, " café & tea "))
        assertEquals("https://example.org/s?x=a%2Fb&y=1", SearchUrls.text("https://example.org/s?x=%s&y=1", "a/b"))
    }

    @Test
    fun customAddressNeedsWebAndPlaceholder() {
        assertTrue(SearchUrls.isValidTemplate("https://search.example/?q=%s"))
        assertFalse(SearchUrls.isValidTemplate("https://search.example/?q="))
        assertFalse(SearchUrls.isValidTemplate("javascript:alert(%s)"))
        assertNull(SearchUrls.text("ftp://x/%s", "a"))
    }

    @Test
    fun unknownIdsFallBackToDefaults() {
        assertEquals(TextEngine.DUCKDUCKGO, TextEngine.byId("nope"))
        assertEquals(ImageEngine.BING, ImageEngine.byId(null))
        assertEquals(ImageEngine.TINEYE, ImageEngine.byId("tineye"))
    }

    @Test
    fun uploadPageCarriesTheImageAndEscapesText() {
        for (e in ImageEngine.entries) {
            val p = ImageUpload.page(e, "QUJD+/==", "en-US", "Sending <image>", "Couldn't \"send\"", "Try again")
            assertTrue(p.contains("var IMG = \"QUJD+/==\""))
            assertTrue(p.contains("Sending &lt;image&gt;"))
            assertTrue(p.contains("\"Couldn't \\\"send\\\"\""))
            assertFalse(p.contains("<image>"))
        }
        assertTrue(ImageUpload.page(ImageEngine.LENS, "QQ==", "en-US", "s", "f", "r").contains("hl=en-US"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun uploadPageRejectsNonBase64() {
        ImageUpload.page(ImageEngine.BING, "\";alert(1);//", "en", "s", "f", "r")
    }
}
