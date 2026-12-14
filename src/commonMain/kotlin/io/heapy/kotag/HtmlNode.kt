package io.heapy.kotag

/** A node in a parsed document, fragment or template content tree. */
public sealed class HtmlNode {
    public var parent: HtmlParent? = null
        internal set

    internal var siblingIndex: Int = 0

    /** Adjacent nodes, including text and comments. */
    public val previousSibling: HtmlNode? get() = parent?.childAt(siblingIndex - 1)
    public val nextSibling: HtmlNode? get() = parent?.childAt(siblingIndex + 1)

    /** Text and character data, without whitespace normalization or layout. */
    public abstract val textContent: String

    /** Serialize this node, including its own tags if it is an element. */
    public fun outerHtml(): String = serialize(this, includeSelf = true)

    /** Write directly to an appendable, without creating a whole intermediate output string. */
    public fun writeOuterHtmlTo(output: Appendable): Unit = output.writeHtml(this, includeSelf = true)
}

/** A node with ordered children. All tree mutation is internal to the parser. */
public sealed class HtmlParent : HtmlNode() {
    // Most elements are empty or have a single text child. Allocate a list only when
    // there is a second child. The read-only view never exposes the backing ArrayList.
    private var single: HtmlNode? = null
    private var many: ChildList? = null

    private class ChildList : AbstractList<HtmlNode>() {
        val data = ArrayList<HtmlNode>(4)
        override val size: Int get() = data.size
        override fun get(index: Int): HtmlNode = data[index]
    }

    public val childNodes: List<HtmlNode> get() = many ?: single?.let { listOf(it) } ?: emptyList()
    public val firstChild: HtmlNode? get() = single ?: many?.data?.firstOrNull()
    public val lastChild: HtmlNode? get() = single ?: many?.data?.lastOrNull()
    internal val childCount: Int get() = many?.size ?: if (single == null) 0 else 1
    internal fun childAt(index: Int): HtmlNode? =
        many?.data?.getOrNull(index) ?: if (index == 0) single else null

    /** Direct element children, excluding text, comments and other nodes. */
    public val children: List<HtmlElement> get() = childNodes.filterIsInstance<HtmlElement>()

    /** Depth-first document order. Template contents have their own fragment root. */
    public fun descendants(): Sequence<HtmlNode> = generateSequence(firstChild) { it.nextWithin(this) }

    /** The first matching descendant in document order, or null. */
    public fun querySelector(css: String): HtmlElement? = querySelector(HtmlSelector.compile(css))
    public fun querySelector(selector: HtmlSelector): HtmlElement? = selector.first(this)

    /** Matching descendants in document order. An element matching several alternatives appears once. */
    public fun querySelectorAll(css: String): List<HtmlElement> = querySelectorAll(HtmlSelector.compile(css))
    public fun querySelectorAll(selector: HtmlSelector): List<HtmlElement> = selector.all(this)

    /** Lazy query for consumers that need only some matches. */
    public fun select(css: String): Sequence<HtmlElement> = select(HtmlSelector.compile(css))
    public fun select(selector: HtmlSelector): Sequence<HtmlElement> = selector.sequenceIn(this)

    /** The first descendant with the given case-sensitive ID. An empty id attribute sets no ID. */
    public fun getElementById(id: String): HtmlElement? {
        if (id.isEmpty()) return null
        forEachDescendant { if (it is HtmlElement && it.attributes["id"] == id) return it }
        return null
    }

    /** HTML tag names are ASCII case-insensitive. SVG and MathML names are exact. */
    public fun getElementsByTagName(name: String): List<HtmlElement> {
        val lower = name.asciiLowercase()
        val result = ArrayList<HtmlElement>()
        forEachDescendant { node ->
            if (node is HtmlElement && (name == "*" || node.tagName == if (node.namespace == Namespace.HTML) lower else name)) {
                result.add(node)
            }
        }
        return result
    }

    /** Concatenation of descendant text, including script/style data and excluding comments. */
    final override val textContent: String
        get() {
            if (many == null) {
                val child = single ?: return ""
                if (child is HtmlText) return child.data
            }
            return buildString {
                forEachDescendant { if (it is HtmlText) append(it.data) }
            }
        }

    /** Serialize just the contents. On a template this serializes its content fragment. */
    public fun innerHtml(): String = serialize(this, includeSelf = false)

    /** Write just the contents, including template contents, to a caller-owned output. */
    public fun writeInnerHtmlTo(output: Appendable): Unit = output.writeHtml(this, includeSelf = false)

    internal fun insert(node: HtmlNode, before: HtmlNode? = null) {
        node.parent?.remove(node)
        node.parent = this
        val only = single
        var siblings = many
        if (siblings == null) {
            if (only == null) {
                single = node
                node.siblingIndex = 0
                return
            }
            siblings = ChildList()
            siblings.data.add(only)
            single = null
            many = siblings
        }
        val list = siblings.data
        if (before == null) {
            node.siblingIndex = list.size
            list.add(node)
        } else {
            val index = before.siblingIndex
            list.add(index, node)
            for (i in index until list.size) list[i].siblingIndex = i
        }
    }

