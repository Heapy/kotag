package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class SourceTest {
    @Test
    fun spansUseOriginalOffsetsAndFirstAttributes() {
        val html = "\r\n<H2 ID='a&amp;b' \tDATA-x disabled id=other>🌍\r\nHello</H2>"
        val result = HtmlParser.parseWithSource(html)
        val heading = result.root.getElementById("a&b")!!
        val start = result.startTagOf(heading)!!
        assertEquals("<H2 ID='a&amp;b' \tDATA-x disabled id=other>", start.range.textIn(html))
        assertEquals("ID='a&amp;b'", start.attributeRanges.getValue("id").textIn(html))
        assertEquals("DATA-x", start.attributeRanges.getValue("data-x").textIn(html))
        assertEquals("disabled", start.attributeRanges.getValue("disabled").textIn(html))
        assertEquals("a&b", assertIs<HtmlToken.StartTag>(start.token).attributes["id"])
        assertNull(result.startTagOf(result.root.body))
        assertSame(start, result.tokenAt(html.indexOf("other")))
        val text = result.tokenAt(start.range.endExclusive)!!
        assertEquals("🌍\r\nHello", text.range.textIn(html))
        assertEquals("🌍\nHello", assertIs<HtmlToken.Text>(text.token).data)
        assertEquals("</H2>", result.endTagOf(heading)!!.range.textIn(html))
        assertNull(result.tokenAt(-1))
        assertNull(result.tokenAt(html.length))
        assertEquals("duplicate-attribute", result.errors.single().code)
        assertEquals(html.indexOf("=other"), result.errors.single().position.offset)
        assertEquals(HtmlSourcePosition(html.length, 3, 11), result.positionAt(html.length))
    }

    @Test
    fun errorsUseUtf16ColumnsAndPreserveInputOrder() {
        val html = "a\r\n🌍&#0;\r&madeup;<!--"
        val result = HtmlParser.parseWithSource(html)
        assertEquals(
            listOf(
                HtmlParseError("null-character-reference", HtmlSourcePosition(9, 2, 7)),
                HtmlParseError("unknown-named-character-reference", HtmlSourcePosition(17, 3, 8)),
                HtmlParseError("eof-in-comment", HtmlSourcePosition(22, 3, 13)),
            ),
            result.errors,
        )
        assertFalse(result.errorsTruncated)
        assertEquals(result.errors.take(2), HtmlParser.parseWithSource(html, maxErrors = 2).errors)
        assertTrue(HtmlParser.parseWithSource(html, maxErrors = 2).errorsTruncated)
        assertTrue(HtmlParser.parseWithSource(html, maxErrors = 0).errorsTruncated)
        assertFalse(HtmlParser.parseWithSource("<p>fine", maxErrors = 0).errorsTruncated)
        assertFailsWith<IllegalArgumentException> { result.positionAt(-1) }
        assertFailsWith<IllegalArgumentException> { result.positionAt(html.length + 1) }
        assertFailsWith<IllegalArgumentException> { HtmlParser.parseWithSource("", maxErrors = -1) }
    }

    @Test
    fun truncationKeepsEarliestErrorsWithinEachToken() {
        val html = "<p a='&#0;\u0000'b=&bad;=>\u0000&#0;<script><!--\u0000"
        val all = HtmlParser.parseWithSource(html).errors
        assertEquals(
            listOf(
                "null-character-reference", "unexpected-null-character", "missing-whitespace-between-attributes",
                "unknown-named-character-reference", "unexpected-character-in-unquoted-attribute-value",
                "unexpected-null-character", "null-character-reference", "unexpected-null-character",
                "eof-in-script-html-comment-like-text",
            ),
            all.map { it.code },
        )
        for (limit in 0..all.size) {
            val result = HtmlParser.parseWithSource(html, maxErrors = limit)
            assertEquals(all.take(limit), result.errors)
            assertEquals(limit < all.size, result.errorsTruncated)
        }
    }

    @Test
    fun treeCorrectionDoesNotInventSpans() {
        val html = "<tr><td>one<td>two</tr>"
        val result = HtmlParser.parseFragmentWithSource(html, "TABLE")
        val group = result.root.children.single()
        assertNull(result.startTagOf(group))
        val row = group.children.single()
        assertEquals("</tr>", result.endTagOf(row)!!.range.textIn(html))
        for (cell in row.children) {
            assertEquals("<td>", result.startTagOf(cell)!!.range.textIn(html))
            assertNull(result.endTagOf(cell))
        }
        val formatting = HtmlParser.parseFragmentWithSource("<p><b>one<p>two")
        val bold = formatting.root.getElementsByTagName("b")
        assertEquals(2, bold.size)
        assertEquals("<b>", formatting.startTagOf(bold.first())!!.range.textIn(formatting.source))
        assertNull(formatting.startTagOf(bold.last()))
    }

    @Test
    fun explicitDocumentAndForeignTagsAndIgnoredSyntax() {
        val html = "<html><head></head><body></><svg><foreignObject>A</foreignObject></svg></body></html>"
        val result = HtmlParser.parseWithSource(html)
        assertNull(result.tokenAt(html.indexOf("</>")))
        assertEquals("missing-end-tag-name", result.errors.single().code)
        for (element in result.root.getElementsByTagName("*")) {
            assertEquals("<" + element.tagName + ">", result.startTagOf(element)!!.range.textIn(html))
            assertEquals("</" + element.tagName + ">", result.endTagOf(element)!!.range.textIn(html))
        }
    }

    @Test
    fun tokensAreStableAndRawTextUsesTreeContext() {
        val html = "<!doctype html><!--x--><?test y?><script>a<b&copy;</script><p>A&amp;B"
        val result = HtmlParser.parseWithSource(html)
        assertEquals(
            listOf(
                HtmlToken.Doctype("html", null, null, false),
                HtmlToken.Comment("x"),
                HtmlToken.ProcessingInstruction("test", "y"),
                HtmlToken.StartTag("script", emptyMap(), false),
                HtmlToken.Text("a<b&copy;"),
                HtmlToken.EndTag("script"),
                HtmlToken.StartTag("p", emptyMap(), false),
                HtmlToken.Text("A&B"),
            ),
            result.tokens.map { it.token },
        )
        assertEquals(html, result.tokens.joinToString("") { it.range.textIn(html) })
        assertFailsWith<HtmlNodeLimitException> { HtmlParser.parseWithSource(html, maxNodes = 2) }
    }
}
