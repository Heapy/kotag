package io.heapy.kotag

/** CSS syntax for static HTML queries. Keep nesting bounded independently of document depth. */
internal class SelectorParser(private val css: String) {
    private var pos = 0
    private var depth = 0
    private var insideHas = false
    private val current: Char? get() = css.getOrNull(pos)

    fun parse(): List<SelectorChain> = group(nested = false)

    private fun group(
        nested: Boolean = true,
        relative: Boolean = false,
        forgiving: Boolean = false,
    ): List<SelectorChain> {
        if (depth >= 32) fail("Selector nesting exceeds 32 levels")
        depth++
        try {
            val alternatives = ArrayList<SelectorChain>()
            do {
                space()
                val start = pos
                try {
                    val chain = chain(relative)
                    if (current != null && current != ',' && !(nested && current == ')')) fail("Expected a combinator")
                    alternatives.add(chain)
                } catch (e: HtmlSelectorException) {
                    if (!forgiving) throw e
                    // :is() and :where() discard an invalid branch, keeping valid alternatives.
                    pos = start
                    skipInvalidBranch()
                }
            } while (take(','))
            if (nested) close(')')
            return alternatives
        } finally {
            depth--
        }
    }

    private fun chain(relative: Boolean): SelectorChain {
        val steps = ArrayList<SelectorStep>()
        var relation = if (relative) combinator() ?: Combinator.DESCENDANT else Combinator.DESCENDANT
        space()
        while (true) {
            if (steps.size == 128) fail("Selector exceeds 128 steps")
            steps.add(SelectorStep(relation, compound()))
            val separated = space()
            relation = combinator() ?: if (separated && current != null && current != ',' && current != ')') {
                Combinator.DESCENDANT
            } else break
            space()
        }
        return SelectorChain(steps)
    }

    private fun combinator(): Combinator? = when {
        take('>') -> Combinator.CHILD
        take('+') -> Combinator.ADJACENT
        take('~') -> Combinator.SIBLING
        else -> null
    }

    private fun compound(): List<SelectorTest> {
        val tests = ArrayList<SelectorTest>()
        val start = pos
        val anyNamespace = consume("*|")
        val noNamespace = !anyNamespace && take('|')
        if (noNamespace) tests.add(never)
        if (!take('*')) {
            if (startsName()) {
                val name = identifier()
                val lower = name.asciiLowercase()
                tests.add(SelectorTest { e, _ ->
                    e.tagName == if (e.namespace == Namespace.HTML) lower else name
                })
            } else if (anyNamespace || noNamespace) fail("Expected an element name")
        }
        while (true) {
            comments()
            when {
                take('#') -> {
                    val id = identifier()
                    tests.add(SelectorTest { e, c -> e.attributes["id"]?.equalValue(id, c.quirks) == true })
                }
                take('.') -> {
                    val name = identifier()
                    tests.add(SelectorTest { e, c -> e.attributes["class"]?.hasWord(name, c.quirks) == true })
                }
                take('[') -> tests.add(attribute())
                take(':') -> tests.add(pseudo())
                else -> break
            }
        }
        if (pos == start) fail("Expected a selector")
        return tests
    }

    private fun attribute(): SelectorTest {
        space()
        val anyNamespace = consume("*|")
        if (!anyNamespace) take('|')
        val name = identifier()
        space()
        if (current == null || take(']')) return AttributeTest(name, anyNamespace)
        val start = pos
        when (current) {
            '~', '|', '^', '$', '*' -> pos++
            else -> Unit
        }
        if (!take('=')) fail("Expected an attribute operator")
        val operator = css.substring(start, pos)
        space()
        val value = stringOrIdentifier()
        space()
        val insensitive = if (startsName()) {
            when (identifier().asciiLowercase()) {
                "i" -> true
                "s" -> false
                else -> fail("Expected i or s")
            }
        } else null
        space()
        close(']')
        return AttributeTest(name, anyNamespace, operator, value, insensitive)
    }

