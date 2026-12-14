package io.heapy.kotag

/** A single token (or text segment) exceeded the configured normalized UTF-16 length. */
public class HtmlTokenLimitException internal constructor(public val maxTokenChars: Int) :
    IllegalStateException("HTML token length limit exceeded ($maxTokenChars)")

/**
 * Pull only when a token requires more input. Complete chunks normally pass through as
 * strings. A cross-chunk token can grow a StringBuilder without copying every prefix.
 */
internal class ChunkInput(
    private val chunks: Iterator<String>,
    private val maxTokenChars: Int,
) {
    private var previousCr = false
    private var exhausted = false

    init {
        require(maxTokenChars > 0) { "maxTokenChars must be positive" }
    }

    fun next(): String? {
        if (exhausted) return null
        while (chunks.hasNext()) {
            val chunk = chunks.next()
            if (chunk.isEmpty()) continue
            val skipLf = previousCr && chunk[0] == '\n'
            previousCr = chunk.last() == '\r'
            val input = if (skipLf) chunk.substring(1) else chunk
            if (input.isNotEmpty()) return input.normalized()
        }
        exhausted = true
        return null
    }

    fun checkLength(length: Int) {
        if (length > maxTokenChars) throw HtmlTokenLimitException(maxTokenChars)
    }

    fun extend(source: CharSequence, start: Int): CharSequence? {
        checkLength(source.length - start)
        val chunk = next() ?: return null
        if (chunk.length > Int.MAX_VALUE - source.length) throw HtmlTokenLimitException(maxTokenChars)
        val buffer = source as? StringBuilder ?: StringBuilder(source)
        return buffer.append(chunk)
    }
}
