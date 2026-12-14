package io.heapy.kotag

internal val voidElements = setOf(
    "area", "base", "basefont", "bgsound", "br", "col", "embed", "frame", "hr", "img",
    "input", "keygen", "link", "meta", "param", "source", "track", "wbr",
)

internal val rawTextElements = setOf("style", "xmp", "iframe", "noembed", "noframes")

internal fun Appendable.escape(data: String, attribute: Boolean = false, preserveCr: Boolean = false) {
    var start = 0
    for (i in data.indices) {
        val replacement = when (data[i]) {
            '&' -> "&amp;"
            '\r' if preserveCr -> "&#13;"
            '\u00a0' -> "&nbsp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '"' if attribute -> "&quot;"
            else -> continue
        }
        if (start < i) append(data, start, i)
        append(replacement)
        start = i + 1
    }
    if (start < data.length) append(data, start, data.length)
}

private fun Appendable.startTag(element: HtmlElement) {
    append('<').append(element.tagName)
    element.attributes.forEachAttribute { name, value ->
        append(' ').append(name).append("=\"")
        escape(value, attribute = true)
        append('"')
    }
    append('>')
}

internal fun serialize(root: HtmlNode, includeSelf: Boolean): String =
    buildString { writeHtml(root, includeSelf) }

// Follow parent and sibling links. Only template content crosses a fragment boundary
// whose parent cannot be reached from inside the fragment itself.
internal fun Appendable.writeHtml(root: HtmlNode, includeSelf: Boolean) {
    val boundary = if (!includeSelf && root is HtmlElement) root.content ?: root else root
    var node = if (includeSelf) root else (boundary as HtmlParent).firstChild ?: return
    val templates = ArrayDeque<HtmlElement>()
    while (true) {
        when (val item = node) {
            is HtmlElement -> {
                startTag(item)
                if (item.htmlName !in voidElements) {
                    val child = (item.content ?: item).firstChild
                    if (child != null) {
                        if (item.content != null) templates.addLast(item)
                        node = child
                        continue
                    }
                }
            }
            is HtmlParent -> {
                node = item.firstChild ?: return
                continue
            }
            is HtmlText -> {
                val element = item.parent as? HtmlElement
                val name = element?.htmlName
                if (name in rawTextElements || name == "script" || name == "plaintext" || element?.rawNoscript == true) {
                    append(item.data)
                } else {
                    escape(item.data)
                }
            }
            is HtmlComment -> append("<!--").append(item.data).append("-->")
            is HtmlProcessingInstruction -> append("<?").append(item.target).append(' ').append(item.data).append("?>")
            is HtmlDocumentType -> append("<!DOCTYPE ").append(item.name).append('>')
        }
        while (true) {
            if (node is HtmlElement && node.htmlName !in voidElements) append("</").append(node.tagName).append('>')
            if (node === boundary) return
            val next = node.nextSibling
            if (next != null) {
                node = next
                break
            }
            val parent = node.parent ?: return
            if (!includeSelf && parent === boundary) return
            node = if (parent is HtmlFragment && parent !== boundary) templates.removeLast() else parent
        }
    }
}
