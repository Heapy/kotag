package io.heapy.kotag

import io.heapy.kotag.Mode.*

private val blockStarts = setOf(
    "address", "article", "aside", "blockquote", "center", "details", "dialog", "dir", "div", "dl",
    "fieldset", "figcaption", "figure", "footer", "header", "hgroup", "main", "menu", "nav", "ol",
    "p", "search", "section", "summary", "ul",
)
private val blockEnds = blockStarts - "p" + setOf("button", "listing", "pre", "select", "dd", "dt")
private val formattingTags = setOf(
    "a", "b", "big", "code", "em", "font", "i", "nobr", "s", "small", "strike", "strong", "tt", "u",
)
private val markerTags = setOf("applet", "marquee", "object")
private val listExceptions = setOf("address", "div", "p")

internal fun TreeBuilder.inBody(token: Token) {
    when (token) {
        is Characters -> {
            val text = if ('\u0000' in token.data) token.data.replace("\u0000", "") else token.data
            if (text.isEmpty()) return
            reconstructFormatting()
            insertText(text)
            if (framesetOk && text.any { !it.isSpace() }) framesetOk = false
        }
        is StartTag -> startInBody(token)
        is EndTag -> endInBody(token)
        Eof -> if (templates.isNotEmpty()) inTemplate(token)
        else -> Unit
    }
}

private fun HtmlElement.mergeAttributes(tag: StartTag) {
    if (tag.attributes.isEmpty()) return
    val existing = attributes
    attributes = buildMap {
        putAll(existing)
        for ((key, value) in tag.attributes) if (key !in this) put(key, value)
    }
}

private fun TreeBuilder.startInBody(tag: StartTag) {
    when (tag.name) {
        "html" -> if (!open.has("template")) open.first().mergeAttributes(tag)
        in headTags -> inHead(tag)
        "body" -> if (open.getOrNull(1)?.isHtml("body") == true && !open.has("template")) {
            framesetOk = false
            open[1].mergeAttributes(tag)
        }
        "frameset" -> if (framesetOk && open.getOrNull(1)?.isHtml("body") == true) {
            val body = open[1]
            body.parent?.remove(body)
            open.popThrough(1)
            insert(tag)
            mode = IN_FRAMESET
        }
        in blockStarts -> {
            open.closeParagraph()
            insert(tag)
        }
        in headings -> {
            open.closeParagraph()
            if (current.htmlName in headings) open.pop()
            insert(tag)
        }
        "pre", "listing" -> {
            open.closeParagraph()
            insert(tag)
            skipLf = true
            framesetOk = false
        }
        "form" -> if (form == null || templates.isNotEmpty()) {
            open.closeParagraph()
            val element = insert(tag)
            if (templates.isEmpty()) form = element
        }
        "li", "dd", "dt" -> startListItem(tag)
        "plaintext" -> {
            open.closeParagraph()
            insert(tag)
            tokenizer.mode = TextMode.PLAINTEXT
        }
        "button" -> {
            if (open.inScope("button")) open.popThrough("button")
            reconstructFormatting()
            insert(tag)
            framesetOk = false
        }
        in formattingTags -> startFormatting(tag)
        in markerTags -> {
            reconstructFormatting()
            insert(tag)
            formatting.mark()
            framesetOk = false
        }
        "table" -> {
            if (document.mode != DocumentMode.QUIRKS) open.closeParagraph()
            insert(tag)
            framesetOk = false
            mode = IN_TABLE
        }
        "area", "br", "embed", "img", "keygen", "wbr" -> {
            reconstructFormatting()
            insert(tag, push = false)
            framesetOk = false
        }
        "input" -> {
            if (context?.isHtml("select") == true) return
            if (open.inScope("select")) open.popThrough("select")
            reconstructFormatting()
            insert(tag, push = false)
            if (tag.attributes["type"]?.asciiLowercase() != "hidden") framesetOk = false
        }
        "param", "source", "track" -> insert(tag, push = false)
        "hr" -> {
            open.closeParagraph()
            if (open.inScope("select")) open.generateImpliedEnds()
            insert(tag, push = false)
            framesetOk = false
        }
        "image" -> {
            // The token is reprocessed under a new name. Preserve its identity so
            // source-aware parsing can still locate the author's original <image>.
            tag.name = "img"
            startInBody(tag)
        }
        "textarea" -> {
            textElement(tag, TextMode.RCDATA)
            skipLf = true
            framesetOk = false
        }
        "xmp" -> {
            open.closeParagraph()
            reconstructFormatting()
            framesetOk = false
            textElement(tag)
        }
        "iframe" -> {
            framesetOk = false
            textElement(tag)
        }
        "noembed" -> textElement(tag)
        "noscript" if scripting -> textElement(tag)
        "select" -> {
            if (context?.isHtml("select") == true) return
            if (open.inScope("select")) {
                open.popThrough("select")
            } else {
                reconstructFormatting()
                insert(tag)
                framesetOk = false
            }
        }
        "option", "optgroup" -> {
            if (open.inScope("select")) {
                open.generateImpliedEnds(except = if (tag.name == "option") "optgroup" else null)
            } else if (current.isHtml("option")) {
                open.pop()
            }
            reconstructFormatting()
            insert(tag)
        }
        "rb", "rtc", "rp", "rt" -> {
            if (open.inScope("ruby")) {
                open.generateImpliedEnds(except = if (tag.name == "rp" || tag.name == "rt") "rtc" else null)
            }
            insert(tag)
        }
        "svg", "math" -> {
            reconstructFormatting()
            insertForeign(tag, if (tag.name == "svg") Namespace.SVG else Namespace.MATHML)
        }
        "caption", "col", "colgroup", "frame", "head", "tbody", "td", "tfoot", "th", "thead", "tr" -> return
        else -> {
            reconstructFormatting()
            insert(tag)
        }
    }
}

