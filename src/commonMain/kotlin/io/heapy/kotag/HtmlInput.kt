package io.heapy.kotag

import kotlin.jvm.JvmStatic

/** Explicit byte decoding for use with any parser entry point. No encoding guessing or I/O. */
public object HtmlInput {
    /**
     * Decode UTF-8, omitting one leading byte-order mark. Malformed sequences produce
     * replacement characters according to the WHATWG Encoding Standard.
     */
    @JvmStatic
    public fun utf8(bytes: ByteArray): String = Utf8Decoder().decode(bytes, finish = true)

    /**
     * Lazy incremental UTF-8 decoding. A byte-order mark, scalar value or malformed
     * sequence may cross any number of chunks. The input byte arrays are not retained.
     */
    @JvmStatic
    public fun utf8(chunks: Sequence<ByteArray>): Sequence<String> = sequence {
        val decoder = Utf8Decoder()
        for (chunk in chunks) {
            if (chunk.isEmpty()) continue
            val text = decoder.decode(chunk, finish = false)
            if (text.isNotEmpty()) yield(text)
        }
        if (decoder.incomplete) yield("\ufffd")
    }
}

// https://encoding.spec.whatwg.org/#utf-8-decoder
// Restrict the first continuation byte to exclude overlong forms, UTF-16 surrogates
// and scalar values above U+10FFFF. Reconsume an offending byte as a possible lead.
private class Utf8Decoder {
    private var remaining = 0
    private var code = 0
    private var lower = 0x80
    private var upper = 0xbf
    private var first = true

    val incomplete: Boolean get() = remaining != 0

    fun decode(bytes: ByteArray, finish: Boolean): String = buildString(bytes.size) {
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i++].toInt() and 0xff
            if (remaining == 0) {
                when (b) {
                    in 0..0x7f -> {
                        append(b.toChar())
                        first = false
                    }
                    in 0xc2..0xdf -> {
                        code = b and 0x1f
                        remaining = 1
                    }
                    in 0xe0..0xef -> {
                        if (b == 0xe0) lower = 0xa0
                        if (b == 0xed) upper = 0x9f
                        code = b and 0xf
                        remaining = 2
                    }
                    in 0xf0..0xf4 -> {
                        if (b == 0xf0) lower = 0x90
                        if (b == 0xf4) upper = 0x8f
                        code = b and 7
                        remaining = 3
                    }
                    else -> {
                        append('\ufffd')
                        first = false
                    }
                }
            } else {
                val valid = b in lower..upper
                lower = 0x80
                upper = 0xbf
                if (!valid) {
                    remaining = 0
                    append('\ufffd')
                    first = false
                    i--
                    continue
                }
                code = (code shl 6) or (b and 0x3f)
                if (--remaining == 0) {
                    if (code > 0xffff) {
                        append((0xd800 + ((code - 0x10000) shr 10)).toChar())
                        append((0xdc00 + (code and 0x3ff)).toChar())
                    } else if (!first || code != 0xfeff) {
                        append(code.toChar())
                    }
                    first = false
                }
            }
        }
        if (finish && incomplete) append('\ufffd')
    }
}
