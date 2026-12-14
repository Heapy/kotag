package io.heapy.kotag.sanitizer

/** Check before appending, including on a single oversized attribute or text run. */
internal class LimitedBuffer(private val resource: String, private val maximum: Int) : Appendable {
    private val buffer = StringBuilder()

    private fun reserve(count: Int) {
        if (count > maximum - buffer.length) throw HtmlSanitizationLimitException(resource, maximum)
    }

    override fun append(value: Char): LimitedBuffer {
        reserve(1)
        buffer.append(value)
        return this
    }

    override fun append(value: CharSequence?): LimitedBuffer {
        val text = value ?: "null"
        return append(text, 0, text.length)
    }

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): LimitedBuffer {
        val text = value ?: "null"
        if (startIndex < 0 || endIndex < startIndex || endIndex > text.length) throw IndexOutOfBoundsException()
        reserve(endIndex - startIndex)
        buffer.append(text, startIndex, endIndex)
        return this
    }

    override fun toString(): String = buffer.toString()
}

/** Only for ordinary HTML text and double-quoted attributes with constant names. */
internal fun LimitedBuffer.encode(value: String, attribute: Boolean = false) {
    var start = 0
    var i = 0
    while (i < value.length) {
        val c = value[i]
        val replacement = when {
            c == '&' -> "&amp;"
            c == '<' -> "&lt;"
            c == '>' -> "&gt;"
            c == '"' && attribute -> "&quot;"
            c == '\r' -> "&#13;"
            c.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate() -> {
                i += 2
                continue
            }
            c.isSurrogate() || c == '\u0000' -> "\ufffd"
            else -> {
                i++
                continue
            }
        }
        if (start < i) append(value, start, i)
        append(replacement)
        start = ++i
    }
    if (start < value.length) append(value, start, value.length)
}
