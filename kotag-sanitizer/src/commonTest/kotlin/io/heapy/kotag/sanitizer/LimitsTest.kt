package io.heapy.kotag.sanitizer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LimitsTest {
    @Test
    fun rejectsInvalidConfiguration() {
        assertFailsWith<IllegalArgumentException> { HtmlSanitizer { maxInputChars = -1 } }
        assertFailsWith<IllegalArgumentException> { HtmlSanitizer { maxNodes = -1 } }
        assertFailsWith<IllegalArgumentException> { HtmlSanitizer { maxOutputChars = -1 } }
    }

    @Test
    fun limitsAreInclusiveAndCheckedWithoutPartialOutput() {
        val zero = HtmlSanitizer { maxInputChars = 0; maxOutputChars = 0; maxNodes = 0 }
        zero.expect("", "")
        val small = HtmlSanitizer {
            maxInputChars = 2
            maxNodes = 1
            maxOutputChars = 2
        }
        small.expect("🌱", "🌱")
        val destination = StringBuilder("before")
        val excess = assertFailsWith<HtmlSanitizationLimitException> { small.sanitizeTo("🌱!", destination) }
        assertEquals("input", excess.resource)
        assertEquals(2, excess.maximum)
        val escaped = assertFailsWith<HtmlSanitizationLimitException> { small.sanitizeTo("&", destination) }
        assertEquals("output", escaped.resource)
        assertEquals("before", destination.toString())
        small.sanitizeTo("ok", destination)
        assertEquals("beforeok", destination.toString())
    }

    @Test
    fun nodeCountIncludesDiscardedAndImpliedElements() {
        val sanitizer = HtmlSanitizer(HtmlPolicy.GitHub) { maxNodes = 3 }
        sanitizer.expect("<p>hi</p>", "<p>hi</p>")
        for (input in listOf("<table><tr><td>", "<script>x</script><script>y</script>", "<br>".repeat(4))) {
            val failure = assertFailsWith<HtmlSanitizationLimitException> { sanitizer.sanitize(input) }
            assertEquals("nodes", failure.resource)
            assertEquals(3, failure.maximum)
        }
    }

    @Test
    fun outputLimitIncludesSynthesizedMarkup() {
        val sanitizer = HtmlSanitizer(HtmlPolicy.Basic) { maxOutputChars = 8 }
        assertEquals("<p>x</p>", sanitizer.sanitize("<p>x"))
        val failure = assertFailsWith<HtmlSanitizationLimitException> { sanitizer.sanitize("<p>xx") }
        assertEquals("output", failure.resource)
        assertEquals(8, failure.maximum)
    }

    @Test
    fun rendererInputIsBoundedAndAppliesNullAndSliceContracts() {
        val sanitizer = HtmlSanitizer(HtmlPolicy.Basic) { maxInputChars = 13 }
        assertEquals("<b>nullul</b>", sanitizer.sanitizeRendered { sink ->
            sink.append('<').append("ab>", 1, 3).append(null).append(null, 1, 3).append("</b")
            sink.append('>')
        })
        assertFailsWith<HtmlSanitizationLimitException> {
            sanitizer.sanitizeRendered { it.append("1234567890123").append('!') }
        }
        assertFailsWith<HtmlSanitizationLimitException> {
            sanitizer.sanitizeRendered { it.append("x".repeat(14)) }
        }
        for ((start, end) in listOf(-1 to 0, 3 to 2, 0 to 4)) {
            assertFailsWith<IndexOutOfBoundsException> {
                sanitizer.sanitizeRendered { it.append("abc", start, end) }
            }
        }
    }

    @Test
    fun deepTreesDoNotUseTheCallStack() {
        val depth = 4_000
        val html = "<div>".repeat(depth) + "<b>ok</b>" + "</div>".repeat(depth)
        markdown.expect(html, "<b>ok</b>")
        github.expect(html, html)
    }
}