    private fun pseudo(): SelectorTest {
        val pseudoElement = take(':')
        val name = identifier().asciiLowercase()
        val function = take('(')
        if (pseudoElement || name in legacyPseudoElements) {
            if (name == "slotted" && function) group()
            else if (function || name !in legacyPseudoElements && name !in otherPseudoElements) {
                fail("Unsupported pseudo-element ::$name")
            }
            return never
        }
        if (function) return function(name)
        return when (name) {
            "scope" -> SelectorTest { e, c -> e === c.scope }
            "root" -> SelectorTest { e, _ -> e.parent is HtmlDocument }
            "empty" -> SelectorTest { e, _ -> e.childNodes.none { it is HtmlElement || it is HtmlText } }
            "first-child" -> SelectorTest { e, _ -> e.previousElementSibling == null }
            "last-child" -> SelectorTest { e, _ -> e.nextElementSibling == null }
            "only-child" -> SelectorTest { e, _ -> e.previousElementSibling == null && e.nextElementSibling == null }
            "first-of-type" -> PositionTest(0, 1, reverse = false, ofType = true)
            "last-of-type" -> PositionTest(0, 1, reverse = true, ofType = true)
            "only-of-type" -> {
                val first = PositionTest(0, 1, reverse = false, ofType = true)
                val last = PositionTest(0, 1, reverse = true, ofType = true)
                SelectorTest { e, c -> first.matches(e, c) && last.matches(e, c) }
            }
            "link", "any-link" -> SelectorTest { e, _ -> e.isLink() }
            "enabled" -> SelectorTest { e, _ -> e.disabledState() == false }
            "disabled" -> SelectorTest { e, _ -> e.disabledState() == true }
            "checked" -> SelectorTest { e, c -> e.checkedState(c) }
            "indeterminate" -> SelectorTest { e, c -> e.indeterminateState(c) }
            "default" -> SelectorTest { e, c -> e.defaultState(c) }
            "optional", "required" -> SelectorTest { e, _ ->
                e.requiredState() == (name == "required")
            }
            "visited", "target", "hover", "active", "focus", "focus-within", "focus-visible" -> never
            else -> fail("Unsupported pseudo-class :$name")
        }
    }

    private fun function(name: String): SelectorTest {
        return when (name) {
            "not", "is", "where" -> {
                val alternatives = group(forgiving = name != "not")
                SelectorTest { e, context -> alternatives.matches(e, context) != (name == "not") }
            }
            "has" -> {
                if (insideHas) fail("Nested :has()")
                insideHas = true
                val relative = try { group(relative = true) } finally { insideHas = false }
                SelectorTest { e, context -> relative.any { e in context.subjectsOf(it) } }
            }
            "lang" -> {
                val languages = ArrayList<String>()
                do {
                    space()
                    languages.add(stringOrIdentifier())
                    space()
                } while (take(','))
                close(')')
                SelectorTest { e, _ -> e.languageMatches(languages) }
            }
            "nth-child", "nth-last-child", "nth-of-type", "nth-last-of-type" -> position(name)
            else -> fail("Unsupported pseudo-class :$name()")
        }
    }

    private fun position(name: String): PositionTest {
        space()
        val a: Int
        val b: Int
        if (current?.asciiLowercase() == 'o' || current?.asciiLowercase() == 'e') {
            a = 2
            b = when (identifier().asciiLowercase()) {
                "odd" -> 1
                "even" -> 0
                else -> fail("Expected odd, even or an An+B expression")
            }
        } else {
            val sign = sign()
            val digits = number(sign)
            if (take('n') || take('N')) {
                a = digits ?: sign
                val afterN = pos
                space()
                if (current == '+' || current == '-') {
                    val direction = sign()
                    space()
                    b = number(direction) ?: fail("Expected a number")
                } else {
                    pos = afterN
                    b = 0
                }
            } else {
                a = 0
                b = digits ?: fail("Expected an An+B expression")
            }
        }
        val ofType = name.endsWith("of-type")
        val separated = space()
        val filter = if (separated && !ofType && startsName()) {
            if (identifier().asciiLowercase() != "of" || !space()) fail("Expected of followed by a selector")
            group()
        } else {
            close(')')
            null
        }
        return PositionTest(a, b, name.startsWith("nth-last"), ofType, filter)
    }

    private fun sign(): Int = if (take('-')) -1 else {
        take('+')
        1
    }

    private fun number(sign: Int): Int? {
        val start = pos
        while (current in '0'..'9') pos++
        if (pos == start) return null
        val raw = css.substring(start, pos)
        // All characters here are decimal digits. Clamp oversized An+B coefficients
        // as CSS integers instead of discarding the selector (or a forgiving branch).
        return if (sign < 0) "-$raw".toIntOrNull() ?: Int.MIN_VALUE else raw.toIntOrNull() ?: Int.MAX_VALUE
    }

