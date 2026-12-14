package io.heapy.kotag.sanitizer

import io.heapy.kotag.HtmlParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UrlRulesTest {
    private fun assertAllowed(value: String, expected: String = value, image: Boolean = false) {
        val input = if (image) "<img src='$value'>" else "<a href='$value'>x</a>"
        val clean = markdown.sanitize(input)
        val element = HtmlParser.parseFragment(clean).children.single()
        assertEquals(expected, element[if (image) "src" else "href"], value)
        assertEquals(clean, markdown.sanitize(clean))
    }

    private fun assertBlocked(value: String) {
        markdown.expect("<a href='$value'>x</a>", "<a>x</a>")
        markdown.expect("<img src='$value' alt='image'>", "image")
    }

    @Test
    fun acceptsWebLinksAndOrdinaryRelativeReferences() {
        for (value in listOf(
            "/index.html", "notes/1", "./a:b", "../chapter", "图.png", "#top", "#", "?q=a:b", "?url=//example.org",
            "/search?q=a%20b", "abc%20def", "https://example.org", "HtTpS://ExAmPle.Org/a#here",
            "HTTP://intranet:80", "https://a-b.example:65535?x=a:b", "https://127.0.0.1:8080/a", "https://xn--e1afmkfd.xn--p1ai/",
            "mailto:User+note@example.com", "mailto:a1-b.c_d@local", "https://example.com/@someone",
        )) assertAllowed(value)
        assertAllowed("  https://a.example/space%20here ", "https://a.example/space%20here")
        assertAllowed("https&colon;//a.example/?x=1&amp;y=2", "https://a.example/?x=1&y=2")
        assertAllowed("https://a.example/i", image = true)
        assertAllowed("local.jpg", image = true)
    }

    @Test
    fun rejectsUnsupportedAndAmbiguousProtocolsAfterEntityDecoding() {
        for (value in listOf(
            "", "  ", ":test", "foo:bar", "ftp://example.org", "blob:local", "file:///tmp", "data:,value",
            "javascript:noop", "JAVASCRIPT:noop", "JavaScript&colon;noop", "javascript&#x3a;noop", "vbs&#99;ript:noop",
            "&#106;avascript:noop", "java&#9;script:noop", "java&NewLine;script:noop", "&#x0D;JS:noop",
            "javascript&amp;colon;noop", "javascript%3Anoop", "x%25y", "%2F%2Fhost", "%5cname", "a&b",
            "//cdn.example", "&#x2f;&#x2f;host", "\\\\host", "/\\host", "a\\b", "a b", "a\tb", "a\rb",
            "https:site", "https:/site", "https://", "https:///site", "http://name@host", "http://host%2fother",
            "http://:443", "https://@bad:123", "http://bad-:8080",
            "http://.host", "http://host.", "http://ab..cd", "https://-host", "https://x-.site", "https://x-",
            "https://a:100000", "https://a:65536", "https://a:0", "https://a:", "https://a:+12", "https://a:1:1",
            "https://host:12a3", "https://host:0000", "https://[::1]", "https://" + "a".repeat(64),
            "https://" + "h.".repeat(130) + "site", "https://a/?x=&lt;b&gt;", "https://a/?x=&quot;",
            "https://a/?x=&#96;", "https://é.example/", "ab+c:x", "01234:x",
            "mailto:", "mailto:nodomain", "mailto:@domain", "mailto:a@b@c", "mailto:a%0d@x",
            "mailto:user@example.org?subject=x", "mailto:" + "a".repeat(65) + "@x",
            "x".repeat(8193),
        )) assertBlocked(value)
        for (ch in listOf('\u0000', '\u0001', '\u0007', '\u000C', '\u001F', '\u007F', '\u0081', '\u00A0',
            '\u200B', '\u200F', '\u202A', '\u2066', '\uFEFF', '\uFFFD')) {
            assertBlocked("a" + ch + "b")
        }
    }

    @Test
    fun schemeAndRelativeOptionsAreIndependent() {
        val strict = HtmlSanitizer(HtmlPolicy.Markdown) {
            allowUrlProtocols("HTTPS")
            allowRelativeUrls = false
        }
        for (value in listOf("http://x", "mailto:a@b", "/a", "here", "#x", "?a")) {
            strict.expect("<a href='$value'>a</a><img src='$value'>", "<a>a</a>")
        }
        strict.expect("<a href='https://x'>a</a>", """<a href="https://x">a</a>""")
        val local = HtmlSanitizer(HtmlPolicy.Markdown) { allowUrlProtocols() }
        local.expect("<a href='#here'>a</a><a href='https://x'>b</a>", """<a href="#here">a</a><a>b</a>""")
    }

    @Test
    fun imagesUseMoreRestrictiveUrlRules() {
        for (value in listOf("http://example.org/a", "mailto:user@host", "#here")) {
            markdown.expect("<img src='$value' alt=img>", "img")
        }
        val local = HtmlSanitizer(HtmlPolicy.GitHub) { allowRemoteImages = false }
        local.expect("<img src=https://cdn.example.com/i><img src='/i'>", """<img src="/i">""")
        local.expect("<a href='https://example.org'>yes</a>", """<a href="https://example.org">yes</a>""")
    }

    @Test
    fun urlRulesDoNotDiscardTheLinkLabel() {
        val result = HtmlParser.parseFragment(markdown.sanitize("<a href=unknown:foo title='kept'>link</a>"))
        val link = result.children.single()
        assertNull(link["href"])
        assertEquals("kept", link["title"])
        assertEquals("link", link.textContent)
    }
}
