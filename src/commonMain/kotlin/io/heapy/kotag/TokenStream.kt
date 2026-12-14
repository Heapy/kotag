package io.heapy.kotag

internal fun textMode(name: String?, scripting: Boolean): TextMode = when (name) {
    "title", "textarea" -> TextMode.RCDATA
    "script" -> TextMode.SCRIPT
    "plaintext" -> TextMode.PLAINTEXT
    in rawTextElements -> TextMode.RAWTEXT
    "noscript" if scripting -> TextMode.RAWTEXT
    else -> TextMode.DATA
}

internal fun tokenStream(scripting: Boolean, tokenizer: () -> Tokenizer): Sequence<HtmlToken> = sequence {
    val stream = TokenStream(tokenizer(), scripting)
    while (true) {
        val token = stream.next()
        if (token == Eof) break
        yield(token.snapshot())
    }
}

internal class TokenStream(private val input: Tokenizer, private val scripting: Boolean) {
    private val foreign = ArrayList<HtmlElement>()

    fun next(): Token {
        val top = foreign.lastOrNull()
        val token = input.next(allowCdata = top != null && top.namespace != Namespace.HTML)
        if (token !is StartTag && token !is EndTag) return token

        // Plain HTML needs no stack for lexical mode changes. Within SVG or MathML,
        // remember open names and integration points until the enclosing foreign tag ends.
        if (top != null && top.useForeignRules(token) && token.exitsForeignContent()) {
            while (foreign.isNotEmpty()) {
                val last = foreign.last()
                if (last.namespace == Namespace.HTML || last.htmlIntegrationPoint || last.mathTextPoint) break
                foreign.removeAt(foreign.lastIndex)
            }
        }
        when (token) {
            is StartTag -> {
                val parent = foreign.lastOrNull()
                val namespace = when {
                    parent != null && parent.useForeignRules(token) -> parent.namespace
                    token.name == "svg" -> Namespace.SVG
                    token.name == "math" -> Namespace.MATHML
                    else -> Namespace.HTML
                }
                if (namespace == Namespace.HTML) {
                    input.mode = textMode(token.name, scripting)
                    if (foreign.isEmpty() || token.name in voidElements) return token
                } else if (token.selfClosing) return token
                val name = if (namespace == Namespace.SVG) svgTags[token.name] ?: token.name else token.name
                foreign.add(HtmlElement(name, token.attributes, namespace))
            }
            is EndTag -> {
                val index = foreign.indexOfLast { it.tagName.asciiLowercase() == token.name }
                if (index >= 0) while (foreign.size > index) foreign.removeAt(foreign.lastIndex)
            }
        }
        return token
    }
}
