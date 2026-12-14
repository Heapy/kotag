package io.heapy.kotag.sanitizer

/** Starting points for a sanitizer. All return encoded HTML fragments, even [PlainText]. */
public enum class HtmlPolicy {
    /** Remove markup. Text that looks like markup stays escaped. */
    PlainText,

    /** Keep paragraphs, simple emphasis, line breaks, code and lists. No URLs. */
    Basic,

    /** CommonMark output including links, images, headings and fenced code. */
    Markdown,

    /** Markdown plus tables, disabled task boxes, footnotes, alerts and disclosure widgets. */
    GitHub,

    /** Start with no elements, attributes or URL schemes. */
    Custom,
}

private val basic = setOf(
    "p", "br", "strong", "b", "em", "i", "s", "u", "code", "pre", "blockquote", "ul", "ol", "li",
)
private val headings = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val markdown = basic + headings + setOf("hr", "a", "img")
private val github = markdown + setOf(
    "del", "ins", "kbd", "sub", "sup", "mark", "details", "summary", "div", "section", "span",
    "table", "caption", "thead", "tbody", "tfoot", "tr", "th", "td", "dl", "dt", "dd", "input",
)

// This is also the ceiling for custom policies. Every element uses ordinary HTML data
// parsing. None can start raw text, change namespace or invoke a custom constructor.
private val supported = github + setOf(
    "abbr", "article", "aside", "bdi", "bdo", "cite", "dfn", "figcaption", "figure", "footer",
    "header", "main", "nav", "q", "rp", "rt", "ruby", "samp", "small", "time", "var", "wbr",
)

private val idElements = headings + setOf("a", "li")

private fun supportedAttribute(element: String, attribute: String): Boolean = when (attribute) {
    "title", "dir", "lang" -> element != "input"
    "href", "rel", "aria-label" -> element == "a"
    "src", "alt", "height", "width" -> element == "img"
    "start" -> element == "ol"
    "align", "colspan", "rowspan" -> element == "td" || element == "th"
    "open" -> element == "details"
    "class" -> element in classElements
    "id" -> element in idElements
    else -> false
}

private val classElements = setOf("code", "section", "sup", "a", "div", "p")

private fun String.policyName(): String {
    require(isNotEmpty() && all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) {
        "Expected an ASCII policy name"
    }
    return lowercase()
}

private fun String.elementName(): String = policyName().also {
    require(it in supported) { "Unsupported element <$it>" }
}

/** A configuration is copied on construction. Changes to a retained builder have no effect. */
public class HtmlSanitizerBuilder internal constructor(preset: HtmlPolicy) {
    private val elements = mutableSetOf<String>()
    private val attributes = mutableMapOf<String, MutableSet<String>>()
    private val protocols = mutableSetOf<String>()

    /** Accept paths, query strings and local fragments with a trusted HTTP(S) base URL. */
    public var allowRelativeUrls: Boolean = true

    /** Permit absolute HTTPS image sources. Relative images also require [allowRelativeUrls]. */
    public var allowRemoteImages: Boolean = true

    /** All character limits count UTF-16 code units. */
    public var maxInputChars: Int = 1_000_000

    /** Includes implied nodes, formatting copies and nodes the parser discards. */
    public var maxNodes: Int = 50_000

    /** Bound output including escaping, closing tags and reconstructed elements. */
    public var maxOutputChars: Int = 4_000_000

    init {
        policy(preset)
    }

    /** Replace the allowlist and URL options. Resource limits are independent of the preset. */
    public fun policy(preset: HtmlPolicy) {
        elements.clear()
        attributes.clear()
        protocols.clear()
        allowRelativeUrls = true
        allowRemoteImages = true
        elements.addAll(when (preset) {
            HtmlPolicy.PlainText, HtmlPolicy.Custom -> emptySet()
            HtmlPolicy.Basic -> basic
            HtmlPolicy.Markdown -> markdown
            HtmlPolicy.GitHub -> github
        })
        if (preset == HtmlPolicy.Markdown || preset == HtmlPolicy.GitHub) {
            allowUrlProtocols("https", "http", "mailto")
            allowAttributes("href", "title", "rel").on("a")
            allowAttributes("src", "alt", "title", "width", "height").on("img")
            allowAttributes("start").on("ol")
            allowAttributes("class").on("code")
        }
        if (preset == HtmlPolicy.GitHub) {
            allowAttributes("align", "colspan", "rowspan").on("td", "th")
            allowAttributes("open").on("details")
            allowAttributes("class").on("section", "sup", "a", "div", "p")
            allowAttributes("aria-label").on("a")
            allowAttributes("id").on(*idElements.toTypedArray())
        }
    }

    /** Add supported HTML tags. The only supported input is a disabled checkbox. */
    public fun allowElements(vararg names: String) {
        for (name in names) elements.add(name.elementName())
    }

    /** Remove elements and their attribute rules. Ordinary child content is retained. */
    public fun disallowElements(vararg names: String) {
        for (name in names) {
            val tag = name.elementName()
            elements.remove(tag)
            attributes.remove(tag)
        }
    }

    /** Add attribute rules on the elements named in [AttributeRule.on]. */
    public fun allowAttributes(vararg names: String): AttributeRule = attributeRule(names, true)

    /** Remove attribute rules on the elements named in [AttributeRule.on]. */
    public fun disallowAttributes(vararg names: String): AttributeRule = attributeRule(names, false)

    private fun attributeRule(names: Array<out String>, allow: Boolean): AttributeRule {
        val normalized = names.map { it.policyName() }
        require(normalized.isNotEmpty()) { "Specify at least one attribute" }
        return AttributeRule { tag ->
            for (name in normalized) {
                require(supportedAttribute(tag, name)) { "Unsupported attribute $name on <$tag>" }
                if (allow) attributes.getOrPut(tag) { mutableSetOf() }.add(name)
                else attributes[tag]?.remove(name)
            }
        }
    }

    /** An attribute declaration never enables its element. */
    public class AttributeRule internal constructor(private val applyRule: (String) -> Unit) {
        public fun on(vararg elements: String) {
            require(elements.isNotEmpty()) { "Specify at least one element" }
            for (name in elements) applyRule(name.elementName())
        }
    }

    /** Replace accepted explicit schemes. Only HTTPS is supported for absolute image sources. */
    public fun allowUrlProtocols(vararg schemes: String) {
        val normalized = schemes.map { it.policyName() }
        require(normalized.all { it == "https" || it == "http" || it == "mailto" }) {
            "Only https, http and mailto are supported"
        }
        protocols.clear()
        protocols.addAll(normalized)
    }

    internal fun build(): Rules {
        require(maxInputChars >= 0 && maxNodes >= 0 && maxOutputChars >= 0) { "Limits must be nonnegative" }
        return Rules(
            elements.associateWith { attributes[it].orEmpty().toList() },
            UrlRules(protocols.toSet(), allowRelativeUrls, allowRemoteImages),
            maxInputChars, maxNodes, maxOutputChars,
        )
    }
}

internal class Rules(
    val elements: Map<String, List<String>>,
    val urls: UrlRules,
    val maxInputChars: Int,
    val maxNodes: Int,
    val maxOutputChars: Int,
) {
    val hasIds: Boolean = elements.values.any { "id" in it }
}
