package io.heapy.kotag

private fun String.regionEquals(start: Int, expected: String, ignoreCase: Boolean): Boolean {
    if (start < 0 || expected.length > length - start) return false
    if (!ignoreCase) return regionMatches(start, expected, 0, expected.length)
    for (i in expected.indices) if (this[start + i].asciiLowercase() != expected[i].asciiLowercase()) return false
    return true
}

internal fun String.equalValue(expected: String, ignoreCase: Boolean): Boolean =
    if (ignoreCase) length == expected.length && regionEquals(0, expected, true) else this == expected

internal fun String.hasWord(expected: String, ignoreCase: Boolean): Boolean {
    if (expected.isEmpty()) return false
    var i = 0
    while (i < length) {
        while (i < length && this[i].isSpace()) i++
        val start = i
        while (i < length && !this[i].isSpace()) i++
        if (i - start == expected.length && regionEquals(start, expected, ignoreCase)) return true
    }
    return false
}

// HTML Standard §4.16.2. These value comparisons use ASCII folding unless overridden by s.
private val insensitiveAttributes = setOf(
    "accept", "accept-charset", "align", "alink", "axis", "bgcolor", "charset", "checked", "clear",
    "codetype", "color", "compact", "declare", "defer", "dir", "direction", "disabled", "enctype",
    "face", "frame", "hreflang", "http-equiv", "lang", "language", "link", "media", "method", "multiple",
    "nohref", "noresize", "noshade", "nowrap", "readonly", "rel", "rev", "rules", "scope", "scrolling",
    "selected", "shape", "target", "text", "type", "valign", "valuetype", "vlink",
)

internal class AttributeTest(
    private val name: String,
    private val anyNamespace: Boolean,
    private val operator: String = "",
    private val value: String = "",
    private val insensitive: Boolean? = null,
) : SelectorTest {
    private val lower = name.asciiLowercase()
    private val defaultInsensitive = lower in insensitiveAttributes

    override fun matches(element: HtmlElement, context: QueryContext): Boolean {
        val html = element.namespace == Namespace.HTML
        val key = if (html) lower else name
        val data = element.attributes[key]
        if (data != null && (html || element.attributeNamespace(key) == null) &&
            compare(data, insensitive ?: (html && defaultInsensitive))
        ) return true
        if (!html && anyNamespace) {
            element.attributes.forEachAttribute { qualified, actual ->
                if (element.attributeNamespace(qualified) != null && qualified.substringAfter(':') == name &&
                    compare(actual, insensitive == true)
                ) return true
            }
        }
        return false
    }

    private fun compare(data: String, ignoreCase: Boolean): Boolean = when (operator) {
        "" -> true
        "=" -> data.equalValue(value, ignoreCase)
        "~=" -> data.hasWord(value, ignoreCase)
        "|=" -> (data.length == value.length || data.getOrNull(value.length) == '-') &&
            data.regionEquals(0, value, ignoreCase)
        "^=" -> value.isNotEmpty() && data.regionEquals(0, value, ignoreCase)
        "$=" -> value.isNotEmpty() && data.regionEquals(data.length - value.length, value, ignoreCase)
        "*=" -> value.isNotEmpty() && if (ignoreCase) {
            (0..data.length - value.length).any { data.regionEquals(it, value, true) }
        } else value in data
        else -> false
    }
}

internal class PositionTest(
    private val a: Int,
    private val b: Int,
    private val reverse: Boolean,
    private val ofType: Boolean,
    private val filter: List<SelectorChain>? = null,
) : SelectorTest {
    override fun matches(element: HtmlElement, context: QueryContext): Boolean {
        val parent = element.parent ?: return false
        // Cache filtered ranks even on short lists. Evaluating a nested "of" filter
        // separately for each preceding sibling repeats work at every nesting level.
        val position = if (filter != null || parent.childCount > 16) {
            context.positions(this, parent)[element.siblingIndex]
        } else {
            var count = 1
            var sibling = if (reverse) element.nextElementSibling else element.previousElementSibling
            while (sibling != null) {
                if (!ofType || (sibling.namespace == element.namespace && sibling.tagName == element.tagName)) count++
                sibling = if (reverse) sibling.nextElementSibling else sibling.previousElementSibling
            }
            count
        }
        if (position == 0) return false
        if (a == 0) return position == b
        val delta = position.toLong() - b
        return delta % a == 0L && delta / a >= 0
    }

    // One pass for all sibling ranks on wide parents. Never count text or comment nodes.
    fun ranks(parent: HtmlParent, context: QueryContext): IntArray {
        val ranks = IntArray(parent.childCount)
        val byType = if (ofType) HashMap<Pair<Namespace, String>, Int>() else null
        var position = 0
        for (i in ranks.indices) {
            val index = if (reverse) ranks.lastIndex - i else i
            val node = parent.childAt(index) as? HtmlElement ?: continue
            if (filter != null && !filter.matches(node, context)) continue
            if (byType == null) {
                ranks[index] = ++position
            } else {
                val key = node.namespace to node.tagName
                val rank = (byType[key] ?: 0) + 1
                byType[key] = rank
                ranks[index] = rank
            }
        }
        return ranks
    }
}

internal fun HtmlElement.languageMatches(languages: List<String>): Boolean {
    var node: HtmlElement? = this
    while (node != null) {
        val language = if (node.namespace == Namespace.HTML) node["lang"] else node["xml:lang"] ?: node["lang"]
        if (language != null) {
            return languages.any {
                if (it == "*") language.isNotEmpty()
                else (language.length == it.length || language.getOrNull(it.length) == '-') &&
                    language.regionEquals(0, it, true)
            }
        }
        node = node.parent as? HtmlElement
    }
    return "" in languages
}

internal fun HtmlElement.isLink(): Boolean = when (namespace) {
    Namespace.HTML -> (tagName == "a" || tagName == "area") && "href" in attributes
    Namespace.SVG -> tagName == "a" && ("href" in attributes || "xlink:href" in attributes)
    Namespace.MATHML -> false
}

internal fun HtmlElement.disabledState(): Boolean? {
    when (htmlName) {
        "option", "optgroup" -> {
            if ("disabled" in attributes) return true
            var node = parent as? HtmlElement
            while (node != null) {
                if (node.isHtml("optgroup") && "disabled" in node.attributes) return true
                if (node.isHtml("select")) return node.disabledState()
                node = node.parent as? HtmlElement
            }
            return false
        }
        "button", "input", "select", "textarea", "fieldset" -> if ("disabled" in attributes) return true
        else -> return null
    }
    var child: HtmlElement = this
    while (true) {
        val field = child.parent as? HtmlElement ?: return false
        if (field.isHtml("fieldset") && "disabled" in field.attributes) {
            // The first legend and its descendants escape the enclosing disabled fieldset.
            if (!child.isHtml("legend") || field.childNodes.firstOrNull { it is HtmlElement && it.isHtml("legend") } !== child) {
                return true
            }
        }
        child = field
    }
}
