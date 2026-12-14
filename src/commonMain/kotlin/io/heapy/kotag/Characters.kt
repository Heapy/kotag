package io.heapy.kotag

internal fun Char.isSpace(): Boolean =
    this == ' ' || this == '\t' || this == '\n' || this == '\u000c' || this == '\r'

internal fun Char.isAlpha(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
internal fun Char.isAlphanumeric(): Boolean = isAlpha() || this in '0'..'9'
internal fun Char.asciiLowercase(): Char = if (this in 'A'..'Z') this + 32 else this

// HTML case folding is ASCII-only, including in foreign element and attribute names.
internal fun String.asciiLowercase(): String {
    val first = indexOfFirst { it in 'A'..'Z' }
    if (first < 0) return this
    return buildString(length) {
        append(this@asciiLowercase, 0, first)
        for (i in first until this@asciiLowercase.length) append(this@asciiLowercase[i].asciiLowercase())
    }
}

internal fun CharSequence.matchesAscii(lowercase: String, start: Int): Boolean {
    if (length - start < lowercase.length) return false
    return lowercase.indices.all { this[start + it].asciiLowercase() == lowercase[it] }
}

internal fun String.replaceNulls(): String = if ('\u0000' in this) replace('\u0000', '\ufffd') else this

// Keep offsets into the generated string rather than allocating 2,231 keys and
// values. All entries use "name=value " and a value can itself be an equals sign.
private const val REFERENCE_MASK = 4095
private fun referenceSlot(hash: Int): Int = (hash xor (hash ushr 16)) and REFERENCE_MASK

private val referenceIndex by lazy {
    val index = IntArray(REFERENCE_MASK + 1)
    var pos = 0
    while (pos < NAMED_REFERENCES.length) {
        val start = pos
        var hash = 0
        while (NAMED_REFERENCES[pos] != '=') hash = hash * 31 + NAMED_REFERENCES[pos++].code
        var slot = referenceSlot(hash)
        while (index[slot] != 0) slot = (slot + 1) and REFERENCE_MASK
        index[slot] = start + 1
        pos = NAMED_REFERENCES.indexOf(' ', pos) + 1
        if (pos == 0) break
    }
    index
}

private fun referenceValue(input: String, start: Int, end: Int, hash: Int): Int {
    val index = referenceIndex
    val length = end - start
    var slot = referenceSlot(hash)
    while (true) {
        val key = index[slot] - 1
        if (key < 0) return -1
        if (NAMED_REFERENCES.getOrNull(key + length) == '=' &&
            input.regionMatches(start, NAMED_REFERENCES, key, length)
        ) return key + length + 1
        slot = (slot + 1) and REFERENCE_MASK
    }
}

private fun StringBuilder.appendValue(pos: Int) {
    var i = pos
    while (i < NAMED_REFERENCES.length && NAMED_REFERENCES[i] != ' ') append(NAMED_REFERENCES[i++])
}

/** Decode after token boundaries are known, so a decoded '<', quote or space never changes the syntax. */
internal fun String.decodeReferences(
    attribute: Boolean = false,
    tracker: SourceTracker?,
    offset: Int,
    unquoted: Boolean = false,
): String {
    var amp = indexOf('&')
    if (amp == -1) {
        tracker?.characters(this, 0, length, offset, unquoted)
        return this
    }
    val source = this
    return buildString(length) {
        var start = 0
        while (amp >= 0) {
            tracker?.characters(source, start, amp, offset, unquoted)
            append(source, start, amp)
            start = when (source.getOrNull(amp + 1)) {
                '#' -> appendNumericReference(source, amp + 2, tracker, offset)
                else -> appendNamedReference(source, amp + 1, attribute, tracker, offset)
            }
            amp = source.indexOf('&', start)
        }
        tracker?.characters(source, start, source.length, offset, unquoted)
        append(source, start, source.length)
    }
}

private fun StringBuilder.appendNamedReference(
    input: String, start: Int, attribute: Boolean, tracker: SourceTracker?, offset: Int,
): Int {
    var end = start
    var hash = 0
    while (end < input.length && end - start < MAX_NAME_LENGTH && input[end].isAlphanumeric()) {
        hash = hash * 31 + input[end++].code
    }
    if (input.getOrNull(end) == ';' && end != start) {
        val value = referenceValue(input, start, end + 1, hash * 31 + ';'.code)
        if (value >= 0) {
            appendValue(value)
            return end + 1
        }
    }

    // Only legacy names can match a shorter prefix without the semicolon.
    var best = -1
    var matched = start
    hash = 0
    for (i in start until minOf(end, start + MAX_LEGACY_LENGTH)) {
        hash = hash * 31 + input[i].code
        val value = referenceValue(input, start, i + 1, hash)
        if (value >= 0) {
            best = value
            matched = i + 1
        }
    }
    if (best >= 0) {
        val next = input.getOrNull(matched)
        if (!attribute || (next != '=' && next?.isAlphanumeric() != true)) {
            tracker?.error("missing-semicolon-after-character-reference", offset + matched)
            appendValue(best)
            return matched
        }
    } else if (tracker != null && end > start) {
        while (end < input.length && input[end].isAlphanumeric()) end++
        if (input.getOrNull(end) == ';') tracker.error("unknown-named-character-reference", offset + end)
    }
    append('&')
    return start
}

// Numeric character references in the C1 range use this historical Windows-1252 mapping.
private const val C1 = "\u20ac\u0081\u201a\u0192\u201e\u2026\u2020\u2021\u02c6\u2030\u0160\u2039\u0152\u008d\u017d\u008f" +
    "\u0090\u2018\u2019\u201c\u201d\u2022\u2013\u2014\u02dc\u2122\u0161\u203a\u0153\u009d\u017e\u0178"

private fun StringBuilder.appendNumericReference(
    input: String, start: Int, tracker: SourceTracker?, offset: Int,
): Int {
    val hex = input.getOrNull(start)?.asciiLowercase() == 'x'
    val radix = if (hex) 16 else 10
    val first = if (hex) start + 1 else start
    var end = first
    var value = 0
    while (end < input.length) {
        val c = input[end]
        val digit = when {
            c in '0'..'9' -> c - '0'
            hex && c.asciiLowercase() in 'a'..'f' -> c.asciiLowercase() - 'a' + 10
            else -> break
        }
        // Keep consuming arbitrarily long digit runs without overflowing.
        if (value <= 0x10ffff) value = value * radix + digit
        end++
    }
    if (end == first) {
        tracker?.error("absence-of-digits-in-numeric-character-reference", offset + end)
        append("&#")
        return start
    }
    val semicolon = input.getOrNull(end) == ';'
    if (semicolon) end++ else tracker?.error("missing-semicolon-after-character-reference", offset + end)
    if (tracker != null) {
        val code = when {
            value == 0 -> "null-character-reference"
            value > 0x10ffff -> "character-reference-outside-unicode-range"
            value in 0xd800..0xdfff -> "surrogate-character-reference"
            isNonCharacter(value) -> "noncharacter-character-reference"
            isControl(value) || value == 13 -> "control-character-reference"
            else -> null
        }
        if (code != null) tracker.error(code, offset + end)
    }
    when {
        value == 0 || value in 0xd800..0xdfff || value > 0x10ffff -> append('\ufffd')
        value in 0x80..0x9f -> append(C1[value - 0x80])
        value < 0x10000 -> append(value.toChar())
        else -> {
            append((0xd800 + ((value - 0x10000) shr 10)).toChar())
            append((0xdc00 + (value and 0x3ff)).toChar())
        }
    }
    return end
}
