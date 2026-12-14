package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class HtmlSourceEditTest {
    @Test
    fun rewritesExistingAttributesWithoutNormalizingUnchangedMarkup() {
        val html = "<!--lead-->\r\n<A  HReF = '/old?a=1&amp;b=2'\r\tID=x href=ignored  hidden>🌍&copy;</A>  "
        val parsed = HtmlParser.parseWithSource(html)
        val link = parsed.root.querySelector("a[href]")!!
        val url = "/a?b=\"<&>'\r\nend\u00a0"
        val edits = listOf(
            parsed.attributeEdit(link, "hidden", "until-found"),
            parsed.attributeEdit(link, "href", url),
            HtmlSourceEdit(parsed.tokens.first().range, ""),
        )
        val expected = "\r\n<A  HReF=\"/a?b=&quot;&lt;&amp;&gt;'&#13;\nend&nbsp;\"\r\tID=x " +
            "href=ignored  hidden=\"until-found\">🌍&copy;</A>  "
        assertEquals(expected, parsed.rewrite(edits))
        assertEquals(url, HtmlParser.parse(expected).querySelector("a")!!["href"])
        assertEquals("/old?a=1&b=2", link["href"])
        assertEquals(html, parsed.rewrite(emptyList()))
        assertFailsWith<IllegalArgumentException> { parsed.attributeEdit(link, "unknown", "a") }
        assertFailsWith<IllegalArgumentException> { parsed.attributeEdit(link, "href", "\u0000") }
        assertFailsWith<IllegalArgumentException> { parsed.attributeEdit(parsed.root.body, "x", "a") }
    }

    @Test
    fun adjacentEditsAndOrderedInsertionsAreAllowed() {
        val parsed = HtmlParser.parseFragmentWithSource("<b>abc</b>")
        fun edit(start: Int, end: Int, text: String) = HtmlSourceEdit(HtmlSourceRange(start, end), text)
        val edits = listOf(
            edit(4, 6, "C"), edit(3, 4, "A"), edit(3, 3, "1"), edit(3, 3, "2"), edit(4, 4, "B"),
            edit(0, 0, "before"), edit(10, 10, "after"),
        )
        val out = StringBuilder("prefix")
        parsed.writeEditedTo(out, edits)
        assertEquals("prefixbefore<b>12ABC</b>after", out.toString())
    }

    @Test
    fun validatesBeforeWriting() {
        val parsed = HtmlParser.parseWithSource("<p>abcd")
        val first = HtmlSourceEdit(HtmlSourceRange(3, 5), "ok")
        for (invalid in listOf(
            HtmlSourceRange(4, 6), HtmlSourceRange(4, 4), HtmlSourceRange(-1, 0),
            HtmlSourceRange(7, 6), HtmlSourceRange(7, 8), first.range,
        )) {
            val out = StringBuilder("untouched")
            assertFailsWith<IllegalArgumentException> {
                parsed.writeEditedTo(out, listOf(first, HtmlSourceEdit(invalid, "x")))
            }
            assertEquals("untouched", out.toString())
        }
    }

    @Test
    fun renamedImageRetainsItsOriginalSource() {
        val parsed = HtmlParser.parseWithSource("<IMAGE SRC=a>")
        val image = parsed.root.querySelector("img")!!
        assertEquals("image", (parsed.startTagOf(image)!!.token as HtmlToken.StartTag).name)
        val edit = parsed.attributeEdit(image, "src", "b")
        assertEquals("<IMAGE SRC=\"b\">", parsed.rewrite(listOf(edit)))
    }

    @Test
    fun adjustsSvgKeysAndRetainsNonstandardNames() {
        val parsed = HtmlParser.parseFragmentWithSource("<svg viewBox='x'/><p =odd=x>")
        val svg = parsed.root.children.first()
        val p = parsed.root.children.last()
        val edits = listOf(parsed.attributeEdit(svg, "viewBox", "0 0 1 1"), parsed.attributeEdit(p, "=odd", "y"))
        assertEquals("<svg viewBox=\"0 0 1 1\"/><p =odd=\"y\">", parsed.rewrite(edits))
    }
}
