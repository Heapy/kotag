package io.heapy.kotag

internal sealed interface Token
internal class StartTag(
    var name: String,
    var attributes: Map<String, String> = emptyMap(),
    var selfClosing: Boolean = false,
) : Token
internal class EndTag(var name: String) : Token
internal class Characters(var data: String) : Token
internal class Comment(val data: String) : Token
internal class Instruction(val target: String, val data: String) : Token
internal class Doctype(
    val name: String?,
    val publicId: String?,
    val systemId: String?,
    val forceQuirks: Boolean,
) : Token
internal data object Eof : Token

internal enum class TextMode { DATA, RCDATA, RAWTEXT, SCRIPT, PLAINTEXT, CDATA }

/**
 * Pull tokenizer. Only the tree builder knows whether a start tag changed the text mode,
 * and whether the next markup declaration can introduce a CDATA section.
 */
internal class Tokenizer(
    input: String,
    var mode: TextMode = TextMode.DATA,
    private var lastStartTag: String? = null,
    private val tracker: SourceTracker? = null,
    private val chunks: ChunkInput? = null,
    lazyInput: Boolean = false,
) {
    // CR and LF are interchangeable HTML whitespace when recognizing markup. Without
    // locations, normalize returned data before reference decoding, avoiding a second
    // document-sized copy for CRLF pages. Tracked mode works in normalized coordinates.
    // A caller asking only for the first event should not pay for a full-input scan.
    private val normalizeSlices = tracker == null && chunks == null && (lazyInput || '\r' in input)
    private var source: CharSequence = if (tracker == null) input else input.normalized()
    private var tokenStart = 0

    // These are borrowed by the tree builder for one dispatch. Never expose a mutable
    // token to callers or retain it after next() (names and attribute maps are stable).
    private val startToken = StartTag("")
    private val endToken = EndTag("")
    private val textToken = Characters("")
    // Small per-input cache for repeated class names, attribute values and text.
    // Always check the full slice on a hit. Unrelated documents never share entries.
    private val slices = if (input.length >= 2048 || chunks != null) arrayOfNulls<String>(256) else null
    private var pos = 0
    private val current: Char? get() = peek(pos)

    private fun available(index: Int): Boolean = index < source.length || fill(index)

    private fun fill(index: Int): Boolean {
        val chunks = chunks ?: return false
        while (index >= source.length) source = chunks.extend(source, tokenStart) ?: return false
        return true
    }

    private fun peek(index: Int): Char? = if (available(index)) source[index] else null

    private fun match(value: String, start: Int, ascii: Boolean = false): Boolean {
        if (start < 0) return false
        if (source.length - start >= value.length) {
            return if (ascii) source.matchesAscii(value, start) else source.startsWith(value, start)
        }
        if (chunks == null) return false
        // Stop at the first mismatch. A short complete token must not pull the next chunk.
        for (i in value.indices) {
            val c = peek(start + i) ?: return false
            if ((if (ascii) c.asciiLowercase() else c) != value[i]) return false
        }
        return true
    }

    private fun data(start: Int, end: Int): String =
        if (normalizeSlices) (source as String).normalized(start, end) else source.substring(start, end)

    private fun slice(start: Int, end: Int): String {
        val length = end - start
        if (length == 0) return ""
        val source = source
        if (normalizeSlices && source[start] == '\r' && (length == 1 || length == 2 && source[start + 1] == '\n')) {
            return "\n"
        }
        if (slices == null || length > 48) return data(start, end)
        val slot = (length * 31 + source[start].code * 17 + source[end - 1].code * 7 +
            source[start + length / 2].code) and 255
        val cached = slices[slot]
        if (cached != null && length == cached.length && source.regionMatches(start, cached, 0, length)) return cached
        return data(start, end).also { slices[slot] = it }
    }

    private fun find(quote: Char): Int {
        var start = pos
        while (true) {
            val end = source.indexOf(quote, start)
            if (end >= 0) return end
            start = source.length
            if (!fill(start)) return -1
        }
    }

    private fun advanceWindow(stream: ChunkInput) {
        if (pos == source.length) {
            source = stream.next() ?: ""
            pos = 0
        } else if (pos > 8192 && pos >= source.length / 2) {
            // A sequence of chunks split inside tags must not pin the entire document.
            source = source.substring(pos)
            pos = 0
        }
    }

    fun next(allowCdata: Boolean = false): Token {
        val token = read(allowCdata)
        chunks?.checkLength(pos - tokenStart)
        tracker?.emitted(token, tokenStart, pos)
        return token
    }

    private fun read(allowCdata: Boolean): Token {
        while (true) {
            if (chunks != null) {
                advanceWindow(chunks)
                if (source.isEmpty()) return Eof
            }
            tokenStart = pos
            if (mode != TextMode.DATA) {
                val text = textContent()
                if (text.isNotEmpty()) return characters(text)
                continue
            }
            if (pos >= source.length) return Eof
            if (source[pos] != '<') {
                val start = pos
                pos = source.indexOf('<', start).let { if (it < 0) source.length else it }
                if (chunks != null && pos == source.length) pos = textBoundary(start, references = true)
                val data = when {
                    pos == start + 1 && source[start] == '\n' -> "\n"
                    pos == start + 1 && source[start] == ' ' -> " "
                    else -> slice(start, pos).decodeReferences(tracker = tracker, offset = start)
                }
                return characters(data)
            }
            pos++
            when (current) {
                '!' -> {
                    pos++
                    when {
                        consume("--") -> return comment()
                        match("doctype", pos, ascii = true) -> {
                            pos += 7
                            return doctype()
                        }
                        consume("[CDATA[") -> {
                            if (!allowCdata) {
                                tracker?.error("cdata-in-html-content", pos - 1)
                                pos -= 7
                                return bogusComment()
                            }
                            mode = TextMode.CDATA
                            val text = textContent()
                            if (text.isNotEmpty()) return characters(text)
                        }
                        else -> {
                            tracker?.error("incorrectly-opened-comment", pos)
                            return bogusComment()
                        }
                    }
                }
                '?' -> return instruction()
                '/' -> {
                    pos++
                    val next = current
                    when {
                        next == null -> {
                            tracker?.error("eof-before-tag-name", pos)
                            return characters("</")
                        }
                        next == '>' -> {
                            tracker?.error("missing-end-tag-name", pos)
                            pos++
                        }
                        next.isAlpha() -> return tag(endTag = true)
                        else -> {
                            tracker?.error("invalid-first-character-of-tag-name", pos)
                            return bogusComment()
                        }
                    }
                }
                else -> {
                    if (current?.isAlpha() == true) return tag(endTag = false)
                    tracker?.error(if (current == null) "eof-before-tag-name" else "invalid-first-character-of-tag-name", pos)
                    return characters("<")
                }
            }
        }
    }

    private fun checkNulls(start: Int, end: Int) {
        if (tracker == null) return
        for (i in start until end) if (source[i] == '\u0000') tracker.error("unexpected-null-character", i)
    }

    private fun characters(data: String): Characters {
        textToken.data = data
        return textToken
    }

    private fun take(c: Char): Boolean {
        if (!available(pos) || source[pos] != c) return false
        pos++
        return true
    }

    private fun consume(value: String): Boolean {
        if (!match(value, pos)) return false
        pos += value.length
        return true
    }

    private fun skipSpaces() {
        while (available(pos) && source[pos].isSpace()) pos++
    }

    private fun Char.isTagDelimiter(): Boolean = isSpace() || this == '>' || this == '/'

    private fun name(attribute: Boolean): String {
        val start = pos
        // '=' is part of an attribute name if it is the first character.
        var hash = source[pos++].asciiLowercase().code
        while (available(pos)) {
            val c = source[pos]
            if (c.isTagDelimiter() || (attribute && c == '=')) break
            hash = hash * 31 + c.asciiLowercase().code
            pos++
        }
        if (tracker != null) {
            for (i in start until pos) {
                when (source[i]) {
                    '\u0000' -> tracker.error("unexpected-null-character", i)
                    '"', '\'', '<' -> if (attribute) tracker.error("unexpected-character-in-attribute-name", i)
                    '=' -> if (attribute && i == start) tracker.error("unexpected-equals-sign-before-attribute-name", i)
                }
            }
        }
        return source.knownHtmlName(start, pos, hash) ?: customName(start, pos, hash)
    }

    // Repeated custom elements and data-* keys should not allocate on every tag.
    // Share the per-input cache with slices, which may contain mixed case or raw nulls.
    private fun customName(start: Int, end: Int, hash: Int): String {
        val length = end - start
        if (slices == null || length > 48) return source.substring(start, end).replaceNulls().asciiLowercase()
        val slot = (hash xor (hash ushr 16)) and slices.lastIndex
        val cached = slices[slot]
        if (cached != null && length == cached.length && source.matchesAscii(cached, start) && '\u0000' !in cached) {
            return cached
        }
        return source.substring(start, end).replaceNulls().asciiLowercase().also { slices[slot] = it }
    }

    private fun tag(endTag: Boolean): Token {
        val name = name(attribute = false)
        var selfClosing = false
        var attributes: Attributes? = null
        if (!take('>')) {
            while (true) {
                skipSpaces()
                when (current) {
                    null -> {
                        tracker?.error("eof-in-tag", pos)
                        return Eof // Discard the incomplete tag.
                    }
                    '>', '/' -> {
                        selfClosing = source[pos++] == '/'
                        if (!selfClosing || take('>')) break
                        if (current != null) tracker?.error("unexpected-solidus-in-tag", pos)
                    }
                    else -> {
                        val start = pos
                        val key = name(attribute = true)
                        val keyEnd = pos
                        if (tracker != null && attributes?.containsKey(key) == true) {
                            tracker.error("duplicate-attribute", keyEnd)
                        }
                        skipSpaces()
                        val hasValue = take('=')
                        val value = if (hasValue) attributeValue() else ""
                        tracker?.attribute(key, start, if (hasValue) pos else keyEnd)
                        if (!endTag || tracker != null) {
                            if (attributes == null) attributes = Attributes(key, value)
                            else attributes.add(key, value)
                        }
                    }
                }
            }
        }
        if (endTag) {
            if (attributes != null) tracker?.error("end-tag-with-attributes", pos - 1)
            if (selfClosing) tracker?.error("end-tag-with-trailing-solidus", pos - 1)
            endToken.name = name
            return endToken
        }
        lastStartTag = name
        startToken.name = name
        startToken.attributes = attributes ?: emptyMap()
        startToken.selfClosing = selfClosing
        return startToken
    }

    private fun attributeValue(): String {
        skipSpaces()
        val quote = current
        val start: Int
        val end: Int
        val quoted = quote == '"' || quote == '\''
        if (quoted) {
            start = ++pos
            val match = find(quote)
            end = if (match < 0) source.length else match
            pos = if (match < 0) end else end + 1
        } else {
            start = pos
            while (available(pos) && !source[pos].isSpace() && source[pos] != '>') pos++
            end = pos
            if (pos == start && current == '>') tracker?.error("missing-attribute-value", pos)
        }
        val value = slice(start, end).decodeReferences(attribute = true, tracker, start, unquoted = !quoted).replaceNulls()
        if (tracker != null && quoted && pos < source.length && !source[pos].isTagDelimiter()) {
            tracker.error("missing-whitespace-between-attributes", pos)
        }
        return value
    }

    /** Hold back an incomplete reference or a split surrogate pair, never a whole text run. */
    private fun textBoundary(start: Int, references: Boolean): Int {
        if (pos == start) return pos
        if (source[pos - 1].isHighSurrogate()) {
            if (pos - start > 1) return pos - 1
            return if (peek(pos)?.isLowSurrogate() == true) pos + 1 else pos
        }
        if (!references) return pos
        var amp = pos - 1
        while (amp >= start && source[amp].isAlphanumeric()) amp--
        if (amp >= start && source[amp] == '#') amp--
        if (amp < start || source[amp] != '&') return pos
        if (amp > start) return amp

        var end = start + 1
        if (peek(end) == '#') {
            end++
            val hex = peek(end)?.asciiLowercase() == 'x'
            if (hex) end++
            while (available(end)) {
                val c = source[end]
                if (c !in '0'..'9' && !(hex && c.asciiLowercase() in 'a'..'f')) break
                end++
            }
        } else {
            while (end - start <= MAX_NAME_LENGTH && peek(end)?.isAlphanumeric() == true) end++
        }
        return if (peek(end) == ';') end + 1 else end
    }

    private fun textContent(): String {
        val start = pos
        val state = mode
        mode = TextMode.DATA
        when (state) {
            TextMode.CDATA -> {
                if (chunks == null) {
                    val end = source.indexOf("]]>", pos)
                    if (end < 0) tracker?.error("eof-in-cdata", source.length)
                    pos = if (end < 0) source.length else end + 3
                    return data(start, if (end < 0) pos else end)
                }
                while (pos < source.length) {
                    if (source[pos] == ']' && consume("]]>")) return data(start, pos - 3)
                    pos++
                }
                mode = state
                pos = textBoundary(start, references = false)
                return data(start, pos)
            }
            TextMode.PLAINTEXT -> pos = source.length
            TextMode.SCRIPT -> scanScript()
            TextMode.RCDATA, TextMode.RAWTEXT -> {
                while (seekMarkup() && !atEndTag()) pos++
            }
            TextMode.DATA -> error("Data is read directly")
        }
        if (chunks != null && pos == source.length) {
            mode = state
            pos = textBoundary(start, references = state == TextMode.RCDATA)
        }
        val text = data(start, pos)
        if (state == TextMode.RCDATA) return text.decodeReferences(tracker = tracker, offset = start).replaceNulls()
        checkNulls(start, pos)
        if (state == TextMode.SCRIPT && scriptState != ScriptState.NORMAL) {
            tracker?.error("eof-in-script-html-comment-like-text", pos)
        }
        return text.replaceNulls()
    }

    private fun seekMarkup(): Boolean {
        val next = source.indexOf('<', pos)
        pos = if (next < 0) source.length else next
        return next >= 0
    }

    private fun atEndTag(): Boolean {
        if (source[pos] != '<' || peek(pos + 1) != '/') return false
        val name = lastStartTag ?: return false
        return match(name, pos + 2, ascii = true) && peek(pos + 2 + name.length)?.isTagDelimiter() == true
    }

    private enum class ScriptState { NORMAL, ESCAPED, DOUBLE_ESCAPED }
    private var scriptState = ScriptState.NORMAL
    private var scriptDashes = 0

    // Inside <!-- ... -->, a nested <script> makes the first </script> literal text.
    private fun scanScript() {
        var state = scriptState
        var dashes = scriptDashes
        while (pos < source.length) {
            // Normal script data can only enter another state at '<'. In escaped
            // data every dash still matters for recognizing the closing '-->'.
            if (state == ScriptState.NORMAL && !seekMarkup()) break
            val c = source[pos]
            when {
                state != ScriptState.DOUBLE_ESCAPED && atEndTag() -> {
                    scriptState = ScriptState.NORMAL
                    scriptDashes = 0
                    return
                }
                state == ScriptState.NORMAL && c == '<' && match("<!--", pos) ->
                    state = ScriptState.ESCAPED
                state != ScriptState.NORMAL && c == '>' && dashes >= 2 ->
                    state = ScriptState.NORMAL
                state == ScriptState.ESCAPED && c == '<' && scriptNameAt(pos + 1) ->
                    state = ScriptState.DOUBLE_ESCAPED
                state == ScriptState.DOUBLE_ESCAPED && c == '<' && peek(pos + 1) == '/' &&
                    scriptNameAt(pos + 2) -> state = ScriptState.ESCAPED
            }
            dashes = if (c == '-') minOf(2, dashes + 1) else 0
            pos++
        }
        scriptState = state
        scriptDashes = dashes
    }

    private fun scriptNameAt(start: Int): Boolean =
        match("script", start, ascii = true) && peek(start + 6)?.isTagDelimiter() == true

    private fun bogusComment(): Comment {
        val start = pos
        while (available(pos) && source[pos] != '>') pos++
        checkNulls(start, pos)
        val data = data(start, pos).replaceNulls()
        if (pos < source.length) pos++
        return Comment(data)
    }

    private fun comment(): Comment {
        if (consume(">") || consume("->")) {
            tracker?.error("abrupt-closing-of-empty-comment", pos - 1)
            return Comment("")
        }
        val start = pos
        while (available(pos)) {
            val end = pos
            if (source[pos] == '-' && (consume("-->") || consume("--!>"))) {
                if (pos == end + 4) tracker?.error("incorrectly-closed-comment", pos - 1)
                return Comment(data(start, end).replaceNulls())
            }
            if (tracker != null) {
                if (source[pos] == '\u0000') tracker.error("unexpected-null-character", pos)
                if (source[pos] == '<' && source.startsWith("<!--", pos) &&
                    pos + 4 < source.length && source[pos + 4] != '>'
                ) tracker.error("nested-comment", pos + 4)
            }
            pos++
        }
        tracker?.error("eof-in-comment", pos)
        // A delimiter still pending in the comment end states is discarded at EOF.
        val pending = when {
            pos - start >= 3 && source.endsWith("--!") -> 3
            pos - start >= 2 && source.endsWith("--") -> 2
            pos > start && source.endsWith('-') -> 1
            else -> 0
        }
        return Comment(data(start, pos - pending).replaceNulls())
    }

    private fun instruction(): Token {
        val question = pos++
        if (current == null) return incompleteInstruction()
        if (current != '_' && current?.isAlpha() != true) {
            tracker?.error("invalid-first-character-of-processing-instruction-target", pos)
            return invalidInstruction(question)
        }
        val start = pos
        while (available(pos)) {
            val c = source[pos]
            if (c == '?' || c == '>' || c.isSpace()) break
            if (!c.isAlphanumeric() && c != '-' && c != '_') {
                tracker?.error("invalid-processing-instruction-target", pos)
                return invalidInstruction(question)
            }
            pos++
        }
        if (current == null) return incompleteInstruction()
        val targetEnd = pos
        val target = source.substring(start, pos)
        when (target.asciiLowercase()) {
            "xml", "xml-stylesheet" -> {
                tracker?.error("disallowed-processing-instruction-target", pos)
                return invalidInstruction(question)
            }
        }
        skipSpaces()
        val dataStart = pos
        while (available(pos) && source[pos] != '>') pos++
        // html5lib anchors an incomplete instruction at the end of its target.
        if (current == null) return incompleteInstruction(targetEnd)
        val dataEnd = if (pos > dataStart && source[pos - 1] == '?') pos - 1 else pos
        pos++
        return Instruction(target, data(dataStart, dataEnd))
    }

    private fun incompleteInstruction(at: Int = pos): Token {
        tracker?.error("eof-in-processing-instruction", at)
        return Eof
    }

    private fun invalidInstruction(question: Int): Comment {
        pos = question
        return bogusComment()
    }

    private fun doctype(): Doctype {
        if (current != null && current != '>' && current?.isSpace() != true) {
            tracker?.error("missing-whitespace-before-doctype-name", pos)
        }
        skipSpaces()
        val start = pos
        while (available(pos) && !source[pos].isSpace() && source[pos] != '>') pos++
        checkNulls(start, pos)
        val name = if (pos == start) null else source.substring(start, pos).asciiLowercase().replaceNulls()
        var publicId: String? = null
        var systemId: String? = null
        var forceQuirks = name == null
        var bogus = false

        fun identifier(kind: String, afterPublic: Boolean = false): String? {
            val before = pos
            skipSpaces()
            val quote = current
            if (quote != '\'' && quote != '"') {
                forceQuirks = true
                if (quote == '>') tracker?.error("missing-doctype-$kind-identifier", pos)
                else if (quote != null) {
                    tracker?.error("missing-quote-before-doctype-$kind-identifier", pos)
                    bogus = true
                }
                return null
            }
            if (pos == before) {
                if (afterPublic) tracker?.error("missing-whitespace-between-doctype-public-and-system-identifiers", pos)
                else tracker?.error("missing-whitespace-after-doctype-$kind-keyword", pos)
            }
            val first = ++pos
            while (available(pos) && source[pos] != quote && source[pos] != '>') pos++
            checkNulls(first, pos)
            val id = data(first, pos).replaceNulls()
            if (current == quote) pos++ else {
                if (current == '>') tracker?.error("abrupt-doctype-$kind-identifier", pos)
                forceQuirks = true
            }
            return id
        }

        skipSpaces()
        when {
            current == null -> Unit
            current == '>' -> if (name == null) tracker?.error("missing-doctype-name", pos)
            match("public", pos, ascii = true) -> {
                pos += 6
                publicId = identifier("public")
                if (!forceQuirks) {
                    val before = pos
                    skipSpaces()
                    if (current != '>' && current != null) {
                        pos = before
                        systemId = identifier("system", afterPublic = true)
                    }
                }
            }
            match("system", pos, ascii = true) -> {
                pos += 6
                systemId = identifier("system")
            }
            else -> {
                tracker?.error("invalid-character-sequence-after-doctype-name", pos)
                forceQuirks = true
                bogus = true
            }
        }
        skipSpaces()
        if (!bogus && current == null) {
            tracker?.error("eof-in-doctype", pos)
            forceQuirks = true
        } else if (!bogus && current != '>') {
            // Junk following a complete system identifier does not itself force quirks.
            tracker?.error("unexpected-character-after-doctype-system-identifier", pos)
        }
        val tail = pos
        while (available(pos) && source[pos] != '>') pos++
        checkNulls(tail, pos)
        if (pos < source.length) pos++
        return Doctype(name, publicId, systemId, forceQuirks)
    }
}
