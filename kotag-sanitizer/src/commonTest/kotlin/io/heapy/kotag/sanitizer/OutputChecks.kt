package io.heapy.kotag.sanitizer

import io.heapy.kotag.HtmlElement
import io.heapy.kotag.HtmlParser
import io.heapy.kotag.HtmlText
import io.heapy.kotag.Namespace

// Independent output checks. Do not query implementation policy tables or URL parsers.
private val basicTags = "p br strong b em i s u code pre blockquote ul ol li".split(' ').toSet()
private val markdownTags = basicTags + "hr a img h1 h2 h3 h4 h5 h6".split(' ')
private val githubTags = markdownTags +
    "del ins kbd sub sup mark details summary div section span table caption thead tbody tfoot tr th td dl dt dd input".split(' ')

internal fun verifyOutput(policy: HtmlPolicy, result: String, label: String) {
    val allowed = when (policy) {
        HtmlPolicy.GitHub -> githubTags
        HtmlPolicy.Markdown -> markdownTags
        HtmlPolicy.Basic -> basicTags
        else -> emptySet()
    }
    val ids = mutableSetOf<String>()
    // Reparse with the opposite scripting flag. Only HTML elements and text may survive.
    for (node in HtmlParser.parseFragment(result, scriptingEnabled = false).descendants()) {
        if (node is HtmlText) continue
        check(node is HtmlElement && node.namespace == Namespace.HTML && node.tagName in allowed) {
            "$label unexpected element or non-text node"
        }
        val tag = node.tagName
        if (tag == "input") check(node["type"] == "checkbox" && node["disabled"] == "") { label }
        if (tag == "img") check(!node["src"].isNullOrEmpty()) { label }
        if (policy == HtmlPolicy.Basic) check(node.attributes.isEmpty()) { label }
        for ((key, value) in node.attributes) {
            val accepted = when (key) {
                "href" -> tag == "a" && allowedDestination(value, image = false)
                "src" -> tag == "img" && allowedDestination(value, image = true)
                "rel" -> tag == "a" && value == "nofollow"
                "alt", "height", "width" -> tag == "img"
                "title" -> tag == "a" || tag == "img"
                "class" -> tag == "code" && value.startsWith("language-") ||
                    policy == HtmlPolicy.GitHub && tag in setOf("a", "section", "sup", "div", "p")
                "start" -> tag == "ol" && value.toIntOrNull() != null
                "open" -> tag == "details" && value.isEmpty()
                "align", "colspan", "rowspan" -> tag == "th" || tag == "td"
                "type", "disabled", "checked" -> tag == "input"
                "aria-label" -> tag == "a" && policy == HtmlPolicy.GitHub
                "id" -> policy == HtmlPolicy.GitHub && value.startsWith("user-content-") && ids.add(value)
                else -> false
            }
            check(accepted) { "$label unexpected $tag/$key" }
        }
    }
}

private fun allowedDestination(value: String, image: Boolean): Boolean {
    if (value.isBlank() || value.startsWith("//") || '\\' in value || value.any { it <= ' ' }) return false
    val first = value.takeWhile { it != '#' && it != '?' && it != '/' }
    if (':' !in first) return true
    val lower = first.lowercase()
    return lower == "https:" || !image && (lower == "http:" || lower.startsWith("mailto:"))
}
