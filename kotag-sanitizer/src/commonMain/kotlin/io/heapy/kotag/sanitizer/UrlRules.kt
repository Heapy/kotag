package io.heapy.kotag.sanitizer

/**
 * Recognize a subset of browser URLs, after HTML character-reference decoding.
 * No scheme guessing, percent-decoding or platform-specific URL parsers. This checks
 * the kind of URL a browser can navigate to, not who operates the destination.
 */
internal class UrlRules(
    private val protocols: Set<String>,
    private val relative: Boolean,
    private val remoteImages: Boolean,
) {
    fun filter(input: String, image: Boolean): String? {
        // Bound repeated work when formatting reconstruction shares a large attribute.
        if (input.length !in 1..8192) return null
        val value = input.trim(' ')
        if (value.isEmpty() || value.any { it.forbiddenInUrl() }) return null
        val separator = value.indexOfAny(charArrayOf(':', '/', '?', '#'))
        if (separator < 0 || value[separator] != ':') {
            if (!relative || value.startsWith("//") || (image && value[0] == '#')) return null
            // Avoid ambiguous, multiply encoded scheme prefixes. Query strings and
            // fragments are opaque and can contain literal ampersands or colons.
            val end = if (separator < 0) value.length else separator
            for (i in 0 until end) {
                if (value[i] == '&') return null
                if (value[i] == '%' && i + 2 < end) {
                    when (value.substring(i + 1, i + 3).lowercase()) {
                        "3a", "2f", "5c", "25" -> return null
                    }
                }
            }
            return value
        }
        if (separator !in 4..6) return null
        val scheme = value.substring(0, separator)
        if (!scheme.all { it.isAsciiLetter() }) return null
        val protocol = scheme.lowercase()
        if (protocol !in protocols || image && (!remoteImages || protocol != "https")) return null
        val rest = value.substring(separator + 1)
        if (protocol == "mailto") {
            if (!mailbox(rest)) return null
        } else {
            if (!rest.startsWith("//")) return null
            val end = rest.indexOfAny(charArrayOf('/', '?', '#'), 2)
            val authority = rest.substring(2, if (end < 0) rest.length else end)
            if (!webAuthority(authority)) return null
        }
        return value
    }
}

private fun Char.forbiddenInUrl(): Boolean =
    this <= ' ' || this in '\u007f'..'\u009f' || isWhitespace() || this == '\\' ||
        this == '<' || this == '>' || this == '"' || this == '\u0060' || this == '\ufffd' ||
        this in '\u200b'..'\u200f' || this in '\u202a'..'\u202e' ||
        this in '\u2060'..'\u206f' || this == '\ufeff'

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

// Deliberately conservative. Use ASCII (including punycode) host names and optional
// decimal ports. User info, encoded hosts and bracketed address literals are excluded.
private fun webAuthority(authority: String): Boolean {
    val split = authority.indexOf(':')
    if (split < 0) return hostName(authority)
    val port = authority.substring(split + 1)
    return port.length in 1..5 && port.all { it in '0'..'9' } && port.toInt() in 1..65535 &&
        hostName(authority.substring(0, split))
}

private fun hostName(host: String): Boolean {
    if (host.length !in 1..253) return false
    var length = 0
    var hyphen = false
    for (ch in host) {
        if (ch == '.') {
            if (length == 0 || hyphen) return false
            length = 0
        } else {
            if (ch == '-' && length == 0) return false
            if (ch != '-' && !ch.isAsciiLetter() && ch !in '0'..'9') return false
            if (++length > 63) return false
        }
        hyphen = ch == '-'
    }
    return length > 0 && !hyphen
}

private fun mailbox(value: String): Boolean {
    val at = value.indexOf('@')
    if (at !in 1..64 || !hostName(value.substring(at + 1))) return false
    // A single recipient, no headers or body.
    return value.substring(0, at).all { it.isAsciiLetter() || it in '0'..'9' || it in "._+-" }
}
