package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class HtmlParserTest {
    @Test
    fun idLookupIgnoresEmptyIdsAndReturnsTheFirstDuplicateInTreeOrder() {
        val html = "<div id=''></div><div id=t><p id=t></p></div><i id=T></i>"
        for (root in listOf(HtmlParser.parse(html), HtmlParser.parseFragment(html))) {
            assertNull(root.getElementById(""))
            assertEquals("div", root.querySelector("[id='']")?.tagName)
            val first = root.getElementById("t")!!
            assertEquals("div", first.tagName)
            assertSame(first.children.single(), first.getElementById("t"))
            assertEquals("i", root.getElementById("T")?.tagName)
        }
    }

    @Test
    fun emptyDocumentAndFragmentHaveDifferentRoots() {
        val document = HtmlParser.parse("")
        assertEquals("<html><head></head><body></body></html>", document.outerHtml())
        assertEquals(DocumentMode.QUIRKS, document.mode)
        assertSame(document, document.documentElement.parent)
        assertSame(document.documentElement, document.head.parent)
        assertSame(document.documentElement, document.body.parent)
        assertTrue(HtmlParser.parseFragment("").childNodes.isEmpty())
    }

    @Test
    fun documentNavigationAndText() {
        val doc = HtmlParser.parse("<!doctype html><title>A &amp; B</title><p id=p>Hi <b>there</b><!--!-->!</p>")
        assertEquals(DocumentMode.NO_QUIRKS, doc.mode)
        assertEquals("html", doc.doctype?.name)
        assertEquals("A & B", doc.head.textContent)
        val p = doc.body.children.single()
        assertSame(p, doc.getElementById("p"))
        assertNull(doc.getElementById("P"))
        assertSame(p, doc.getElementsByTagName("P").single())
        assertEquals(listOf("p", "b"), doc.body.getElementsByTagName("*").map { it.tagName })
        assertEquals("Hi there!", p.textContent)
        assertEquals("!", assertIs<HtmlComment>(p.childNodes[2]).data)
        assertSame(p, p.children.single().parent)
        assertEquals("Hi <b>there</b><!--!-->!", p.innerHtml())
    }

    @Test
    fun doctypeKeepsIdentifiersButSerializesTheName() {
        val doc = HtmlParser.parse("<!doctype HTML PUBLIC '-//W3C//DTD XHTML 1.0 Transitional//EN' 'example.dtd'>")
        assertEquals(DocumentMode.LIMITED_QUIRKS, doc.mode)
        assertEquals("-//W3C//DTD XHTML 1.0 Transitional//EN", doc.doctype?.publicId)
        assertEquals("example.dtd", doc.doctype?.systemId)
        assertEquals("<!DOCTYPE html>", doc.doctype?.outerHtml())
        assertEquals(DocumentMode.QUIRKS, HtmlParser.parse("<!doctype html PUBLIC '-//IETF//DTD HTML//EN'>").mode)
    }

    @Test
    fun attributeCasingBooleanDuplicateAndUnquotedSlash() {
        val fragment = HtmlParser.parseFragment("""<InPut READONLY data-Ä=a Data-Ä=b name='a>b' value=c/>""")
        val element = fragment.children.single()
        assertEquals("input", element.tagName)
        assertEquals("", element["readonly"])
        assertEquals("a", element["DATA-Ä"])
        assertNull(element["data-ä"])
        assertNull(element["type"])
        assertEquals("a>b", element["name"])
        assertEquals("c/", element["value"])
        assertEquals("""<input readonly="" data-Ä="a" name="a&gt;b" value="c/">""", element.outerHtml())
    }

    @Test
    fun entityDecodingIsContextSensitiveAndNonRecursive() {
        val p = HtmlParser.parseFragment(
            "<p a='&amp=1 &ampx &copy! &notit; &notin;'>&amp=1 &ampx &copy! &notit; &notin; &amp;lt; &unknown;</p>"
        ).children.single()
        assertEquals("&amp=1 &ampx ©! &notit; ∉", p["a"])
        assertEquals("&=1 &x ©! ¬it; ∉ &lt; &unknown;", p.textContent)
    }

    @Test
    fun numericAndMultiCodePointReferences() {
        val fragment = HtmlParser.parseFragment(
            "&#x1F680; &NotEqualTilde; &Afr; &#128 &#0; &#xd800; &#1114112; &#" +
                "9".repeat(200) + "; &#x; &#; &#١; &#13;"
        )
        assertEquals("🚀 ≂\u0338 𝔄 € � � � � &#x; &#; &#١; \r", fragment.textContent)
    }

    @Test
    fun textModesAndPreprocessing() {
        val doc = HtmlParser.parse(
            "<title>&lt;b> a\r\nb\rc</title><style>a>b { content: '&copy;' }</style>" +
                "<textarea>&#10;<b>&copy;\u0000</textarea><pre>\r\n x\r\n</pre><p>A\u0000B"
        )
        assertEquals("<b> a\nb\nc", doc.head.children.first().textContent)
        assertEquals("a>b { content: '&copy;' }", doc.head.children.last().innerHtml())
        assertEquals("<b>©�", doc.body.children[0].textContent)
        assertEquals(" x\n", doc.body.children[1].textContent)
        assertEquals("AB", doc.body.children[2].textContent)
    }

    @Test
    fun scriptDoubleEscapingAndLookalikeEndTags() {
        val data = "<!--<script>one</script>two--></scriptX>if(a<b) a = '&lt;';"
        val doc = HtmlParser.parse("<script>$data</ScRiPt ><p>after")
        assertEquals(data, doc.head.children.single().innerHtml())
        assertEquals("after", doc.body.textContent)
    }

    @Test
    fun scriptingFlagAffectsNoscriptOnlyAndNeverExecutesScripts() {
        val html = "<body><noscript><b>on</b>&amp;</noscript><script>document.write('x')</script>"
        val off = HtmlParser.parse(html)
        val on = HtmlParser.parse(html, scriptingEnabled = true)
        assertEquals("on&", off.body.children.first().textContent)
        assertEquals("<b>on</b>&amp;", on.body.children.first().textContent)
        assertEquals("<b>on</b>&amp;", on.body.children.first().innerHtml())
        assertEquals(2, on.body.children.size)
    }

    @Test
    fun contextControlsFragmentParsing() {
        val html = "<tr><td>A<td>B"
        assertEquals("AB", HtmlParser.parseFragment(html).innerHtml())
        assertEquals(
            "<tbody><tr><td>A</td><td>B</td></tr></tbody>",
            HtmlParser.parseFragment(html, "TABLE").innerHtml(),
        )
        assertEquals("<td>A</td><td>B</td>", HtmlParser.parseFragment(html, "tr").innerHtml())
        val text = "a&amp;</textarea><b>"
        assertEquals("a&</textarea><b>", HtmlParser.parseFragment(text, "textarea").textContent)
        assertEquals(text, HtmlParser.parseFragment(text, "script").textContent)
        assertFailsWith<IllegalArgumentException> { HtmlParser.parseFragment(html, "<tr>") }
    }

    @Test
    fun existingContextPreservesFormAncestorAndOriginalTree() {
        val doc = HtmlParser.parse("<form><div id=ctx>before</div></form>")
        val context = doc.getElementById("ctx")!!
        val result = HtmlParser.parseFragment("<form><input></form>", context)
        assertEquals("<input>", result.innerHtml())
        assertSame(result, result.childNodes.single().parent)
        assertEquals("before", context.textContent)
        assertEquals("<form><input></form>", HtmlParser.parseFragment("<form><input></form>").innerHtml())
    }

    @Test
    fun foreignNamesIntegrationPointsAndCdata() {
        val doc = HtmlParser.parse(
            "<svg viewBox='0 0 2 2'><linearGradient xlink:href='#a'/><g><![CDATA[<&]]></g>" +
                "<foreignObject><p>HTML</p></foreignObject></svg><math definitionURL='x'><mi><b>x</b></mi></math>"
        )
        val svg = doc.body.children[0]
        assertEquals(Namespace.SVG, svg.namespace)
        assertEquals("0 0 2 2", svg["viewBox"])
        assertNull(svg["viewbox"])
        val gradient = svg.getElementsByTagName("linearGradient").single()
        assertTrue(svg.getElementsByTagName("lineargradient").isEmpty())
        assertEquals(AttributeNamespace.XLINK, gradient.attributeNamespace("xlink:href"))
        assertEquals("<&", svg.children[1].textContent)
        assertEquals(Namespace.HTML, svg.getElementsByTagName("p").single().namespace)
        val math = doc.body.children[1]
        assertEquals(Namespace.MATHML, math.namespace)
        assertEquals("x", math["definitionURL"])
        assertEquals(Namespace.HTML, math.getElementsByTagName("b").single().namespace)
        val g = HtmlParser.parseFragment("<circle/>", "svg", Namespace.SVG).children.single()
        assertEquals(Namespace.SVG, g.namespace)
    }

    @Test
    fun templateContentsAreSeparate() {
        val doc = HtmlParser.parse("<template><tr><td id=x>A</template><p>B")
        val template = doc.head.children.single()
        assertTrue(template.childNodes.isEmpty())
        assertNull(doc.getElementById("x"))
        assertEquals("A", template.content?.getElementById("x")?.textContent)
        assertEquals("<tr><td id=\"x\">A</td></tr>", template.innerHtml())
        assertEquals("B", doc.body.textContent)
    }

    @Test
    fun processingInstructionsAndBogusComments() {
        val doc = HtmlParser.parse("<?go   ok?><?xml version='1.0'?><!odd><p>done")
        val pi = assertIs<HtmlProcessingInstruction>(doc.childNodes[0])
        assertEquals("go", pi.target)
        assertEquals("ok", pi.data)
        assertEquals("<?go ok?>", pi.outerHtml())
        assertEquals("?xml version='1.0'?", assertIs<HtmlComment>(doc.childNodes[1]).data)
        assertEquals("odd", assertIs<HtmlComment>(doc.childNodes[2]).data)
    }

    @Test
    fun serializationEscapesOnceAndPreservesRawText() {
        val html = "<img alt='&quot;&lt;&gt;&amp;&nbsp;'>\"&lt;&gt;&amp;&nbsp;<script>if (a < b) f()</script>"
        val serialized = HtmlParser.parseFragment(html).outerHtml()
        assertEquals(html.replace("alt='", "alt=\"").replace(";'>", ";\">"), serialized)
        assertEquals(serialized, HtmlParser.parseFragment(serialized).outerHtml())
    }
}
