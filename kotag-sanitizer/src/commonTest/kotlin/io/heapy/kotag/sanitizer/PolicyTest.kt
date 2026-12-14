package io.heapy.kotag.sanitizer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PolicyTest {
    @Test
    fun customStartsClosedAndCanExtendAPreset() {
        val sanitizer = HtmlSanitizer {
            policy(HtmlPolicy.Markdown)
            allowElements("details", "summary", "kbd")
            allowAttributes("href", "title").on("a")
            allowAttributes("src", "alt", "width", "height").on("img")
            allowUrlProtocols("https", "http")
        }
        sanitizer.expect(
            "<details open><summary>Key</summary><kbd>K</kbd></details><a href='mailto:a@b'>x</a>",
            "<details><summary>Key</summary><kbd>K</kbd></details><a>x</a>",
        )
        val custom = HtmlSanitizer {
            allowElements("A", "B")
            allowAttributes("HREF").on("A")
        }
        custom.expect("<i>z</i><b>Y</b><a href=https://x target=x>X</a>", "z<b>Y</b><a>X</a>")
        custom.expect("<a href=/here>link</a>", """<a href="/here">link</a>""")
        HtmlSanitizer { allowAttributes("title").on("a") }.expect("<a title=ignored>x</a>", "x")
    }

    @Test
    fun disallowingRemovesTheSelectedRules() {
        val sanitizer = HtmlSanitizer(HtmlPolicy.GitHub) {
            disallowElements("img", "input", "details")
            allowElements("details")
            disallowAttributes("class").on("a", "section", "code", "div", "p", "sup")
            disallowAttributes("id").on("a", "li")
            disallowAttributes("title").on("em")
        }
        sanitizer.expect(
            "<img src=/x><input type=checkbox disabled><details open><code class=language-kt>x</code></details>",
            "<details><code>x</code></details>",
        )
        sanitizer.expect("<a class=footnote-backref id=foo href=#foo>hey</a>", """<a href="#foo">hey</a>""")
        HtmlSanitizer(HtmlPolicy.Markdown) { disallowAttributes("src").on("img") }
            .expect("<img src='/original' alt='hello'>", "hello")
        HtmlSanitizer(HtmlPolicy.Markdown) { disallowAttributes("href").on("a") }
            .expect("<a href='/original' rel=nofollow>x</a>", "<a>x</a>")
        HtmlSanitizer { allowElements("img") }.expect("<img src='/original' alt='hidden'>", "")
    }

    @Test
    fun unclassifiedValuesAreDroppedEvenWithoutBuilderValidation() {
        assertNull(filteredAttribute("a", "onfocus", "ignored"))
        assertNull(filteredAttribute("img", "class", "language-kotlin"))
        assertNull(filteredAttribute("img", "width", "90000"))
        assertNull(filteredAttribute("img", "width", "9+"))
        // The output encoder must not emit NUL even if the input came from outside
        // the tokenizer, which normally discards or replaces it first.
        val out = LimitedBuffer("output", 8)
        out.encode("a\u0000b")
        assertEquals("a\ufffdb", out.toString())
    }

    @Test
    fun policyResetAndCapturedBuilderCannotChangeAnExistingSanitizer() {
        lateinit var retained: HtmlSanitizerBuilder
        val sanitizer = HtmlSanitizer(HtmlPolicy.GitHub) {
            allowRemoteImages = false
            allowRelativeUrls = false
            allowUrlProtocols("https")
            policy(HtmlPolicy.Markdown)
            retained = this
        }
        retained.policy(HtmlPolicy.PlainText)
        retained.maxInputChars = 0
        sanitizer.expect("<img src=https://x/i><a href='/x'>X</a><kbd>Shortcut</kbd>",
            """<img src="https://x/i"><a href="/x">X</a>Shortcut""")
        sanitizer.expect("<a href=http://example.org>HTTP</a>", """<a href="http://example.org">HTTP</a>""")
    }

    @Test
    fun rejectsUnsafeOrUnsupportedPolicyDeclarations() {
        for (tag in listOf(
            "script", "style", "iframe", "template", "svg", "math", "form", "textarea", "x-widget",
            "button", "base", "meta", "object", "noscript", "img/", "", "a b", "a>", "ſcript", "a:x",
        )) assertFailsWith<IllegalArgumentException>(tag) { HtmlSanitizer { allowElements(tag) } }
        for (attribute in listOf("onclick", "style", "name", "target", "srcdoc", "srcset", "is", "data-id", "xlink:href")) {
            assertFailsWith<IllegalArgumentException>(attribute) { HtmlSanitizer { allowAttributes(attribute).on("a") } }
        }
        for ((attribute, tag) in listOf(
            "src" to "a", "href" to "img", "height" to "p", "title" to "input", "open" to "div",
            "class" to "img", "align" to "p", "id" to "span", "start" to "b", "type" to "input",
        )) assertFailsWith<IllegalArgumentException> { HtmlSanitizer { allowAttributes(attribute).on(tag) } }
        assertFailsWith<IllegalArgumentException> { HtmlSanitizer { allowAttributes().on("a") } }
        assertFailsWith<IllegalArgumentException> { HtmlSanitizer { allowAttributes("title").on() } }
        for (scheme in listOf("data", "javascript", "vbscript", "file", "http:", "", "*", "blob")) {
            assertFailsWith<IllegalArgumentException> { HtmlSanitizer { allowUrlProtocols(scheme) } }
        }
    }

    @Test
    fun supportedGlobalAttributesStillValidateValues() {
        val sanitizer = HtmlSanitizer {
            allowElements("span", "abbr", "bdi")
            allowAttributes("lang", "dir", "title").on("span", "abbr", "bdi")
        }
        sanitizer.expect(
            "<span lang=pl-PL dir=ltr title='a &amp; b'>x</span><abbr dir=rtl lang=ar>y</abbr><bdi dir=auto>z</bdi>",
            """<span lang="pl-PL" dir="ltr" title="a &amp; b">x</span><abbr lang="ar" dir="rtl">y</abbr><bdi dir="auto">z</bdi>""",
        )
        for (bad in listOf("", "8x", "en:x", "hello world", "aa".repeat(33))) {
            sanitizer.expect("<span dir=bad lang='$bad'>x</span>", "<span>x</span>")
        }
        sanitizer.expect("<span lang=es-419>x</span>", """<span lang="es-419">x</span>""")
    }

    @Test
    fun githubRetainsOnlyDisabledTaskInputsAndLimitedTableValues() {
        github.expect(
            "<input type=checkbox><input disabled><input type=text disabled><input type=hidden>" +
                "<input type=CHECKBOX name=p checked='no' disabled=false autofocus form=x onclick=x><input type=checkbox disabled>",
            """<input type="checkbox" disabled="" checked=""><input type="checkbox" disabled="">""",
        )
        github.expect(
            "<table><tr><th align=left rowspan=2>H<td align=center colspan=100>X<td align=right>Y<td align=bad rowspan=101>Z",
            """<table><tbody><tr><th align="left" rowspan="2">H</th><td align="center" colspan="100">X</td>""" +
                """<td align="right">Y</td><td>Z</td></tr></tbody></table>""",
        )
        github.expect("<details open=false name=group><summary>Info</summary>Hi", """<details open=""><summary>Info</summary>Hi</details>""")
    }

    @Test
    fun githubScopesIdsAndForwardReferencesExactlyOnce() {
        val input = """<a href="#fn-note" id=fnref-note>1</a><li id=fn-note>text <a href=#fnref-note>back</a></li>"""
        val expected = """<a href="#user-content-fn-note" id="user-content-fnref-note">1</a>""" +
            """<li id="user-content-fn-note">text <a href="#user-content-fnref-note">back</a></li>"""
        github.expect(input, expected)
        github.expect(
            "<h1 id=location name=bad>T</h1><h2 id=user-content-location>2</h2><p id=ignored>3</p>",
            """<h1 id="user-content-location">T</h1><h2>2</h2><p>3</p>""",
        )
        github.expect("<h3 id='Я_8.a'>A</h3><a href='#Я_8.a'>ok</a>",
            """<h3 id="user-content-Я_8.a">A</h3><a href="#user-content-Я_8.a">ok</a>""")
        github.expect("<a href='#external'>E</a><a href='#'>top</a><a href='/page#x'>go</a>",
            """<a href="#external">E</a><a href="#">top</a><a href="/page#x">go</a>""")
        for (value in listOf("", "user-content-", "a b", "a:b", "a".repeat(257), "a".repeat(300))) {
            github.expect("<h2 id='$value'>No</h2>", "<h2>No</h2>")
        }
        github.expect("<svg><foreignObject><h1 id=hidden>H</h1></foreignObject></svg><a href=#hidden>x</a>",
            """<a href="#hidden">x</a>""")
    }

    @Test
    fun rejectsExtraClassesAndArbitraryDataAttributes() {
        for (tag in listOf("div", "section", "a", "sup", "p")) {
            github.expect("<$tag class='other' data-footnotes='yes' onclick=x>ok</$tag>", "<$tag>ok</$tag>")
        }
        val html = """<div class="markdown-alert markdown-alert-tip"><p class="markdown-alert-title">Tip</p></div>""" +
            """<section class="footnotes"><sup class="footnote-ref">1</sup>""" +
            """<a class="footnote-backref" aria-label="Back to reference 1">↩</a></section>"""
        github.expect(html, html)
        assertEquals("<span></span>", github.sanitize("<span class='footnotes' data-example='hello'></span>"))
    }
}
