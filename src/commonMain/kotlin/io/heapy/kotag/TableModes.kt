package io.heapy.kotag

import io.heapy.kotag.Mode.*
import io.heapy.kotag.Scope.TABLE

private val sectionStarts = tableSections + setOf("caption", "col", "colgroup")
private val rowStarts = sectionStarts + "tr"
private val tableStarts = rowStarts + cells
private val invalidCellEnds = setOf("body", "caption", "col", "colgroup", "html")
private val invalidRowEnds = invalidCellEnds + cells
private val invalidSectionEnds = invalidRowEnds + "tr"
private val invalidTableEnds = invalidSectionEnds + tableSections
private val sectionContext = tableSections + setOf("template", "html")
private val rowContext = setOf("tr", "template", "html")

internal fun TreeBuilder.inTable(token: Token) {
    when {
        token is Characters && (current.htmlName in tableParents || current.isHtml("template")) ->
            tableText.append(token.data.replace("\u0000", ""))
        token is StartTag && token.name in tableStarts -> {
            open.clearTo(tableBoundary)
            when (token.name) {
                "caption" -> {
                    formatting.mark()
                    insert(token)
                    mode = IN_CAPTION
                }
                "colgroup" -> {
                    insert(token)
                    mode = IN_COLUMN_GROUP
                }
                "col" -> {
                    insert(StartTag("colgroup"))
                    reprocess(IN_COLUMN_GROUP)
                }
                in tableSections -> {
                    insert(token)
                    mode = IN_TABLE_BODY
                }
                else -> {
                    insert(StartTag("tbody"))
                    reprocess(IN_TABLE_BODY)
                }
            }
        }
        token.startName == "table" || token.endName == "table" -> if (open.inScope("table", TABLE)) {
            open.popThrough("table")
            resetMode()
            if (token is StartTag) reprocess()
        }
        token.endName in invalidTableEnds -> return
        token.startName == "style" || token.startName == "script" ||
            token.startName == "template" || token.endName == "template" -> inHead(token)
        token is StartTag && token.name == "input" && token.attributes["type"]?.asciiLowercase() == "hidden" ->
            insert(token, push = false)
        token is StartTag && token.name == "form" -> {
            if (templates.isNotEmpty()) insert(token, push = false)
            else if (form == null) form = insert(token, push = false)
        }
        token == Eof -> inBody(token)
        else -> fosterInBody(token)
    }
}

private fun TreeBuilder.fosterInBody(token: Token) {
    foster = true
    inBody(token)
    foster = false
}

// Only the complete character run determines whether whitespace stays inside the table.
internal fun TreeBuilder.flushTableText() {
    val data = tableText.toString()
    tableText.clear()
    if (data.all { it.isSpace() }) insertText(data) else fosterInBody(Characters(data))
}

internal fun TreeBuilder.inCaption(token: Token) {
    when {
        token.endName == "caption" || token.startName in tableStarts || token.endName == "table" -> {
            if (!open.inScope("caption", TABLE)) return
            open.popThrough("caption")
            formatting.clearToMarker()
            mode = IN_TABLE
            if (token.endName != "caption") reprocess()
        }
        token.endName in invalidTableEnds -> return
        else -> inBody(token)
    }
}

internal fun TreeBuilder.inColumnGroup(token: Token) {
    when {
        token is Characters && token.isWhitespace -> insertText(token.data)
        token.startName == "html" || token == Eof -> inBody(token)
        token is StartTag && token.name == "col" -> insert(token, push = false)
        token.endName == "col" -> return
        token.startName == "template" || token.endName == "template" -> inHead(token)
        current.isHtml("colgroup") -> {
            open.pop()
            mode = IN_TABLE
            if (token.endName != "colgroup") reprocess()
        }
    }
}

internal fun TreeBuilder.inTableBody(token: Token) {
    when {
        token is StartTag && token.name == "tr" -> {
            open.clearTo(sectionContext)
            insert(token)
            mode = IN_ROW
        }
        token.startName in cells -> {
            open.clearTo(sectionContext)
            insert(StartTag("tr"))
            reprocess(IN_ROW)
        }
        token is EndTag && token.name in tableSections -> {
            if (!open.inScope(token.name, TABLE)) return
            open.clearTo(sectionContext)
            open.pop()
            mode = IN_TABLE
        }
        token.startName in sectionStarts || token.endName == "table" -> {
            if (open.findInScope(TABLE) { it.htmlName in tableSections } == null) return
            open.clearTo(sectionContext)
            open.pop()
            reprocess(IN_TABLE)
        }
        token.endName in invalidSectionEnds -> return
        else -> inTable(token)
    }
}

internal fun TreeBuilder.inRow(token: Token) {
    when {
        token is StartTag && token.name in cells -> {
            open.clearTo(rowContext)
            insert(token)
            mode = IN_CELL
            formatting.mark()
        }
        token.startName in rowStarts || token.endName in tableParents -> {
            if (token is EndTag && token.name in tableSections && !open.inScope(token.name, TABLE)) return
            if (!open.inScope("tr", TABLE)) return
            open.clearTo(rowContext)
            open.pop()
            mode = IN_TABLE_BODY
            if (token.endName != "tr") reprocess()
        }
        token.endName in invalidRowEnds -> return
        else -> inTable(token)
    }
}

internal fun TreeBuilder.inCell(token: Token) {
    when {
        token is EndTag && token.name in cells -> {
            if (!open.inScope(token.name, TABLE)) return
            open.popThrough(token.name)
            formatting.clearToMarker()
            mode = IN_ROW
        }
        token.startName in tableStarts || token.endName in tableParents -> {
            if (token is EndTag && !open.inScope(token.name, TABLE)) return
            val cell = open.findInScope(TABLE) { it.htmlName in cells } ?: return
            open.popThrough(cell.tagName)
            formatting.clearToMarker()
            reprocess(IN_ROW)
        }
        token.endName in invalidCellEnds -> return
        else -> inBody(token)
    }
}
