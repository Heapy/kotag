package io.heapy.kotag

internal val svgTags = listOf(
    "altGlyph", "altGlyphDef", "altGlyphItem", "animateColor", "animateMotion", "animateTransform", "clipPath",
    "feBlend", "feColorMatrix", "feComponentTransfer", "feComposite", "feConvolveMatrix", "feDiffuseLighting",
    "feDisplacementMap", "feDistantLight", "feDropShadow", "feFlood", "feFuncA", "feFuncB", "feFuncG",
    "feFuncR", "feGaussianBlur", "feImage", "feMerge", "feMergeNode", "feMorphology", "feOffset",
    "fePointLight", "feSpecularLighting", "feSpotLight", "feTile", "feTurbulence", "foreignObject",
    "glyphRef", "linearGradient", "radialGradient", "textPath",
).associateBy { it.asciiLowercase() }

private val svgAttributes = listOf(
    "attributeName", "attributeType", "baseFrequency", "baseProfile", "calcMode", "clipPathUnits",
    "diffuseConstant", "edgeMode", "filterUnits", "glyphRef", "gradientTransform", "gradientUnits",
    "kernelMatrix", "kernelUnitLength", "keyPoints", "keySplines", "keyTimes", "lengthAdjust",
    "limitingConeAngle", "markerHeight", "markerUnits", "markerWidth", "maskContentUnits", "maskUnits",
    "numOctaves", "pathLength", "patternContentUnits", "patternTransform", "patternUnits", "pointsAtX",
    "pointsAtY", "pointsAtZ", "preserveAlpha", "preserveAspectRatio", "primitiveUnits", "refX", "refY",
    "repeatCount", "repeatDur", "requiredExtensions", "requiredFeatures", "specularConstant",
    "specularExponent", "spreadMethod", "startOffset", "stdDeviation", "stitchTiles", "surfaceScale",
    "systemLanguage", "tableValues", "targetX", "targetY", "textLength", "viewBox", "viewTarget",
    "xChannelSelector", "yChannelSelector", "zoomAndPan",
).associateBy { it.asciiLowercase() }

private val breakOutTags = setOf(
    "b", "big", "blockquote", "body", "br", "center", "code", "dd", "div", "dl", "dt", "em", "embed",
    "h1", "h2", "h3", "h4", "h5", "h6", "head", "hr", "i", "img", "li", "listing", "menu", "meta",
    "nobr", "ol", "p", "pre", "ruby", "s", "small", "span", "strong", "strike", "sub", "sup",
    "table", "tt", "u", "ul", "var",
)

internal val HtmlElement.mathTextPoint: Boolean
    get() = namespace == Namespace.MATHML && when (tagName) {
        "mi", "mo", "mn", "ms", "mtext" -> true
        else -> false
    }

internal val HtmlElement.htmlIntegrationPoint: Boolean
    get() = when (namespace) {
        Namespace.HTML -> false
        Namespace.SVG -> tagName == "foreignObject" || tagName == "title" || tagName == "desc"
        Namespace.MATHML -> tagName == "annotation-xml" && when (attributes["encoding"]?.asciiLowercase()) {
            "text/html", "application/xhtml+xml" -> true
            else -> false
        }
    }

internal fun HtmlElement.useForeignRules(token: Token): Boolean {
    if (namespace == Namespace.HTML || token == Eof) return false
    if (token is StartTag || token is Characters) {
        if (htmlIntegrationPoint) return false
        if (mathTextPoint) return token.startName == "mglyph" || token.startName == "malignmark"
        if (namespace == Namespace.MATHML && tagName == "annotation-xml" && token.startName == "svg") return false
    }
    return true
}

private fun String.foreignName(namespace: Namespace): String = when {
    namespace == Namespace.SVG -> svgAttributes[this] ?: this
    this == "definitionurl" -> "definitionURL"
    else -> this
}

// Most foreign attributes keep their original names. Share the tokenizer's immutable
// map in that case, and leave the original intact for callers retaining source tokens.
private fun Map<String, String>.adjusted(namespace: Namespace): Map<String, String> {
    if (isEmpty()) return this
    forEachAttribute { name, _ ->
        if (name.foreignName(namespace) != name) {
            var result: Attributes? = null
            forEachAttribute { key, value ->
                val adjusted = key.foreignName(namespace)
                val attributes = result
                if (attributes == null) result = Attributes(adjusted, value)
                else attributes.add(adjusted, value)
            }
            return checkNotNull(result)
        }
    }
    return this
}

internal fun TreeBuilder.insertForeign(tag: StartTag, namespace: Namespace) {
    val name = if (namespace == Namespace.SVG) svgTags[tag.name] ?: tag.name else tag.name
    val element = factory.element(name, tag.attributes.adjusted(namespace), namespace)
    tracker?.inserted(tag, element)
    place(element)
    if (!tag.selfClosing) open.push(element)
}

internal fun Token.exitsForeignContent(): Boolean =
    startName in breakOutTags || endName == "br" || endName == "p" ||
        (this is StartTag && name == "font" &&
            ("color" in attributes || "face" in attributes || "size" in attributes))

internal fun TreeBuilder.foreign(token: Token, namespace: Namespace) {
    when {
        token is Characters -> {
            insertText(token.data.replaceNulls())
            if (framesetOk && token.data.any { !it.isSpace() && it != '\u0000' }) framesetOk = false
        }
        token.exitsForeignContent() -> {
            while (current.namespace != Namespace.HTML && !current.mathTextPoint && !current.htmlIntegrationPoint) {
                open.pop()
            }
            html(token)
        }
        token is StartTag -> insertForeign(token, namespace)
        token is EndTag -> {
            for (i in open.lastIndex downTo 1) {
                val node = open[i]
                if (node.isHtml("template")) {
                    if (token.name == "template") inHead(token)
                    return
                }
                if (node.namespace == Namespace.HTML) return html(token)
                if (node.tagName.asciiLowercase() == token.name) {
                    open.popThrough(i)
                    return
                }
            }
            // If we walked up from a foreign child to the synthetic HTML root,
            // an unmatched end tag still runs the HTML rules (e.g. active formatting).
            // When the root itself was current the fragment rule ignores the tag.
            if (open.size > 1) html(token)
        }
    }
}

/** Namespaces assigned to qualified attributes in SVG and MathML. */
public enum class AttributeNamespace(public val uri: String) {
    XLINK("http://www.w3.org/1999/xlink"),
    XML("http://www.w3.org/XML/1998/namespace"),
    XMLNS("http://www.w3.org/2000/xmlns/"),
}

/** Return the attribute namespace, or null for a missing or unqualified attribute. */
public fun HtmlElement.attributeNamespace(name: String): AttributeNamespace? {
    if (namespace == Namespace.HTML || name !in attributes) return null
    return when (name) {
        "xlink:actuate", "xlink:arcrole", "xlink:href", "xlink:role", "xlink:show", "xlink:title", "xlink:type" ->
            AttributeNamespace.XLINK
        "xml:lang", "xml:space" -> AttributeNamespace.XML
        "xmlns", "xmlns:xlink" -> AttributeNamespace.XMLNS
        else -> null
    }
}
