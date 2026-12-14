package io.heapy.kotag

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal class StreamTest {
    private val cases = listOf(
        "<!doctype html public '-//example//' 'id'>\r\n<p title='a>🌍&amp;b' A=&#x80;>A&amp;B</p>",
        "<td a=\"'&quot;\">&#0;&#x80;&#x1f320;&copy;&copycat&notin;&amp; &foo &; & &#X &#1",
        "<script><!--<script>t</script>--><script> if (a < 0) x = 1</script><p>after",
        "<textarea>\r\nHello &lt;b>&lt;/textarea&gt; 🌐</TeXtArea ><b>x</b>",
        "<svg><title>a&amp;b</title><g><![CDATA[1 < 2]]]]></g><foreignObject><p>a</p></foreignObject></svg>",
        "<svg><g><![CDATA[x]]><path d='M4 5'/></g></svg><math><mi>α &alpha;</mi></math>",
        "<math><annotation-xml encoding='text/html'><title>X&amp;Y</title></annotation-xml></math>",
        "<table> \r\n text &amp;<tr><td>one<td>two</table><b><i>x</b>y</i>",
        "<!--x--!><?name test??><?xml?><!garbage><p><!----><!-- unterminated--!",
        "<template><table><tr><td>a</table></template><pre>\r\nx\ry</pre>",
        "<style>x{color:red}b > c { }</style><plaintext>raw <p>&copy; 🌍",
        "\r\r\n\n🌱&amp;\r \u0000💡<b x='unterminated",
    )

    @Test
    fun newlinesNormalizeInsideTokensBeforeReferencesAreDecoded() {
        val input = "<!doctype html PUBLIC 'A\r\nB' 'C\rD'><?log a\r\nb?>" +
            "<p title='a\r\nb&#13;c'>\r\n&#13;\r\n<!--A\rB--><!bogus\r\ncomment>" +
            "<textarea>A\r\nB&#13;C</textarea><script>x\ry</script><svg><![CDATA[u\r\nv]]></svg>"
        val document = HtmlParser.parse(input)
        assertEquals("A\nB", document.doctype!!.publicId)
        assertEquals("C\nD", document.doctype!!.systemId)
        assertEquals("a\nb", document.childNodes[1].textContent)
        assertEquals("a\nb\rc", document.querySelector("p")!!["title"])
        assertEquals("\n\r\n", document.querySelector("p")!!.firstChild!!.textContent)
        assertEquals(listOf("A\nB", "bogus\ncomment"),
            document.descendants().filterIsInstance<HtmlComment>().map { it.data }.toList())
        assertEquals("A\nB\rC", document.querySelector("textarea")!!.textContent)
        assertEquals("x\ny", document.querySelector("script")!!.textContent)
        assertEquals("u\nv", document.querySelector("svg")!!.textContent)
        assertEquals(document.outerHtml(), HtmlParser.parseWithSource(input).root.outerHtml())
        assertEquals(document.outerHtml(), HtmlParser.parse(input.chunked(1).asSequence()).outerHtml())
    }

    @Test
    fun longRawTextAndScriptRunsPreserveDelimiterAndEscapeState() {
        val text = "a".repeat(8193) + "\r\n" + "界".repeat(2081) + "\r"
        val expected = text.replace("\r\n", "\n").replace('\r', '\n')
        val script = text + "</scriptish><!--<script>double</script>still escaped-->" + text
        val html = "<textarea>$text&amp;</textarea><style>$text</STYLE>" +
            "<script>$script</ScRiPt><p data-x='$text'>tail"
        val reference = HtmlParser.parseFragmentWithSource(html)
        val root = reference.root
        assertEquals(expected + "&", root.querySelector("textarea")!!.textContent)
        assertEquals(expected, root.querySelector("style")!!.textContent)
        assertEquals(expected + "</scriptish><!--<script>double</script>still escaped-->" + expected,
            root.querySelector("script")!!.textContent)
        assertEquals(expected, root.querySelector("p")!!["data-x"])
        assertEquals(root.innerHtml(), HtmlParser.parseFragment(html).innerHtml())
        assertEquals(reference.tokens.map { it.token }, HtmlParser.tokens(html).toList())
        for (size in listOf(7, 127, 4096, 8192)) {
            val chunks = html.chunked(size).asSequence()
            assertEquals(root.innerHtml(), HtmlParser.parseFragment(chunks).innerHtml(), "chunk size $size")
        }
    }

    @Test
    fun fullTreeAtEverySplitPoint() {
        for (html in cases) {
            val expected = HtmlParser.parse(html).outerHtml()
            val fragment = HtmlParser.parseFragment(html, "table").outerHtml()
            for (i in 0..html.length) {
                val chunks = sequenceOf("", html.substring(0, i), "", html.substring(i), "")
                assertEquals(expected, HtmlParser.parse(chunks).outerHtml(), "offset $i in $html")
                assertEquals(fragment, HtmlParser.parseFragment(chunks, "table").outerHtml(), "offset $i in $html")
            }
        }
    }

    @Test
    fun lexicalEventsSurviveArbitraryPartitions() {
        val random = Random(1347)
        for (html in cases) {
            val expected = HtmlParser.tokens(html).coalesce()
            for (length in 1..16) {
                val chunks = sequence {
                    var i = 0
                    while (i < html.length) {
                        val end = minOf(html.length, i + random.nextInt(1, length + 1))
                        yield(html.substring(i, end))
                        i = end
                    }
                }
                assertEquals(expected, HtmlParser.tokens(chunks).coalesce(), html)
            }
        }
    }

    @Test
    fun consumerStopsWithoutPullingTheRest() {
        var pulled = 0
        val chunks = sequence {
            pulled++
            yield("<p>hi<a hr")
            pulled++
            yield("ef='A&amp;B'>")
            error("Read after match")
        }
        val events = HtmlParser.tokens(chunks)
        assertEquals(0, pulled)
        val match = events.filterIsInstance<HtmlToken.StartTag>().first { it.name == "a" }
        assertEquals("A&B", match.attributes["href"])
        assertEquals(2, pulled)
        val lazyText = sequence {
            yield("plain text")
            error("Buffered a complete text chunk")
        }
        assertEquals(HtmlToken.Text("plain text"), HtmlParser.tokens(lazyText).first())
    }

    @Test
    fun lexicalModePreservesSourceOrderAndNeverAddsImpliedTags() {
        val html = "<table>before<tr><td>x<td>y</table>"
        val tokens = HtmlParser.tokens(html).toList()
        assertEquals(listOf("table", "tr", "td", "td"), tokens.filterIsInstance<HtmlToken.StartTag>().map { it.name })
        assertEquals(HtmlToken.Text("before"), tokens[1])
        assertTrue(HtmlParser.parse(sequenceOf(html)).body.innerHtml().startsWith("before<table><tbody>"))
        val script = "<noscript><b>hello</b></noscript>"
        assertEquals(HtmlToken.Text("<b>hello</b>"), HtmlParser.tokens(script, true).toList()[1])
        assertIs<HtmlToken.StartTag>(HtmlParser.tokens(script).toList()[1])
        val svg = "<svg><g><![CDATA[<em>&]]></g><foreignObject><script>a<b</script></foreignObject></svg>"
        val text = HtmlParser.tokens(svg).filterIsInstance<HtmlToken.Text>().map { it.data }.toList()
        assertEquals(listOf("<em>&", "a<b"), text)
    }

    @Test
    fun callbacksCanStopAndKeepAttributeSnapshots() {
        val tags = mutableListOf<Map<String, String>>()
        val handler = object : HtmlTokenHandler {
            override fun onStartTag(name: String, attributes: Map<String, String>, selfClosing: Boolean): Boolean {
                tags.add(attributes)
                return name != "a"
            }
        }
        val chunks = sequence {
            yield("<img src=pic><p title='abc'><a href='/next'>")
            error("Read after callback stopped")
        }
        assertFalse(HtmlParser.scan(chunks, handler))
        assertEquals(listOf(mapOf("src" to "pic"), mapOf("title" to "abc"), mapOf("href" to "/next")), tags)
        val mixed = "<!doctype html><!--c--><?x a?><script>a<b</script><img /><p>ok</p>"
        val all = EventCapture()
        assertTrue(HtmlParser.scan(mixed, all))
        assertEquals(HtmlParser.tokens(mixed).toList(), all.events)

        assertTrue(HtmlParser.scan(mixed, object : HtmlTokenHandler {}))
    }

    @Test
    fun limitsAreIndependentOfDocumentLength() {
        val chunks = sequence { repeat(10000) { yield("<p>text</p>") } }
        assertEquals(30000, HtmlParser.tokens(chunks, maxTokenChars = 4).count())
        val longTag = sequenceOf("<p x='", "0123456789", "'>")
        val failure = assertFailsWith<HtmlTokenLimitException> {
            HtmlParser.tokens(longTag, maxTokenChars = 12).toList()
        }
        assertEquals(12, failure.maxTokenChars)
        assertFailsWith<HtmlTokenLimitException> { HtmlParser.parse(longTag, maxTokenChars = 12) }
        assertFailsWith<HtmlNodeLimitException> { HtmlParser.parse(chunks, maxNodes = 10) }
        assertFailsWith<IllegalArgumentException> { HtmlParser.parse(emptySequence(), maxTokenChars = 0) }
        assertFalse(HtmlParser.tokens(emptySequence()).any())
    }

    @Test
    fun tokenLimitsCountOriginalReferenceSpellingAndNormalizeCrLfAcrossChunks() {
        val input = "<a x='A\r\n&amp;B'>"
        val length = input.length - 1
        for (split in 0..input.length) {
            val chunks = sequenceOf(input.substring(0, split), "", input.substring(split))
            val tag = HtmlToken.StartTag("a", mapOf("x" to "A\n&B"), false)
            assertEquals(tag, HtmlParser.tokens(chunks, maxTokenChars = length).single(), "split $split")
            val fragment = HtmlParser.parseFragment(chunks, maxTokenChars = length)
            assertEquals("A\n&B", fragment.children.single()["x"])
            val failure = assertFailsWith<HtmlTokenLimitException>("split $split") {
                HtmlParser.scan(chunks, object : HtmlTokenHandler {}, maxTokenChars = length - 1)
            }
            assertEquals(length - 1, failure.maxTokenChars)
        }
    }

    @Test
    fun repeatedBoundaryCrossingsAndLongRuns() {
        val repeated = generateSequence { "p>x</p><" }.take(5000)
        val chunks = sequenceOf("<") + repeated + sequenceOf("hr>")
        assertEquals(5001, HtmlParser.parseFragment(chunks).children.size)
        val attribute = "abc".repeat(9000)
        val html = "<p data-value='$attribute'>🌍" + "&#" + "0".repeat(10000) + "65;</p>"
        val paragraph = HtmlParser.parseFragment(html.chunked(1).asSequence()).children.single()
        assertEquals(attribute, paragraph["data-value"])
        assertEquals("🌍A", paragraph.textContent)
    }
}
