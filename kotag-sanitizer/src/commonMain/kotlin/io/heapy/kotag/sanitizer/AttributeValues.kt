package io.heapy.kotag.sanitizer

import io.heapy.kotag.HtmlElement

// Keep just the class vocabulary produced by Kotmark. In particular a code language
// must be one token and cannot smuggle an additional application-defined class.
private val alertClasses = setOf("note", "tip", "important", "warning", "caution")
    .mapTo(mutableSetOf()) { "markdown-alert markdown-alert-$it" }

private fun approvedClass(tag: String, value: String): Boolean = when (tag) {
    "code" -> value.length in 10..73 && value.startsWith("language-") &&
        value.substring(9).all { it.isAsciiLetter() || it in '0'..'9' || it in "_+.#-" }
    "section" -> value == "footnotes"
    "a" -> value == "footnote-backref"
    "sup" -> value == "footnote-ref"
    "div" -> value in alertClasses
    "p" -> value == "markdown-alert-title"
    else -> false
}

private fun positiveNumber(value: String, maximum: Int): String? {
    if (value.length !in 1..5 || value.any { it !in '0'..'9' }) return null
    return value.toInt().takeIf { it in 1..maximum }?.toString()
}

internal fun filteredAttribute(tag: String, name: String, value: String): String? = when (name) {
    "title", "alt", "aria-label" -> value
    "open" -> ""
    "class" -> value.takeIf { approvedClass(tag, it) }
    "height", "width" -> positiveNumber(value, 8192)
    "colspan", "rowspan" -> positiveNumber(value, 100)
    "start" -> if (value.length <= 11) value.toIntOrNull()?.toString() else null
    "dir" -> value.takeIf { it == "ltr" || it == "rtl" || it == "auto" }
    "lang" -> value.takeIf {
        it.length in 1..64 && it.first().isAsciiLetter() &&
            it.all { c -> c.isAsciiLetter() || c in '0'..'9' || c == '-' }
    }
    "align" -> value.takeIf { it == "left" || it == "center" || it == "right" }
    else -> null
}

private const val ID_PREFIX = "user-content-"

// Only retain names in a reserved namespace. Re-sanitizing an output must not
// add a second prefix. Limit length before hashing or copying any untrusted ID.
private fun scopedId(raw: String): String? {
    if (raw.length > 256 + ID_PREFIX.length) return null
    val token = raw.removePrefix(ID_PREFIX)
    if (token.length !in 1..256 || !token.all { it.isLetterOrDigit() || it in "_-." }) return null
    return ID_PREFIX + token
}

/** Resolve forward links and give the first element in document order each ID. */
internal class FragmentIds {
    private val targets = mutableMapOf<String, HtmlElement>()

    fun register(element: HtmlElement, value: String) {
        val key = scopedId(value) ?: return
        if (key !in targets) targets[key] = element
    }

    fun id(element: HtmlElement, value: String): String? =
        scopedId(value)?.takeIf { targets[it] === element }

    fun link(url: String): String {
        if (!url.startsWith('#')) return url
        val key = scopedId(url.substring(1)) ?: return url
        return if (key in targets) "#$key" else url
    }
}
