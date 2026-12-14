package io.heapy.kotag

private val specialHtml = setOf(
    "address", "applet", "area", "article", "aside", "base", "basefont", "bgsound", "blockquote", "body",
    "br", "button", "caption", "center", "col", "colgroup", "dd", "details", "dir", "div", "dl", "dt",
    "embed", "fieldset", "figcaption", "figure", "footer", "form", "frame", "frameset", "h1", "h2", "h3",
    "h4", "h5", "h6", "head", "header", "hgroup", "hr", "html", "iframe", "img", "input", "keygen",
    "li", "link", "listing", "main", "marquee", "menu", "meta", "nav", "noembed", "noframes", "noscript",
    "object", "ol", "p", "param", "plaintext", "pre", "script", "search", "section", "select", "source",
    "style", "summary", "table", "tbody", "td", "template", "textarea", "tfoot", "th", "thead", "title",
    "tr", "track", "ul", "wbr", "xmp",
)

private val scopeBoundary = setOf(
    "applet", "caption", "html", "table", "td", "th", "marquee", "object", "select", "template",
)
private val implied = setOf("dd", "dt", "li", "optgroup", "option", "p", "rb", "rp", "rt", "rtc")
private val thoroughImplied = implied + setOf("caption", "colgroup", "tbody", "td", "tfoot", "th", "thead", "tr")
internal val tableBoundary = setOf("html", "table", "template")
internal val tableSections = setOf("tbody", "thead", "tfoot")
internal val cells = setOf("td", "th")
internal val headings = setOf("h1", "h2", "h3", "h4", "h5", "h6")

internal val HtmlElement.special: Boolean
    get() = when (namespace) {
        Namespace.HTML -> tagName in specialHtml
        Namespace.MATHML -> mathTextPoint || tagName == "annotation-xml"
        Namespace.SVG -> htmlIntegrationPoint
    }

internal enum class Scope { NORMAL, BUTTON, LIST, TABLE }

private fun HtmlElement.bounds(scope: Scope): Boolean = when {
    scope == Scope.TABLE -> htmlName in tableBoundary
    namespace != Namespace.HTML -> special
    scope == Scope.BUTTON && tagName == "button" -> true
    scope == Scope.LIST && (tagName == "ol" || tagName == "ul") -> true
    else -> tagName in scopeBoundary
}

/**
 * The open-element stack is separate from the tree. Reparenting a node does not pop it.
 * A short scan beats maintaining a hash table on shallow documents. Once the stack
 * grows, index names to avoid quadratic behavior on absent names in deeply nested input.
 */
internal class OpenElements(private val tracker: SourceTracker?) : AbstractList<HtmlElement>() {
    private val stack = ArrayList<HtmlElement>()
    private var counts: MutableMap<String, Int>? = null

    override val size: Int get() = stack.size
    override fun get(index: Int): HtmlElement = stack[index]
    override fun lastIndexOf(element: HtmlElement): Int = stack.lastIndexOf(element)
    val current: HtmlElement get() = stack.last()

    fun push(element: HtmlElement, index: Int = size) {
        stack.add(index, element)
        val indexByName = counts
        if (indexByName != null) {
            val name = element.htmlName ?: return
            indexByName[name] = (indexByName[name] ?: 0) + 1
        } else if (size > 24) {
            val map = HashMap<String, Int>()
            for (node in stack) {
                val name = node.htmlName ?: continue
                map[name] = (map[name] ?: 0) + 1
            }
            counts = map
        }
    }

    fun pop(index: Int = lastIndex): HtmlElement {
        val element = stack.removeAt(index)
        tracker?.closed(element)
        val counts = counts ?: return element
        val name = element.htmlName ?: return element
        val count = counts.getValue(name)
        if (count == 1) counts.remove(name) else counts[name] = count - 1
        return element
    }

    fun remove(element: HtmlElement) {
        val index = stack.lastIndexOf(element)
        if (index >= 0) pop(index)
    }

    fun popThrough(index: Int) {
        if (index >= 0) while (size > index) pop()
    }

    fun popThrough(name: String) {
        for (i in stack.indices.reversed()) {
            if (stack[i].isHtml(name)) return popThrough(i)
        }
    }

    fun clearTo(context: Set<String>) {
        while (size > 1 && current.htmlName !in context) pop()
    }

    fun has(name: String): Boolean {
        counts?.let { return name in it }
        for (i in stack.indices.reversed()) if (stack[i].isHtml(name)) return true
        return false
    }

    fun inScope(name: String, scope: Scope = Scope.NORMAL): Boolean {
        if (counts?.containsKey(name) == false) return false
        return findInScope(scope) { it.isHtml(name) } != null
    }

    inline fun findInScope(scope: Scope = Scope.NORMAL, matches: (HtmlElement) -> Boolean): HtmlElement? {
        for (i in indices.reversed()) {
            val node = get(i)
            if (matches(node)) return node
            if (node.bounds(scope)) break
        }
        return null
    }

    fun generateImpliedEnds(except: String? = null, thorough: Boolean = false) {
        val names = if (thorough) thoroughImplied else implied
        while (current.htmlName != except && current.htmlName in names) pop()
    }

    fun closeParagraph() {
        if (current.isHtml("p")) {
            pop()
        } else if (has("p") && inScope("p", Scope.BUTTON)) {
            generateImpliedEnds(except = "p")
            popThrough("p")
        }
    }
}
