package io.heapy.kotag.sanitizer

import io.heapy.kotag.HtmlParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal val markdown = HtmlSanitizer(HtmlPolicy.Markdown)
internal val github = HtmlSanitizer(HtmlPolicy.GitHub)

internal fun HtmlSanitizer.expect(input: String, expected: String) {
    val result = sanitize(input)
    assertEquals(expected, result, "Input: $input")
    assertEquals(result, sanitize(result), "Re-sanitizing changed the result for $input")
}

class SanitizerTest {
    @Test
    fun fragmentsKeepMarkdownAndRemoveActiveContent() {
        markdown.expect(
            """<p onclick=x>Hello <strong style="color:red">world</strong></p><script>hidden</script>""" +
                """<img src="https://example.org/i.png" onerror=x><a href="javascript:noop">Click</a>""",
            """<p>Hello <strong>world</strong></p><img src="https://example.org/i.png"><a>Click</a>""",
        )
    }

    @Test
    fun emptyPoliciesReturnEncodedText() {
        for (sanitizer in listOf(HtmlSanitizer(), HtmlSanitizer(HtmlPolicy.PlainText), HtmlSanitizer(HtmlPolicy.Custom))) {
            sanitizer.expect("", "")
            sanitizer.expect("<!--ignored-->a&amp;b<p>&lt;b&gt;</p><b>hello</b><script>x</script>", "a&amp;b&lt;b&gt;hello")
            sanitizer.expect("<img src=/x alt=ignored><br><details>visible</details>", "visible")
        }
    }

    @Test
    fun basicKeepsFormattingWithoutUrls() {
        HtmlSanitizer(HtmlPolicy.Basic).expect(
            """<h2>T</h2><p><a href="#x"><b>B</b></a><br><img src=/i></p><ol start=4><li><em>hi""",
            "T<p><b>B</b><br></p><ol><li><em>hi</em></li></ol>",
        )
    }

    @Test
    fun repairsTheTreeBeforeFiltering() {
        markdown.expect("<P>one<p>two<BR/><EM>x", "<p>one</p><p>two<br><em>x</em></p>")
        markdown.expect("<b><i>x</b>y</i>", "<b><i>x</i></b><i>y</i>")
        github.expect(
            "<table>before<tr><td>A<td>B</table>",
            "before<table><tbody><tr><td>A</td><td>B</td></tr></tbody></table>",
        )
        markdown.expect("<p>left<widget a=1><strong>bold</strong></widget>right", "<p>left<strong>bold</strong>right</p>")
        markdown.expect("<a href='https://good.example' HREF='bad:foo' id=x>First</a>",
            """<a href="https://good.example">First</a>""")
        markdown.expect("<a href='bad:foo' HREF='https://good.example'>Second</a>", "<a>Second</a>")
    }

    @Test
    fun removesIgnoredNodesAndHiddenSubtrees() {
        github.expect("<!doctype html><!-- Hello --><?target value?><p>visible</p>", "<p>visible</p>")
        for (tag in listOf(
            "script", "style", "title", "textarea", "xmp", "noscript", "noembed", "noframes",
            "template", "iframe", "object", "applet", "canvas", "button", "datalist", "select", "video", "audio",
        )) {
            github.expect("before<$tag>unused</$tag>after", "beforeafter")
        }
        github.expect("before<plaintext><b>not markup</b>", "before")
        github.expect("<base href='/x'><link rel=stylesheet href=/a><meta charset=ascii><embed src=/b><hr>", "<hr>")
        github.expect("<template><template><a href=/x>no</a></template>also hidden</template>ok", "ok")
        github.expect("<style>unfinished", "")
    }

    @Test
    fun discardsForeignContentIncludingHtmlIntegrationPoints() {
        github.expect("<svg><foreignObject><p>no</p></foreignObject></svg><p>yes</p>", "<p>yes</p>")
        github.expect("""<math><annotation-xml encoding="text/html"><p>no</p></annotation-xml></math>yes""", "yes")
        github.expect("""<svg><a xlink:href="/x">no</a></svg><a xlink:href="/x">yes</a>""", "<a>yes</a>")
        github.expect("<svg><g><p>outside</p></g></svg>", "<p>outside</p>")
    }

