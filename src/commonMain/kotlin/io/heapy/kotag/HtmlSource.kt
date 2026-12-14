package io.heapy.kotag

/** Zero-based UTF-16 offsets into the original string, before newline normalization. */
public data class HtmlSourceRange(public val start: Int, public val endExclusive: Int) {
    public operator fun contains(offset: Int): Boolean = offset >= start && offset < endExclusive
    public fun textIn(source: String): String = source.substring(start, endExclusive)
}

/** A zero-based UTF-16 offset and one-based line and UTF-16 column. */
public data class HtmlSourcePosition(public val offset: Int, public val line: Int, public val column: Int)

/** A recoverable tokenizer error using the HTML Standard's error code. */
public data class HtmlParseError(public val code: String, public val position: HtmlSourcePosition)

/**
 * The input span of an emitted token, including delimiters. Attribute ranges cover
 * the first occurrence of each name, including any value and surrounding quotes.
 */
public class HtmlSourceToken internal constructor(
    public val token: HtmlToken,
    public val range: HtmlSourceRange,
    public val attributeRanges: Map<String, HtmlSourceRange>,
)

/** Opt-in parsing result for source-aware tools. Normal parsing keeps none of this metadata. */
public class HtmlParseResult<out T : HtmlParent> internal constructor(
    public val root: T,
    private val tracker: SourceTracker,
) {
    public val source: String get() = tracker.input
    public val tokens: List<HtmlSourceToken> = tracker.tokens.readOnlyView()
    public val errors: List<HtmlParseError> = tracker.errors.readOnlyView()
    public val errorsTruncated: Boolean get() = tracker.truncated

    /** Implicit elements and copies made during tree recovery have no explicit start tag. */
    public fun startTagOf(element: HtmlElement): HtmlSourceToken? = tracker.starts[element]

    /** Null for implied closes, void elements and elements left open at end of input. */
    public fun endTagOf(element: HtmlElement): HtmlSourceToken? = tracker.ends[element]

    public fun positionAt(offset: Int): HtmlSourcePosition = tracker.position(offset)

    /**
     * Prepare an edit for an existing attribute. Preserve the spelling of its name,
     * double-quote and escape the new decoded value. Throws for implied tags or a
     * missing attribute. Only the first occurrence of a duplicate is changed.
     */
    public fun attributeEdit(element: HtmlElement, name: String, value: String): HtmlSourceEdit {
        val range = requireNotNull(startTagOf(element)?.attributeRanges?.get(name.asciiLowercase())) {
            "No explicit attribute '$name' on the element's original start tag"
        }
        return range.withAttributeValue(source, value)
    }

    /** Apply non-overlapping edits to the original input. The parsed tree remains unchanged. */
    public fun rewrite(edits: Iterable<HtmlSourceEdit>): String = buildString {
        writeEditedTo(this, edits)
    }

    /** Validate all ranges before writing to a caller-owned output, in original source order. */
    public fun writeEditedTo(output: Appendable, edits: Iterable<HtmlSourceEdit>): Unit =
        output.applyEdits(source, edits)

    /** Ignored syntax that produced no token and the end of the input return null. */
    public fun tokenAt(offset: Int): HtmlSourceToken? {
        var low = 0
        var high = tokens.size
        while (low < high) {
            val mid = (low + high) ushr 1
            val item = tokens[mid]
            when {
                offset < item.range.start -> high = mid
                offset >= item.range.endExclusive -> low = mid + 1
                else -> return item
            }
        }
        return null
    }
}

private fun <T> List<T>.readOnlyView(): List<T> = object : AbstractList<T>() {
    override val size: Int get() = this@readOnlyView.size
    override fun get(index: Int): T = this@readOnlyView[index]
}

internal fun isNonCharacter(code: Int): Boolean =
    code in 0xfdd0..0xfdef || (code and 0xffff) >= 0xfffe

internal fun isControl(code: Int): Boolean =
    code in 1..8 || code == 11 || code in 14..31 || code in 127..159

// Normalize a bounded range directly from the source. Never scan past its end
// into the next token, even when a caller stops after the first event.
internal fun String.normalized(from: Int = 0, end: Int = length): String {
    var cr = nextCr(from, end)
    if (cr < 0) return if (from == 0 && end == length) this else substring(from, end)
    val input = this
    return buildString(end - from) {
        var start = from
        do {
            append(input, start, cr).append('\n')
            start = cr + 1
            if (start < end && input[start] == '\n') start++
            cr = input.nextCr(start, end)
        } while (cr >= 0)
        append(input, start, end)
    }
}

