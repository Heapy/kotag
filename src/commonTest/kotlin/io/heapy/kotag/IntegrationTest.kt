package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class IntegrationTest {
    @Test
    fun repeatingCustomNamesStillObserveExactTextAndAsciiCaseFolding() {
        // Java-style hash collisions must never substitute another name or an unnormalized value.
        val html = "<!--" + " ".repeat(2048) + "--><FooBar DATA-kEy='v'>FooBar</FOOBAR>" +
            "<X-自 DATA-É=v data-é=x>\u0000</X-自><X-自 data-\u0000='ok'>a\r\nb\rc</x-自>" +
            "<svg><foreignObject data-x='1' viewBox='2' preserveAspectRatio='3'></foreignObject></svg>"
        val root = HtmlParser.parseFragment(html)
        assertEquals(listOf("foobar", "x-自", "x-自", "svg"), root.children.map { it.tagName })
        assertEquals("FooBar", root.children.first().textContent)
        assertEquals("v", root.children.first()["data-key"])
        assertEquals(mapOf("data-É" to "v", "data-é" to "x"), root.children[1].attributes)
        assertEquals("ok", root.children[2]["data-\ufffd"])
        assertEquals("a\nb\nc", root.children[2].textContent)
        assertEquals(mapOf("data-x" to "1", "viewBox" to "2", "preserveAspectRatio" to "3"),
            root.querySelector("foreignObject")!!.attributes)
        assertEquals(root.outerHtml(), HtmlParser.parseFragment(html.chunked(3).asSequence()).outerHtml())
        val colliding = HtmlParser.parseFragment(sequenceOf("<x-an><x-C0><X-an>"))
        assertEquals(listOf("x-an", "x-c0", "x-an"), colliding.getElementsByTagName("*").map { it.tagName })
    }

    @Test
    fun completeAttributeMapsAndDuplicatesAtBothStorageSizes() {
        for (size in listOf(1, 2, 4, 16, 17, 1000)) {
            val html = buildString {
                append("<x")
                repeat(size) { append(" a$it='$it'") }
                append(" A0=ignored a").append(size - 1).append("=ignored>")
            }
            val result = HtmlParser.parseFragmentWithSource(html)
            val actual = result.root.children.single().attributes
            val expected = (0 until size).associate { "a$it" to it.toString() }
            assertEquals(expected, actual)
            assertEquals(actual, expected)
            assertEquals(expected.hashCode(), actual.hashCode())
            assertEquals(expected.entries.toList(), actual.entries.toList())
            assertEquals(actual.entries.toList(), expected.entries.toList())
            assertEquals(expected.entries.hashCode(), actual.entries.hashCode())
            val iterator = actual.entries.iterator()
            val entry = iterator.next()
            assertEquals("a0=0", entry.toString())
            assertFalse(entry.equals(null))
            assertFalse(entry == mapOf("a0" to "other").entries.first())
            assertFalse(entry == mapOf("other" to "0").entries.first())
            for (i in 1 until size) assertEquals("a$i", iterator.next().key)
            assertFalse(iterator.hasNext())
            assertFailsWith<NoSuchElementException> { iterator.next() }
            assertFalse("missing" in actual)
            assertEquals(2, result.errors.size)
            assertEquals("a0='0'", result.tokens.single().attributeRanges.getValue("a0").textIn(html))
        }
    }

    @Test
    fun serializationDoesNotCrossSubtreeOrTemplateBoundaries() {
        val html = "<!doctype html><!--before--><?x y?><body><div><template><template>x</template>" +
            "<script>1<2</script><img alt='a&amp;b'></template></div><p>next"
        val doc = HtmlParser.parse(html)
        assertEquals("", doc.doctype!!.textContent)
        assertEquals("before", doc.childNodes[1].textContent)
        assertEquals("y", doc.childNodes[2].textContent)
        val div = doc.querySelector("div")!!
        val template = div.children.single()
        val contents = template.content!!
        val nested = contents.children.first()
        val body = "<template>x</template><script>1<2</script><img alt=\"a&amp;b\">"
        assertEquals(body, template.innerHtml())
        assertEquals(body, contents.outerHtml())
        assertEquals("<template>x</template>", nested.outerHtml())
        assertEquals("<div><template>$body</template></div>", div.outerHtml())
        assertEquals("<p>next</p>", div.nextSibling!!.outerHtml())
        for (node in listOf(doc, div, template, contents, nested)) {
            val output = StringBuilder("prefix")
            node.writeOuterHtmlTo(output)
            assertEquals("prefix" + node.outerHtml(), output.toString())
            output.clear()
            node.writeInnerHtmlTo(output)
            assertEquals(node.innerHtml(), output.toString())
        }
        assertSame(div, div.nextSibling!!.previousSibling)
    }

    @Test
    fun sourceAndStreamRespectAncestorContext() {
        val doc = HtmlParser.parse("<!doctype html><form><div id=context></div></form>")
        val context = doc.getElementById("context")!!
        val html = "<form><p id=p>one</p></form><hr>"
        val result = HtmlParser.parseFragmentWithSource(html, context)
        assertEquals("<p id=\"p\">one</p><hr>", result.root.innerHtml())
        assertEquals(result.root.innerHtml(), HtmlParser.parseFragment(html.chunked(2).asSequence(), context).innerHtml())
        val range = result.startTagOf(result.root.querySelector("#p")!!)!!.range
        assertTrue(range.start in range)
        assertFalse(range.start - 1 in range)
        assertFalse(range.endExclusive in range)
        assertEquals("<p id=p>", range.textIn(html))
        assertTrue(context.childNodes.isEmpty())
    }

    @Test
    fun selectDefaultsAndDisabledAncestry() {
        fun selected(size: String): HtmlElement = HtmlParser.parseFragment(
            "<select size='$size'><button><selectedcontent>old</selectedcontent></button>" +
                "<optgroup disabled><option id=a>A</optgroup><optgroup><option id=b><b>B</b></optgroup></select>",
        ).children.single()
        for (size in listOf("  +01", "garbage", "1")) {
            val select = selected(size)
            assertEquals("<b>B</b>", select.querySelector("selectedcontent")!!.innerHtml())
            assertEquals("b", select.querySelector(":checked")?.get("id"))
            assertTrue(select.querySelector("#a")!!.matches(":disabled"))
            assertTrue(select.querySelector("#b")!!.matches(":enabled"))
        }
        val list = selected("02")
        assertNull(list.querySelector(":checked"))
        assertEquals("", list.querySelector("selectedcontent")!!.innerHtml())
        val grouped = HtmlParser.parseFragment("<select disabled><optgroup><option>x</select>")
        assertEquals(3, grouped.select(":disabled").count())
        val detached = HtmlParser.parseFragment("<div><option id=only>one</div>")
        assertEquals("only", detached.querySelector(":enabled")?.get("id"))
        assertNull(detached.querySelector("option")!!.closest("select"))
    }

    @Test
    fun nestedFormattingUsesSeparateScopeCounts() {
        val prefix = (1..15).joinToString("") { "<b id=b$it>" }
        val table = HtmlParser.parseFragment(
            "<table><tr><td>$prefix" + "<i>".repeat(6) + "x<p>one<td><i>next</table>",
        )
        val cells = table.getElementsByTagName("td")
        assertEquals(6, cells.first().getElementsByTagName("i").size)
        assertEquals(1, cells.last().getElementsByTagName("i").size)
        assertNull(cells.last().querySelector("b"))
        val text = HtmlParser.parseFragment("<p>$prefix" + "<i>".repeat(6) + "x<p>one")
        assertEquals(3, text.children.last().getElementsByTagName("i").size)
    }

    @Test
    fun foreignIntegrationAndNamespaces() {
        val html = "<svg xmlns='urn:s' xmlns:xlink='urn:x'><a xlink:href='#x'/></svg><math><mi>x</mi></math>"
        val root = HtmlParser.parseFragment(html)
        val svg = root.children.first()
        assertEquals(AttributeNamespace.XMLNS, svg.attributeNamespace("xmlns"))
        assertEquals(AttributeNamespace.XMLNS, svg.attributeNamespace("xmlns:xlink"))
        assertEquals("a", root.querySelector(":any-link")?.tagName)
        assertEquals(1, root.select(":link").count())
        val escaped = "<svg><foreignObject><svg><g><p><title>ok&amp;<![CDATA[x]]></title></p>"
        val tokens = HtmlParser.tokens(escaped).toList()
        assertEquals("ok&<![CDATA[x]]>", tokens.filterIsInstance<HtmlToken.Text>().single().data)
        assertEquals(tokens, HtmlParser.parseWithSource(escaped).tokens.map { it.token })
    }

    @Test
    fun publicDoctypeIdentifiersDistinguishEmptySystemId() {
        for (type in listOf("Transitional", "Frameset")) {
            val start = "<!doctype html PUBLIC '-//W3C//DTD HTML 4.01 $type//EN'"
            assertEquals(DocumentMode.QUIRKS, HtmlParser.parse("$start ''>").mode)
            assertEquals(DocumentMode.QUIRKS, HtmlParser.parse("$start>").mode)
            assertEquals(DocumentMode.LIMITED_QUIRKS, HtmlParser.parse("$start 'example'>").mode)
        }
    }

    @Test
    fun exactLegacyPublicIdsEnableQuirksButLongerNamesDoNot() {
        for (id in listOf("hTmL", "-/W3C/DTD HTML 4.0 Transitional/EN", "-//W3O//DTD W3 HTML Strict 3.0//EN//")) {
            fun parse(publicId: String) = HtmlParser.parse("<!doctype html PUBLIC '$publicId'><p id=Word>")
            val exact = parse(id)
            assertEquals(DocumentMode.QUIRKS, exact.mode)
            assertEquals("Word", exact.querySelector("#word")?.get("id"))
            val extended = parse("$id!")
            assertEquals(DocumentMode.NO_QUIRKS, extended.mode)
            assertNull(extended.querySelector("#word"))
        }
    }

    @Test
    fun forgivingAndStrictSelectorSyntax() {
        val root = HtmlParser.parseFragment("<p class='-one --two' data-title='�'>")
        val item = root.querySelector(".-one.--two")!!
        assertTrue(item.matches("[data-title='\u0000']"))
        assertTrue(item.matches(":where(:unsupported(\\,, \"string)\"), p)"))
        assertTrue(item.matches(":is(:bad(\"a\\\"b\"), p)"))
        assertTrue(item.matches("/* comment */ p /* comment */"))
        assertFalse(item.matches(":is(:bad)"))
        for (invalid in listOf(":-unknown", "p:nth-child(other)", ":not(:unsupported(x))", "[a='x\ny']", "-")) {
            assertFailsWith<HtmlSelectorException> { root.select(invalid) }
        }
    }
}