    @Test
    fun encodesDecodedValuesOnceIncludingInvalidUnicode() {
        markdown.expect(
            """<p>&lt;em&gt; &amp; &#x1F680; &copy; &#13;</p><a title='&quot; &amp; &lt;b&gt;' href='/?a=1&amp;b=2'>A</a>""",
            """<p>&lt;em&gt; &amp; 🚀 © &#13;</p><a href="/?a=1&amp;b=2" title="&quot; &amp; &lt;b&gt;">A</a>""",
        )
        // JS source generation can already replace unpaired surrogates in string literals.
        val broken = charArrayOf(0xd800.toChar(), 'x', 0xdc00.toChar(), 0xd800.toChar()).concatToString()
        markdown.expect(broken, "\ufffdx\ufffd\ufffd")
        markdown.expect("<p>a\u0000b\r\nc</p>", "<p>ab\nc</p>")
        markdown.expect("<p>&amp;lt;img&amp;gt;</p>", "<p>&amp;lt;img&amp;gt;</p>")
        markdown.expect("<a title='a\r\nb&#13;c'>d</a>", "<a title=\"a\nb&#13;c\">d</a>")
    }

    @Test
    fun escapedCodeAndPreformattedWhitespaceSurvive() {
        markdown.expect("<pre>\n\nfirst\nsecond</pre>", "<pre>\n\nfirst\nsecond</pre>")
        markdown.expect("<pre><!--comment-->\ntext</pre>", "<pre>\n\ntext</pre>")
        markdown.expect("<pre><span></span>\ntext</pre>", "<pre>\n\ntext</pre>")
        markdown.expect("<pre><code>\n&lt;script&gt;</code></pre>", "<pre><code>\n&lt;script&gt;</code></pre>")
        markdown.expect("<pre></pre>\n", "<pre></pre>\n")
        markdown.expect("<pre><img alt='&#10;abc'></pre>", "<pre>\n\nabc</pre>")
    }

    @Test
    fun imageFallbackUsesEscapedAltTextOnly() {
        markdown.expect("<img src='data:,x' title='no' alt='&lt;img src=x&gt;'>", "&lt;img src=x&gt;")
        markdown.expect("<img alt=''><img src=''><img src='#here'><img src='//cdn.invalid/icon'>", "")
        markdown.expect(
            "<img WIDTH='00003' src='/x' alt='A' title='X' height='8192' srcset='trash' usemap='#y'>",
            """<img src="/x" alt="A" title="X" width="3" height="8192">""",
        )
        for (value in listOf("0", "8193", "100%", "-4", "1.5", "100000", "")) {
            markdown.expect("<img src=/x width='$value'>", """<img src="/x">""")
        }
    }

    @Test
    fun restrictsMetadataAndCodeLanguages() {
        markdown.expect("<ol start='002'><li>one<li>two</ol>", """<ol start="2"><li>one</li><li>two</li></ol>""")
        markdown.expect("<ol start='-7'></ol><ol start='1000000000000'></ol><ol start='bad'></ol>",
            """<ol start="-7"></ol><ol></ol><ol></ol>""")
        for (language in listOf("kotlin", "c++", "f#", "x-1.0", "K_123")) {
            val code = """<code class="language-$language">&lt;a&gt;</code>"""
            markdown.expect(code, code)
        }
        for (value in listOf("language-", "language-a b", "language-a/b", "other-room", "language-" + "x".repeat(65))) {
            markdown.expect("<code class='$value'>text</code>", "<code>text</code>")
        }
        markdown.expect("<pre class='language-js' id=bad name=bad>text</pre>", "<pre>text</pre>")
        markdown.expect("<a rel=nofollow href=/x target=_blank>yes</a><a href=bad:a rel=nofollow>no</a>",
            """<a href="/x" rel="nofollow">yes</a><a>no</a>""")
        markdown.expect("<a rel=opener href=/x>x</a>", """<a href="/x">x</a>""")
    }

    @Test
    fun encodingAndAttributeBoundariesSurviveASecondParse() {
        val value = "\"' & <> =\t印🚀"
        val output = markdown.sanitize("""<img src="i" alt="&quot;' &amp; &lt;&gt; =&#9;印🚀" onload=bad>""")
        val tag = HtmlParser.parseFragment(output).children.single()
        assertEquals(value, tag["alt"])
        assertEquals(setOf("src", "alt"), tag.attributes.keys)
        assertFalse("onload" in output)
        assertTrue("&quot;" in output)
    }
}
