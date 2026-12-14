package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class SelectorSyntaxTest {
    private fun HtmlParent.ids(css: String) = querySelectorAll(css).map { it["id"] }

    @Test
    fun escapedCodePointsAndInvalidScalarValues() {
        val root = HtmlParser.parseFragment("<p id='�' class='--dash _foo'><i id='🌍x'><b id='a9'>")
        // CSS Syntax replaces NUL, escaped surrogates, out-of-range values and escaped EOF.
        for (escaped in listOf("\u0000", "\\0", "\\d800", "\\DFFF", "\\110000", "\\", "\\\u0000")) {
            assertEquals("�", root.querySelector("#$escaped")?.get("id"), escaped)
        }
        assertEquals("�", root.querySelector(".--dash._foo[id='\u0000']")?.get("id"))
        assertEquals("🌍x", root.querySelector("#\\01F30Dx")?.get("id"))
        for (space in listOf(" ", "\t", "\r", "\n", "\u000c", "\r\n")) {
            assertEquals("a9", root.querySelector("#\\61" + space + "9")?.get("id"))
        }
        assertNull(root.querySelector("#\\619"))
    }

    @Test
    fun quotedStringsContinueAcrossEscapedNewlinesOnly() {
        val root = HtmlParser.parseFragment("<p id=p title='firstsecond'>")
        for (newline in listOf("\r", "\n", "\r\n", "\u000c")) {
            val continued = "[title='first\\" + newline + "second']"
            assertEquals("p", root.querySelector(continued)?.get("id"))
            assertFailsWith<HtmlSelectorException> { root.querySelector("[title='first" + newline + "second']") }
            assertFailsWith<HtmlSelectorException> { root.querySelector("#\\" + newline + "p") }
        }
        // EOF closes strings and blocks. An unfinished comment also ends at EOF.
        assertEquals("p", root.querySelector("[title='firstsecond")?.get("id"))
        assertEquals("p", root.querySelector("p[id")?.get("id"))
        assertEquals("p", root.querySelector("p/*")?.get("id"))
    }

    @Test
    fun forgivingListsDoNotSplitAtNestedOrQuotedCommas() {
        val root = HtmlParser.parseFragment("<b id=b></b><i id=i></i><p id=p>")
        for (invalid in listOf(
            ":unknown(.a, #i)", ":no([x='a,b'], #i)", ":unknown(\"a\\\",b\", #i)",
            "#3\\,#i", ":bad /* ,#i */", "[x=3,#i]", ":unknown(:not(#b), #i)",
        )) {
            assertEquals(listOf("b", "p"), root.ids(":is(#b, $invalid, #p)"), invalid)
            assertEquals(listOf("b", "p"), root.ids(":where(#b, $invalid, #p)"), invalid)
            assertFailsWith<HtmlSelectorException>(invalid) { root.querySelector(":not(#b, $invalid, #p)") }
        }
        assertEquals(listOf("b"), root.ids(":is(#b, :unknown('unfinished\\"))
        assertEquals(listOf("b"), root.ids(":where(#b, :unknown("))
    }

    @Test
    fun unsupportedSyntaxReportsTheOffsetThatStoppedParsing() {
        for ((css, offset) in mapOf(
            "|" to 1, "*|#x" to 2, "p)" to 1, "[id!=x]" to 3, "[id=x wrong]" to 11,
            ":nth-child(one)" to 14, ":nth-child(2n +)" to 15, ":nth-child(2 of#x)" to 15,
            "a::before()" to 10, "a:missing()" to 10, ".a#1" to 3,
        )) {
            val failure = assertFailsWith<HtmlSelectorException>(css) { HtmlSelector.compile(css) }
            assertEquals(offset, failure.offset, css)
        }
    }

    @Test
    fun namespacedAttributesLinksAndInheritedLanguages() {
        val root = HtmlParser.parseFragment(
            """<div lang=en-GB><svg xml:lang="fr" lang="it">
                <a id=old xlink:href="#One"><text id=label>x</text></a>
                <a id=new href="#new" xml:lang=""/><a id=absent />
                <a id=both href="#x" xlink:href="#two" xml:lang="de-DE"/>
                </svg><math><mi id=term href="#term">x</mi></math></div>""",
        )
        assertEquals(listOf("old", "new", "both"), root.ids("a:any-link"))
        assertEquals(listOf("new", "both", "term"), root.ids("[|href]"))
        assertEquals(listOf("old", "new", "both", "term"), root.ids("[*|href]"))
        assertEquals(listOf("old"), root.ids("[*|href='#one' i]"))
        assertEquals(listOf("both"), root.ids("[*|href='#two' s]"))
        assertNull(root.querySelector("[*|href='#one'], [*|title], |a, |*"))
        assertEquals(listOf("old", "label", "absent"), root.ids("[id]:lang(FR)"))
        assertEquals(listOf("new"), root.ids("a:not(:lang('*'))"))
        assertEquals(listOf("both"), root.ids("a:lang(de):lang(de-DE)"))
        assertEquals(listOf("term"), root.ids("mi:lang(EN):not(:link)"))
        assertEquals(listOf("both"), root.ids("[*|lang|=de]"))
        val link = root.querySelector("#old")!!
        assertTrue(link.matches("[*|href^='#']"))
        assertFalse(link.matches("[*|href^='#one' s], [*|href$='too long']"))
    }
}
