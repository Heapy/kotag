package io.heapy.kotag

/**
 * Replace an original source range with literal markup. Use an empty range for
 * insertion and an empty replacement for deletion. This does no sanitization.
 * Use [HtmlParseResult.attributeEdit] to encode a decoded attribute value.
 */
public data class HtmlSourceEdit(public val range: HtmlSourceRange, public val replacement: String)

internal fun HtmlSourceRange.withAttributeValue(source: String, value: String): HtmlSourceEdit {
    require('\u0000' !in value) { "A null character cannot round-trip in an HTML attribute" }
    // A malformed name can itself begin with '='. The name always has at least one unit.
    var nameEnd = start + 1
    while (nameEnd < endExclusive && !source[nameEnd].isSpace() && source[nameEnd] != '=') nameEnd++
    val replacement = buildString {
        append(source, start, nameEnd).append("=\"")
        // Literal CR would undergo HTML newline normalization before reference decoding.
        escape(value, attribute = true, preserveCr = true)
        append('"')
    }
    return HtmlSourceEdit(this, replacement)
}

internal fun Appendable.applyEdits(source: String, edits: Iterable<HtmlSourceEdit>) {
    // At a shared boundary insertions precede a replacement. Stable sorting retains
    // declaration order for insertions at exactly the same offset.
    val ordered = edits.sortedWith(compareBy({ it.range.start }, { it.range.endExclusive }))
    var cursor = 0
    for ((range, _) in ordered) {
        require(range.start >= cursor && range.endExclusive in range.start..source.length) {
            "Overlapping or invalid source range $range"
        }
        cursor = range.endExclusive
    }
    cursor = 0
    for ((range, replacement) in ordered) {
        append(source, cursor, range.start)
        append(replacement)
        cursor = range.endExclusive
    }
    append(source, cursor, source.length)
}
