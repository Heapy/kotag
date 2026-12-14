package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class RecoveryTest {
    private fun fragment(html: String): String = HtmlParser.parseFragment(html).innerHtml()

    @Test
    fun omittedEndTagsRespectScope() {
        assertEquals("<p>A</p><div>B</div><p></p>", fragment("<p>A<div>B</div></p>"))
        assertEquals("<ul><li>a<ul><li>b</li></ul></li><li>c</li></ul>", fragment("<ul><li>a<ul><li>b</ul><li>c"))
        assertEquals("<dl><dt>x</dt><dd>y</dd><dt>z</dt></dl>", fragment("<dl><dt>x<dd>y<dt>z"))
        assertEquals("<h1>A</h1><h2>B</h2>C", fragment("<h1>A<h2>B</h1>C"))
    }

    @Test
    fun ignoresHtmlSelfClosingFlagExceptOnVoidAndForeignElements() {
        assertEquals("<div><br><span>tail</span></div>", fragment("<div/><br/><span/>tail"))
        assertEquals("<svg><path></path>x</svg>", fragment("<svg><path/>x</svg>"))
        assertEquals("<img src=\"a\"><br>", fragment("<image src=a></br>"))
    }

    @Test
    fun reconstructsFormattingAndRepairsMisnestedAnchors() {
        assertEquals("<b>1<i>2</i></b><i>3</i>", fragment("<b>1<i>2</b>3</i>"))
        assertEquals("<b>1</b><p><b>2</b>3</p>", fragment("<b>1<p>2</b>3"))
        assertEquals("<a href=\"1\">a</a><a href=\"2\">b</a>c", fragment("<a href=1>a<a href=2>b</a>c"))
        val doc = HtmlParser.parseFragment("<p><b><b><b><b>x<p>y")
        assertEquals(4, doc.children.first().getElementsByTagName("b").size)
        assertEquals(3, doc.children.last().getElementsByTagName("b").size)
    }

    @Test
    fun strayContentMovesBeforeTheTableAsOneRun() {
        val table = HtmlParser.parseFragment("A<table> B&amp;C <tr><td>1<td>2</tr>D</table>E")
        assertEquals("A B&C D", table.childNodes.first().textContent)
        assertEquals("A B&amp;C D<table><tbody><tr><td>1</td><td>2</td></tr></tbody></table>E", table.innerHtml())
        assertEquals("<table> \n<tbody><tr><td>x</td></tr></tbody></table>", fragment("<table> \n<td>x"))
    }

    @Test
    fun documentModeChangesTablePlacement() {
        val html = "<p>before<table><tr><td>cell"
        val quirks = HtmlParser.parse(html)
        val standards = HtmlParser.parse("<!doctype html>$html")
        assertEquals("p", quirks.body.children.single().tagName)
        assertEquals(listOf("p", "table"), standards.body.children.map { it.tagName })
        assertEquals("p", HtmlParser.parseFragment(html, quirks.body).children.single().tagName)
    }

    @Test
    fun formsStylesAndLateMetadata() {
        val doc = HtmlParser.parse("<html x=1><head></head><title>late</title><body a=1><body a=2 b=3><html y=2>")
        assertEquals("late", doc.head.textContent)
        assertEquals(mapOf("x" to "1", "y" to "2"), doc.documentElement.attributes)
        assertEquals(mapOf("a" to "1", "b" to "3"), doc.body.attributes)
        assertEquals("<form><div>x</div></form>", fragment("<form><div><form></form>x"))
        assertEquals("frameset", HtmlParser.parse("<input type=hidden><frameset><frame>").body.tagName)
    }

    @Test
    fun selectedContentClonesOptionSubtreesAndOmitsActiveContent() {
        val select = HtmlParser.parseFragment(
            "<select><button><selectedcontent></button><option>a<option selected>" +
                "<b>b<script>x</script></b><iframe>hidden</iframe>"
        ).children.single()
        val target = select.getElementsByTagName("selectedcontent").single()
        assertEquals("<b>b</b>", target.innerHtml())
        assertNotSame(select.children.last().children.first(), target.children.single())
        assertSame(target, target.children.single().parent)
        assertEquals("b", target.textContent)
        val multiple = HtmlParser.parseFragment(
            "<select multiple><selectedcontent></selectedcontent><option>a<option selected>b"
        )
        assertEquals(
            "<option>a</option><option selected=\"\">b</option>",
            multiple.getElementsByTagName("selectedcontent").single().innerHtml(),
        )
    }

    @Test
    fun optionCloningPreservesInstructionsAndNamespacesButOmitsSvgScripts() {
        val html = "<select><button><selectedcontent></selectedcontent></button><option selected>" +
            "<?note value?><svg viewBox='0 0 8 8'><script>hidden</script><path d='M1,1'/></svg></select>"
        val doc = HtmlParser.parseWithSource(html)
        val clone = doc.root.querySelector("selectedcontent")!!
        assertEquals("<?note value?><svg viewBox=\"0 0 8 8\"><path d=\"M1,1\"></path></svg>", clone.innerHtml())
        val svg = clone.children.single()
        assertEquals(Namespace.SVG, svg.namespace)
        assertEquals(Namespace.SVG, svg.children.single().namespace)
        assertNull(doc.startTagOf(svg))
        assertEquals("hidden", doc.root.querySelector("option script")!!.textContent)
    }

    @Test
    fun truncatedMarkupAndNulls() {
        assertEquals("a&lt; b &lt;/", fragment("a< b </"))
        assertEquals("a", fragment("a<em title='not finished"))
        assertEquals("<!--!-->", fragment("<!--!"))
        assertEquals("<!---!-->", fragment("<!---!"))
        assertEquals("<!--foo-->", fragment("<!--foo--!>"))
        assertEquals("<p a=\"�\">xy</p>", fragment("<p a='\u0000'>x\u0000y"))
        assertEquals("<svg>�</svg>", fragment("<svg>\u0000"))
    }

    @Test
    fun foreignEndTagCanCloseActiveFormattingAtTheFragmentRoot() {
        val fragment = HtmlParser.parseFragment("<em><i></em><a></i><b>", "svg", Namespace.SVG)
        assertEquals("<em><i></i></em><a></a><b></b>", fragment.innerHtml())
    }

    @Test
    fun foreignCommentsStayInsideUnclosedMathAfterBodyEndTag() {
        val doc = HtmlParser.parse("<math></body><!--c--><?x y?>")
        assertEquals("<math><!--c--><?x y?></math>", doc.body.innerHtml())
    }

    @Test
    fun unmatchedTableSectionEndDoesNotCloseTheRow() {
        val row = HtmlParser.parseFragment("<tr></thead><td>x", "table")
        assertEquals("<tbody><tr><td>x</td></tr></tbody>", row.innerHtml())
    }

    @Test
    fun foreignIntegrationPointsAllowCdataAndPreserveIndividualNulls() {
        val svg = HtmlParser.parseFragment("x<![CDATA[y]]>", "foreignObject", Namespace.SVG)
        assertEquals("xy", svg.childNodes.single().textContent)
        val math = HtmlParser.parseFragment("<![CDATA[<]]>", "mi", Namespace.MATHML)
        assertEquals("&lt;", math.innerHtml())
        assertEquals("��", HtmlParser.parseFragment("\u0000\u0000", "svg", Namespace.SVG).textContent)
    }

    @Test
    fun templateContextIsAFormAndTableScopeBoundary() {
        val forms = HtmlParser.parseFragment("<form><form>", "template")
        assertEquals("<form><form></form></form>", forms.innerHtml())
        val table = fragment("<table><template><th></table>text")
        assertEquals("<table><template><th>text</th></template></table>", table)
    }

    @Test
    fun deeplyNestedDocumentsTraverseAndSerializeIteratively() {
        val depth = 5000
        val input = "<div>".repeat(depth) + "leaf"
        val doc = HtmlParser.parse(input)
        assertEquals(depth, doc.body.getElementsByTagName("div").size)
        assertEquals("leaf", doc.body.textContent)
        assertEquals(input + "</div>".repeat(depth), doc.body.innerHtml())
        val templates = HtmlParser.parse("<template>".repeat(1000) + "x")
        assertTrue(templates.outerHtml().contains("x</template>"))
    }
}
