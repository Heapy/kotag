package io.heapy.kotag.sanitizer

import io.heapy.kotag.HtmlElement
import io.heapy.kotag.HtmlFragment
import io.heapy.kotag.HtmlText
import io.heapy.kotag.Namespace

// Everything else that is not allowed is transparent (its children are filtered).
// Never interpret a template's separate content tree or promote foreign children.
private val discardContents = setOf(
    "script", "style", "template", "title", "noscript", "iframe", "noembed", "noframes",
    "object", "embed", "applet", "plaintext", "xmp", "textarea", "select", "datalist",
    "button", "audio", "video", "canvas", "svg", "math",
)
private val voidElements = setOf("br", "hr", "img", "input", "wbr")

/** Iterative even for thousands of unwrapped elements. Skip entire discarded subtrees. */
private fun HtmlFragment.walk(
    enter: (HtmlElement) -> Unit,
    text: (String) -> Unit = {},
    leave: (HtmlElement) -> Unit = {},
) {
    var node = firstChild ?: return
    while (true) {
        val current = node
        if (current is HtmlElement) {
            if (current.namespace == Namespace.HTML && current.tagName !in discardContents) {
                enter(current)
                val child = current.firstChild
                if (child != null) {
                    node = child
                    continue
                }
                leave(current)
            }
        } else if (current is HtmlText) {
            text(current.data)
        }
        // Comments, processing instructions and document types have no output.
        while (true) {
            val next = node.nextSibling
            if (next != null) {
                node = next
                break
            }
            val parent = node.parent as? HtmlElement ?: return
            leave(parent)
            node = parent
        }
    }
}

internal class FragmentWriter(private val rules: Rules) {
    private val out = LimitedBuffer("output", rules.maxOutputChars)
    private val ids = if (rules.hasIds) FragmentIds() else null
    private var afterPre = false

    fun write(root: HtmlFragment): String {
        if (ids != null) {
            root.walk(enter = { node ->
                val id = node.attributes["id"]
                if (id != null && "id" in rules.elements[node.tagName].orEmpty()) ids.register(node, id)
            })
        }
        root.walk(::startTag, ::text, ::endTag)
        return out.toString()
    }

    private fun endTag(element: HtmlElement) {
        val tag = element.tagName
        if (tag in rules.elements && tag !in voidElements) {
            afterPre = false
            out.append("</").append(tag).append('>')
        }
    }

    private fun text(data: String) {
        if (data.isEmpty()) return
        // Browsers consume one LF immediately after an opening pre, even when
        // filtering removed a comment or wrapper between the pre and its text.
        if (afterPre && data[0] == '\n') out.append('\n')
        afterPre = false
        out.encode(data)
    }

    private fun startTag(element: HtmlElement) {
        val tag = element.tagName
        val allowed = rules.elements[tag] ?: return
        val attributes = element.attributes
        if (tag == "input") {
            if (attributes["type"]?.equals("checkbox", ignoreCase = true) == true && "disabled" in attributes) {
                afterPre = false
                out.append("<input type=\"checkbox\" disabled=\"\"")
                if ("checked" in attributes) out.append(" checked=\"\"")
                out.append('>')
            }
            return
        }
        val url = when {
            tag == "a" && "href" in allowed -> attributes["href"]?.let { rules.urls.filter(it, image = false) }
            tag == "img" && "src" in allowed -> attributes["src"]?.let { rules.urls.filter(it, image = true) }
            else -> null
        }
        if (tag == "img" && url == null) {
            if ("alt" in allowed) attributes["alt"]?.let { text(it) }
            return
        }

        // The name has matched an exact entry in the policy. Attribute names always
        // come from configuration, never by iterating untrusted attribute names.
        out.append('<').append(tag)
        for (name in allowed) {
            val raw = attributes[name] ?: continue
            val value = when (name) {
                "href" -> url?.let { ids?.link(it) ?: it }
                "src" -> url
                "rel" -> raw.takeIf { url != null && it == "nofollow" }
                "id" -> ids?.id(element, raw)
                else -> filteredAttribute(tag, name, raw)
            } ?: continue
            out.append(' ').append(name).append("=\"")
            out.encode(value, attribute = true)
            out.append('"')
        }
        out.append('>')
        afterPre = tag == "pre"
    }
}
