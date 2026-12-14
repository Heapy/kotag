package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

internal class RobustnessTest {
    @Test
    fun nodeLimitIncludesImpliedElementsButNotFragmentScaffolding() {
        assertTrue(HtmlParser.parseFragment("", maxNodes = 0).childNodes.isEmpty())
        assertFailsWith<IllegalArgumentException> { HtmlParser.parse("", maxNodes = -1) }
        assertEquals(3, HtmlParser.parse("", maxNodes = 3).descendants().count())
        val limit = assertFailsWith<HtmlNodeLimitException> { HtmlParser.parse("", maxNodes = 2) }
        assertEquals(2, limit.maxNodes)

        val input = "<!doctype html><!--c--><?x?><p>one</>two"
        val document = HtmlParser.parse(input, maxNodes = 8)
        assertEquals("onetwo", document.body.textContent)
        assertEquals(8, document.descendants().count())
        assertFailsWith<HtmlNodeLimitException> { HtmlParser.parse(input, maxNodes = 7) }
    }

    @Test
    fun nodeLimitCountsReconstructedAndClonedNodes() {
        val reconstructed = "<b>1<p>2</b>"
        assertFailsWith<HtmlNodeLimitException> { HtmlParser.parseFragment(reconstructed, maxNodes = 4) }
        assertEquals("<b>1</b><p><b>2</b></p>", HtmlParser.parseFragment(reconstructed, maxNodes = 5).innerHtml())
        val input = "<select><selectedcontent></selectedcontent><option><i>x"
        assertFailsWith<HtmlNodeLimitException> { HtmlParser.parseFragment(input, maxNodes = 6) }
        assertEquals(7, HtmlParser.parseFragment(input, maxNodes = 7).descendants().count())
        assertFailsWith<HtmlNodeLimitException> { HtmlParser.parseFragment("<svg><g/></svg>", maxNodes = 1) }
    }

    @Test
    fun matchingFormattingEntriesUseAttributeValuesAndRespectMarkers() {
        val tags = "<b a=1 b=2><b b=2 a=1><b a=1 b=2><b b=2 a=1><b a=2 b=2>"
        val fragment = HtmlParser.parseFragment("<p>$tags<p>second")
        assertEquals(5, fragment.children.first().getElementsByTagName("b").size)
        assertEquals(4, fragment.children.last().getElementsByTagName("b").size)
        val cells = HtmlParser.parseFragment("<tr><td>$tags<td>$tags<p>one<p>two", "table")
        assertEquals(5, cells.getElementsByTagName("td").last().getElementsByTagName("b").size)
    }

    @Test
    fun manyDistinctFormattingTagsRetainTheirOwnAttributes() {
        val count = 2000
        val html = buildString {
            repeat(count) { append("<i id=$it>") }
            append("x")
            repeat(count) { append("</i>") }
        }
        val fragment = HtmlParser.parseFragment(html)
        assertEquals(count, fragment.getElementsByTagName("i").size)
        assertEquals("x", fragment.getElementById("1999")?.textContent)
    }

    @Test
    fun rejectInvalidContextNamesBeforeRequestingInput() {
        val chunks: Sequence<String> = sequence { error("Unexpected read") }
        for (name in listOf("", "div p", "a\tb", "tr\n", "a\rb", "\u000cp", "<div", "div>", "svg/")) {
            assertFailsWith<IllegalArgumentException>(name) { HtmlParser.parseFragment(chunks, name) }
            assertFailsWith<IllegalArgumentException>(name) { HtmlParser.parseFragment("", name) }
            assertFailsWith<IllegalArgumentException>(name) { HtmlParser.parseFragmentWithSource("", name) }
        }
    }

    @Test
    fun malformedInputsProduceConsistentTrees() {
        checkGeneratedMarkup(400)
    }
}