    internal fun remove(node: HtmlNode) {
        val list = many?.data
        if (list == null) {
            single = null
        } else {
            val index = node.siblingIndex
            list.removeAt(index)
            for (i in index until list.size) list[i].siblingIndex = i
        }
        node.parent = null
        node.siblingIndex = 0
    }

    internal fun clearChildren() {
        for (child in childNodes) {
            child.parent = null
            child.siblingIndex = 0
        }
        many = null
        single = null
    }

    internal fun insertText(data: String, before: HtmlNode?, factory: NodeFactory) {
        if (data.isEmpty()) return
        val previous = if (before == null) lastChild else before.previousSibling
        if (previous is HtmlText) previous.append(data) else insert(factory.text(data), before)
    }

    internal fun moveChildrenTo(target: HtmlParent) {
        check(target.firstChild == null)
        target.single = single
        target.many = many
        single?.parent = target
        many?.data?.let { for (child in it) child.parent = target }
        single = null
        many = null
    }
}

// Sibling positions are maintained when the parser reparents nodes. No recursion or
// stack of per-level iterators is required even for very deep documents.
internal fun HtmlNode.nextWithin(root: HtmlParent): HtmlNode? {
    if (this is HtmlParent) firstChild?.let { return it }
    var cursor = this
    while (cursor !== root) {
        cursor.nextSibling?.let { return it }
        cursor = cursor.parent ?: return null
    }
    return null
}

internal inline fun HtmlParent.forEachDescendant(action: (HtmlNode) -> Unit) {
    var node = firstChild
    while (node != null) {
        action(node)
        node = node.nextWithin(this)
    }
}

/** Document rendering mode selected by the doctype. It also affects table parsing. */
public enum class DocumentMode { NO_QUIRKS, LIMITED_QUIRKS, QUIRKS }

public class HtmlDocument internal constructor() : HtmlParent() {
    public var mode: DocumentMode = DocumentMode.NO_QUIRKS
        internal set
    public val doctype: HtmlDocumentType? get() = childNodes.firstOrNull { it is HtmlDocumentType } as? HtmlDocumentType
    public val documentElement: HtmlElement get() = childNodes.first { it is HtmlElement } as HtmlElement
    public val head: HtmlElement get() = documentElement.childNodes.first { it is HtmlElement && it.isHtml("head") } as HtmlElement

    /** A frameset document has a frameset in place of the usual body. */
    public val body: HtmlElement
        get() = documentElement.childNodes.first { it is HtmlElement && (it.isHtml("body") || it.isHtml("frameset")) } as HtmlElement
}

public class HtmlFragment internal constructor() : HtmlParent()

public enum class Namespace(public val uri: String) {
    HTML("http://www.w3.org/1999/xhtml"),
    SVG("http://www.w3.org/2000/svg"),
    MATHML("http://www.w3.org/1998/Math/MathML"),
}

public class HtmlElement internal constructor(
    public val tagName: String,
    attributes: Map<String, String> = emptyMap(),
    public val namespace: Namespace = Namespace.HTML,
) : HtmlParent() {
    /** Qualified attribute names in source order. The first duplicate wins. */
    public var attributes: Map<String, String> = attributes
        internal set

    /** HTML template nodes store their contents here, separately from [childNodes]. */
    public val content: HtmlFragment? = if (isHtml("template")) HtmlFragment() else null

    /** A present boolean attribute has the empty string as its value. Missing attributes return null. */
    public operator fun get(attribute: String): String? =
        attributes[if (namespace == Namespace.HTML) attribute.asciiLowercase() else attribute]

    public val previousElementSibling: HtmlElement?
        get() {
            var node = previousSibling
            while (node != null && node !is HtmlElement) node = node.previousSibling
            return node
        }

    public val nextElementSibling: HtmlElement?
        get() {
            var node = nextSibling
            while (node != null && node !is HtmlElement) node = node.nextSibling
            return node
        }

    /** Test this element, using it as the :scope anchor. */
    public fun matches(css: String): Boolean = matches(HtmlSelector.compile(css))
    public fun matches(selector: HtmlSelector): Boolean = selector.matches(this)

    /** The first matching element, starting here and walking up the ancestors. */
    public fun closest(css: String): HtmlElement? = closest(HtmlSelector.compile(css))
    public fun closest(selector: HtmlSelector): HtmlElement? = selector.closest(this)

    internal var rawNoscript = false
    internal fun isHtml(name: String): Boolean = namespace == Namespace.HTML && tagName == name
    internal val htmlName: String? get() = if (namespace == Namespace.HTML) tagName else null
}

public class HtmlText internal constructor(data: String) : HtmlNode() {
    private var value: CharSequence = data
    public val data: String get() = value.toString()
    override val textContent: String get() = data

    internal fun append(text: String) {
        val builder = value as? StringBuilder ?: StringBuilder(value).also { value = it }
        builder.append(text)
    }
}

public class HtmlComment internal constructor(public val data: String) : HtmlNode() {
    override val textContent: String get() = data
}

public class HtmlProcessingInstruction internal constructor(
    public val target: String,
    public val data: String,
) : HtmlNode() {
    override val textContent: String get() = data
}

public class HtmlDocumentType internal constructor(
    public val name: String,
    public val publicId: String?,
    public val systemId: String?,
) : HtmlNode() {
    override val textContent: String get() = ""
}