private fun TreeBuilder.startListItem(tag: StartTag) {
    framesetOk = false
    for (i in open.indices.reversed()) {
        val node = open[i]
        val match = if (tag.name == "li") node.isHtml("li") else node.isHtml("dt") || node.isHtml("dd")
        if (match) {
            open.popThrough(i)
            break
        }
        if (node.special && node.htmlName !in listExceptions) break
    }
    open.closeParagraph()
    insert(tag)
}

private fun TreeBuilder.endInBody(tag: EndTag) {
    when (val name = tag.name) {
        "template" -> inHead(tag)
        "body", "html" -> if (open.inScope("body")) {
            if (name == "body") tracker?.closed(open[1])
            mode = AFTER_BODY
            if (name == "html") reprocess()
        }
        in blockEnds -> if (open.inScope(name)) open.popThrough(name)
        "form" -> if (templates.isEmpty()) {
            // A misnested form can leave elements above it open.
            val element = form ?: return
            form = null
            if (open.findInScope { it === element } != null) {
                open.generateImpliedEnds()
                open.remove(element)
            }
        } else if (open.inScope("form")) {
            open.popThrough("form")
        }
        "p" -> {
            if (!open.inScope("p", Scope.BUTTON)) insert(StartTag("p"))
            open.closeParagraph()
        }
        "li" -> if (open.inScope("li", Scope.LIST)) open.popThrough("li")
        in headings -> {
            val heading = open.findInScope { it.htmlName in headings } ?: return
            open.popThrough(heading.tagName)
        }
        in formattingTags -> adoptFormatting(name)
        in markerTags -> if (open.inScope(name)) {
            open.popThrough(name)
            formatting.clearToMarker()
        }
        "br" -> startInBody(StartTag("br"))
        else -> ordinaryEnd(name)
    }
}

internal fun TreeBuilder.ordinaryEnd(name: String) {
    if (!open.has(name)) return
    for (i in open.indices.reversed()) {
        val node = open[i]
        if (node.isHtml(name)) {
            open.popThrough(i)
            return
        }
        if (node.special) return
    }
}
