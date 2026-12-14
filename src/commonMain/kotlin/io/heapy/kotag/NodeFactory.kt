package io.heapy.kotag

/** Thrown when parsing would construct more nodes than the caller allowed. */
public class HtmlNodeLimitException internal constructor(public val maxNodes: Int) :
    IllegalStateException("HTML node limit exceeded ($maxNodes)")

/** Counts allocations, including implicit tags, reconstructed formatting and option clones. */
internal class NodeFactory(private val maxNodes: Int) {
    private var created = 0

    init {
        require(maxNodes >= 0) { "maxNodes must be nonnegative" }
    }

    private inline fun <T : HtmlNode> create(block: () -> T): T {
        if (created == maxNodes) throw HtmlNodeLimitException(maxNodes)
        created++
        return block()
    }

    fun element(name: String, attributes: Map<String, String>, namespace: Namespace = Namespace.HTML): HtmlElement =
        create { HtmlElement(name, attributes, namespace) }

    fun copy(source: HtmlElement): HtmlElement = element(source.tagName, source.attributes, source.namespace)
        .also { it.rawNoscript = source.rawNoscript }

    fun text(data: String): HtmlText = create { HtmlText(data) }
    fun comment(data: String): HtmlComment = create { HtmlComment(data) }
    fun instruction(target: String, data: String): HtmlProcessingInstruction =
        create { HtmlProcessingInstruction(target, data) }

    fun doctype(token: Doctype): HtmlDocumentType =
        create { HtmlDocumentType(token.name.orEmpty(), token.publicId, token.systemId) }
}
