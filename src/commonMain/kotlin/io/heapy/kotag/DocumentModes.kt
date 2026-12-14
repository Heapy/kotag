package io.heapy.kotag

import io.heapy.kotag.Mode.*

private val impliedHeadEnds = setOf("head", "body", "html", "br")
private val noscriptHeadTags = setOf("basefont", "bgsound", "link", "meta", "noframes", "style")

internal fun TreeBuilder.beforeHead(token: Token) {
    if (token.isWhitespace) return
    when {
        mode == INITIAL -> {
            document.mode = DocumentMode.QUIRKS
            reprocess(BEFORE_HTML)
        }
        token is EndTag && token.name !in impliedHeadEnds -> return
        mode == BEFORE_HTML -> {
            if (token is StartTag && token.name == "html") {
                insert(token)
                mode = BEFORE_HEAD
            } else {
                insert(StartTag("html"))
                reprocess(BEFORE_HEAD)
            }
        }
        token.startName == "html" -> inBody(token)
        token is StartTag && token.name == "head" -> {
            head = insert(token)
            mode = IN_HEAD
        }
        else -> {
            head = insert(StartTag("head"))
            reprocess(IN_HEAD)
        }
    }
}

internal fun TreeBuilder.inHead(token: Token) {
    if (token is StartTag) {
        when (token.name) {
            "html" -> return inBody(token)
            "head" -> return
            "base", "basefont", "bgsound", "link", "meta" -> {
                insert(token, push = false)
                return
            }
            "title" -> return textElement(token, TextMode.RCDATA)
            "script" -> return textElement(token, TextMode.SCRIPT)
            "noframes", "style" -> return textElement(token)
            "noscript" -> {
                if (scripting) return textElement(token)
                insert(token)
                mode = IN_HEAD_NOSCRIPT
                return
            }
            "template" -> {
                insert(token)
                formatting.mark()
                framesetOk = false
                mode = IN_TEMPLATE
                templates.addLast(mode)
                return
            }
        }
    }

    when {
        token is Characters && token.isWhitespace -> insertText(token.data)
        token.endName == "template" -> closeTemplate()
        token is EndTag && token.name !in impliedHeadEnds -> return
        else -> {
            open.pop()
            mode = AFTER_HEAD
            if (token.endName != "head") reprocess()
        }
    }
}

internal fun TreeBuilder.inHeadNoscript(token: Token) {
    when {
        token.startName == "html" -> inBody(token)
        token.isWhitespace || token.startName in noscriptHeadTags -> inHead(token)
        token.startName == "head" || token.startName == "noscript" -> return
        token is EndTag && token.name != "noscript" && token.name != "br" -> return
        else -> {
            open.pop()
            mode = IN_HEAD
            if (token.endName != "noscript") reprocess()
        }
    }
}

internal fun TreeBuilder.afterHead(token: Token) {
    when {
        token is Characters && token.isWhitespace -> insertText(token.data)
        token.startName == "html" -> inBody(token)
        token is StartTag && token.name == "body" -> {
            insert(token)
            framesetOk = false
            mode = IN_BODY
        }
        token is StartTag && token.name == "frameset" -> {
            insert(token)
            mode = IN_FRAMESET
        }
        token.startName in headTags -> {
            // Metadata after </head> still belongs in the head. Raw text or a new
            // template can leave another element above it on the stack.
            val savedHead = checkNotNull(head)
            open.push(savedHead)
            inHead(token)
            open.remove(savedHead)
        }
        token.endName == "template" -> inHead(token)
        token.startName == "head" || token.endName == "head" -> return
        token is EndTag && token.name !in impliedHeadEnds -> return
        else -> {
            insert(StartTag("body"))
            framesetOk = true
            reprocess(IN_BODY)
        }
    }
}

internal fun TreeBuilder.afterBody(token: Token) {
    when {
        token == Eof -> return
        token.isWhitespace || token.startName == "html" -> inBody(token)
        mode == AFTER_BODY && token.endName == "html" -> if (context == null) {
            tracker?.closed(open.first())
            mode = AFTER_AFTER_BODY
        }
        else -> reprocess(IN_BODY)
    }
}

internal fun TreeBuilder.frameset(token: Token) {
    when {
        token.startName == "html" -> inBody(token)
        token.startName == "noframes" -> inHead(token)
        token is Characters && token.isWhitespace ->
            if (mode == AFTER_AFTER_FRAMESET) inBody(token) else insertText(token.data)
        mode == AFTER_FRAMESET && token.endName == "html" -> {
            tracker?.closed(open.first())
            mode = AFTER_AFTER_FRAMESET
        }
        mode != IN_FRAMESET -> return
        token is StartTag && token.name == "frameset" -> insert(token)
        token is StartTag && token.name == "frame" -> insert(token, push = false)
        token.endName == "frameset" && open.size > 1 -> {
            open.pop()
            if (context == null && !current.isHtml("frameset")) mode = AFTER_FRAMESET
        }
    }
}

internal fun TreeBuilder.inTemplate(token: Token) {
    when {
        token is Characters -> inBody(token)
        token.startName in headTags || token.endName == "template" -> inHead(token)
        token is EndTag -> return
        token == Eof -> if (open.has("template")) {
            closeTemplate()
            reprocess()
        }
        else -> {
            val next = when (token.startName) {
                "caption", "colgroup", "tbody", "tfoot", "thead" -> IN_TABLE
                "col" -> IN_COLUMN_GROUP
                "tr" -> IN_TABLE_BODY
                "td", "th" -> IN_ROW
                else -> IN_BODY
            }
            templates.removeLast()
            templates.addLast(next)
            reprocess(next)
        }
    }
}

private fun TreeBuilder.closeTemplate() {
    if (!open.has("template")) return
    open.generateImpliedEnds(thorough = true)
    open.popThrough("template")
    formatting.clearToMarker()
    templates.removeLast()
    resetMode()
}
