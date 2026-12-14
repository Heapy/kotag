@file:JvmName("HtmlIO")

package io.heapy.kotag

import java.io.Reader

/** Read decoded characters on demand. The caller retains responsibility for closing the reader. */
@JvmOverloads
public fun Reader.htmlChunks(bufferSize: Int = 8192): Sequence<String> {
    require(bufferSize > 0) { "bufferSize must be positive" }
    return sequence {
        val buffer = CharArray(bufferSize)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            if (count > 0) yield(String(buffer, 0, count))
        }
    }.constrainOnce()
}

/** Build a document without first loading the full reader into a string. Does not close this reader. */
@JvmOverloads
public fun Reader.parseHtml(
    scriptingEnabled: Boolean = false,
    maxNodes: Int = Int.MAX_VALUE,
    maxTokenChars: Int = Int.MAX_VALUE,
): HtmlDocument = HtmlParser.parse(htmlChunks(), scriptingEnabled, maxNodes, maxTokenChars)

/** One-shot, lazy event iteration, suitable for Java's enhanced for loop. Does not close this reader. */
@JvmOverloads
public fun Reader.htmlTokens(
    scriptingEnabled: Boolean = false,
    maxTokenChars: Int = Int.MAX_VALUE,
): Iterable<HtmlToken> = HtmlParser.tokens(htmlChunks(), scriptingEnabled, maxTokenChars).constrainOnce().asIterable()