private fun String.nextCr(start: Int, end: Int): Int {
    if (end == length) return indexOf('\r', start)
    for (i in start until end) if (this[i] == '\r') return i
    return -1
}

/** Translate tokenizer positions back to the original input without a per-character map. */
internal class SourceTracker(val input: String, private val maxErrors: Int) {
    private val lineStarts = arrayListOf(0)
    private val crlfEnds = ArrayList<Int>()
    private var scanned = 0

    val tokens = ArrayList<HtmlSourceToken>()
    val errors = ArrayList<HtmlParseError>()
    val starts = HashMap<HtmlElement, HtmlSourceToken>()
    val ends = HashMap<HtmlElement, HtmlSourceToken>()
    var truncated = false
        private set

    private var attributes: MutableMap<String, HtmlSourceRange>? = null
    private var active: Token? = null
    private var current: HtmlSourceToken? = null

    init {
        require(maxErrors >= 0) { "maxErrors must be nonnegative" }
        var i = 0
        while (i < input.length) {
            when (input[i]) {
                '\r' -> {
                    if (input.getOrNull(i + 1) == '\n') {
                        i++
                        crlfEnds.add(i - crlfEnds.size)
                    }
                    lineStarts.add(i + 1)
                }
                '\n' -> lineStarts.add(i + 1)
            }
            i++
        }
    }

    private fun List<Int>.through(value: Int): Int {
        val i = binarySearch(value)
        return if (i < 0) -i - 1 else i + 1
    }

    private fun original(index: Int): Int = index + crlfEnds.through(index)

    fun position(offset: Int): HtmlSourcePosition {
        require(offset in 0..input.length) { "Offset outside input" }
        val line = lineStarts.through(offset)
        val start = lineStarts[line - 1]
        return HtmlSourcePosition(offset, line, offset - start + 1)
    }

    fun attribute(key: String, start: Int, end: Int) {
        val ranges = attributes ?: linkedMapOf<String, HtmlSourceRange>().also { attributes = it }
        if (key !in ranges) ranges[key] = HtmlSourceRange(original(start), original(end))
    }

    fun emitted(token: Token, start: Int, end: Int) {
        active = token
        if (token == Eof) {
            current = null
            checkInput(input.length)
        } else {
            val item = HtmlSourceToken(
                token.snapshot(), HtmlSourceRange(original(start), original(end)),
                attributes?.let { buildMap { putAll(it) } } ?: emptyMap(),
            )
            current = item
            tokens.add(item)
        }
        attributes = null
    }

    fun inserted(tag: StartTag, element: HtmlElement) {
        if (active === tag) starts[element] = checkNotNull(current)
    }

    fun closed(element: HtmlElement) {
        val tag = active as? EndTag ?: return
        if (element.tagName.asciiLowercase() == tag.name && element !in ends) {
            ends[element] = checkNotNull(current)
        }
    }

    fun characters(text: String, start: Int, end: Int, offset: Int, unquoted: Boolean) {
        if (truncated) return
        for (i in start until end) {
            when (text[i]) {
                '\u0000' -> error("unexpected-null-character", offset + i)
                '"', '\'', '<', '=', '\u0060' -> if (unquoted) {
                    error("unexpected-character-in-unquoted-attribute-value", offset + i)
                }
            }
        }
    }

    fun error(code: String, index: Int) {
        if (truncated) return
        val offset = original(index)
        checkInput(offset)
        record(code, offset)
    }

    private fun record(code: String, offset: Int) {
        if (errors.size == maxErrors) truncated = true
        else errors.add(HtmlParseError(code, position(offset)))
    }

    // Merge input-stream errors with tokenizer errors at the point of consumption.
    private fun checkInput(through: Int) {
        while (!truncated && scanned <= through && scanned < input.length) {
            val offset = scanned
            val first = input[scanned++]
            val code = if (first.isHighSurrogate() && input.getOrNull(scanned)?.isLowSurrogate() == true) {
                0x10000 + (first.code - 0xd800) * 1024 + input[scanned++].code - 0xdc00
            } else first.code
            when {
                code in 0xd800..0xdfff -> record("surrogate-in-input-stream", offset)
                isNonCharacter(code) -> record("noncharacter-in-input-stream", offset)
                isControl(code) -> record("control-character-in-input-stream", offset)
            }
        }
    }
}