    // CSS strings and identifiers share escapes, including up to six hex digits.
    private fun stringOrIdentifier(): String {
        val quote = current
        if (quote != '\'' && quote != '"') return identifier()
        pos++
        return buildString {
            while (pos < css.length && !take(quote)) {
                when (val c = css[pos++]) {
                    '\n', '\r', '\u000c' -> fail("Newline in CSS string")
                    '\\' -> if (!escapedNewline() && pos < css.length) escape()
                    '\u0000' -> append('\ufffd')
                    else -> append(c)
                }
            }
        }
    }

    private fun nameStart(c: Char?): Boolean =
        c != null && (c.isAlpha() || c == '_' || c.code >= 128 || c == '\u0000' || c == '\\')

    private fun startsName(): Boolean {
        if (current != '-') return nameStart(current)
        val second = css.getOrNull(pos + 1)
        return second == '-' || nameStart(second)
    }

    private fun identifier(): String {
        if (!startsName()) fail("Expected a CSS identifier")
        val start = pos
        var decoded: StringBuilder? = null
        while (pos < css.length) {
            val c = css[pos]
            when {
                c == '\\' || c == '\u0000' -> {
                    if (decoded == null) decoded = StringBuilder().append(css, start, pos)
                    pos++
                    if (c == '\u0000') decoded.append('\ufffd')
                    else {
                        if (escapedNewline()) fail("Invalid escape in identifier")
                        decoded.escape()
                    }
                }
                c.isAlphanumeric() || c == '-' || c == '_' || c.code >= 128 -> {
                    decoded?.append(c)
                    pos++
                }
                else -> break
            }
        }
        return decoded?.toString() ?: css.substring(start, pos)
    }

    private fun escapedNewline(): Boolean {
        if (take('\r')) {
            take('\n')
            return true
        }
        return take('\n') || take('\u000c')
    }

    private fun StringBuilder.escape() {
        val start = pos
        var value = 0
        while (pos < css.length && pos - start < 6) {
            val c = css[pos].asciiLowercase()
            val n = when (c) {
                in '0'..'9' -> c - '0'
                in 'a'..'f' -> c - 'a' + 10
                else -> break
            }
            value = value * 16 + n
            pos++
        }
        if (pos == start) {
            append(if (pos == css.length || css[pos] == '\u0000') '\ufffd' else css[pos])
            if (pos < css.length) pos++
            return
        }
        if (!escapedNewline() && current?.isSpace() == true) pos++
        when {
            value == 0 || value in 0xd800..0xdfff || value > 0x10ffff -> append('\ufffd')
            value <= 0xffff -> append(value.toChar())
            else -> {
                append((0xd800 + ((value - 0x10000) shr 10)).toChar())
                append((0xdc00 + (value and 0x3ff)).toChar())
            }
        }
    }

    private fun skipInvalidBranch() {
        var nesting = 0
        while (pos < css.length) {
            when {
                current == '"' || current == '\'' -> {
                    val quote = css[pos++]
                    while (pos < css.length && !take(quote)) {
                        if (take('\\') && pos == css.length) return
                        pos++
                    }
                }
                current == '\\' -> pos += minOf(2, css.length - pos)
                css.startsWith("/*", pos) -> comments()
                current == '(' || current == '[' -> {
                    nesting++
                    pos++
                }
                current == ')' || current == ']' -> {
                    if (nesting == 0 && current == ')') return
                    nesting = maxOf(0, nesting - 1)
                    pos++
                }
                current == ',' && nesting == 0 -> return
                else -> pos++
            }
        }
    }

    private fun comments() {
        while (consume("/*")) {
            val end = css.indexOf("*/", pos)
            pos = if (end < 0) css.length else end + 2
        }
    }

    private fun space(): Boolean {
        var separated = false
        while (true) {
            comments()
            if (current?.isSpace() != true) return separated
            separated = true
            pos++
        }
    }

    // CSS implicitly closes a block at end of input.
    private fun close(c: Char) {
        if (current != null && !take(c)) fail("Expected '$c'")
    }

    private fun consume(value: String): Boolean {
        if (!css.startsWith(value, pos)) return false
        pos += value.length
        return true
    }

    private fun take(c: Char): Boolean {
        if (current != c) return false
        pos++
        return true
    }

    private fun fail(message: String): Nothing = throw HtmlSelectorException(pos, message)

    private companion object {
        val never = SelectorTest { _, _ -> false }
        val legacyPseudoElements = setOf("before", "after", "first-line", "first-letter")
        val otherPseudoElements = setOf("marker", "selection", "placeholder", "backdrop", "file-selector-button")
    }
}
