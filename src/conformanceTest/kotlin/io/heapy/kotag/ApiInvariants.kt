package io.heapy.kotag

import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

// These are consistency checks across public APIs. The external oracles for the tokens
// and corrected trees remain in TokenizerConformanceTest and TreeConformanceTest.
internal fun verifyEventPaths(input: String, scripting: Boolean, label: String) {
    val expected = HtmlParser.tokens(input, scripting).coalesce()
    val pieces = input.chunked(1).asSequence()
    assertEquals(expected, HtmlParser.tokens(pieces, scripting).coalesce(), "Chunked token sequence $label")
    val complete = EventCapture()
    assertTrue(HtmlParser.scan(input, complete, scripting))
    assertEquals(expected, complete.events.asSequence().coalesce(), "Callbacks $label")
    val streamed = EventCapture()
    assertTrue(HtmlParser.scan(pieces, streamed, scripting))
    assertEquals(expected, streamed.events.asSequence().coalesce(), "Chunked callbacks $label")
}

internal fun HtmlParseResult<*>.verifySpans(): HtmlParent {
    var end = 0
    for (event in tokens) {
        val range = event.range
        check(end <= range.start && range.start < range.endExclusive && range.endExclusive <= source.length)
        assertSame(event, tokenAt(range.start))
        assertSame(event, tokenAt(range.endExclusive - 1))
        var previous = range.start
        for (attr in event.attributeRanges.values) {
            check(attr.start >= previous && attr.start < attr.endExclusive && attr.endExclusive <= range.endExclusive)
            previous = attr.endExclusive
        }
        end = range.endExclusive
    }
    for (error in errors) assertEquals(positionAt(error.position.offset), error.position)
    return root
}
