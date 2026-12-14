package io.heapy.kotag

import io.heapy.kotag.Mode.*

internal enum class Mode {
    INITIAL, BEFORE_HTML, BEFORE_HEAD, IN_HEAD, IN_HEAD_NOSCRIPT, AFTER_HEAD,
    IN_BODY, TEXT, IN_TABLE, IN_CAPTION, IN_COLUMN_GROUP, IN_TABLE_BODY, IN_ROW, IN_CELL,
    IN_TEMPLATE, AFTER_BODY, IN_FRAMESET, AFTER_FRAMESET, AFTER_AFTER_BODY, AFTER_AFTER_FRAMESET,
}

internal val Token.startName: String? get() = (this as? StartTag)?.name
internal val Token.endName: String? get() = (this as? EndTag)?.name
internal val Token.isWhitespace: Boolean get() = this is Characters && data.all { it.isSpace() }
internal val headTags = setOf("base", "basefont", "bgsound", "link", "meta", "noframes", "script", "style", "template", "title")
internal val tableParents = tableSections + setOf("table", "tr")

internal class TreeBuilder(
    input: String,
    val scripting: Boolean,
    maxNodes: Int,
    val context: HtmlElement? = null,
    val tracker: SourceTracker? = null,
    chunks: ChunkInput? = null,
) {
    val factory = NodeFactory(maxNodes)
    val document = HtmlDocument()
    val open = OpenElements(tracker)
    val current: HtmlElement get() = open.current
    val adjusted: HtmlElement? get() = if (open.size == 1 && context != null) context else open.lastOrNull()
    private val foreignContext: Boolean get() = (adjusted?.namespace ?: Namespace.HTML) != Namespace.HTML
    val tokenizer = Tokenizer(input, tracker = tracker, chunks = chunks)
    val formatting = ActiveFormatting(factory)
    val templates = ArrayDeque<Mode>()
    private val selectedContents = mutableListOf<HtmlElement>()
    var head: HtmlElement? = null
    var form: HtmlElement? = null
    var framesetOk = true
    var skipLf = false
    var foster = false
    val tableText = StringBuilder()
    var mode = INITIAL
    private var originalMode = INITIAL
    private var repeatToken = false

    init {
        if (context != null) {
            val root = HtmlElement("html")
            document.insert(root)
            open.push(root)
            tokenizer.mode = textMode(context.htmlName, scripting)
            if (context.isHtml("template")) templates.addLast(IN_TEMPLATE)
            resetMode()
            var ancestor: HtmlParent? = context
            while (ancestor is HtmlElement) {
                if (form == null && ancestor.isHtml("form")) form = ancestor
                ancestor = ancestor.parent
            }
            if (ancestor is HtmlDocument) document.mode = ancestor.mode
        }
    }

    fun parse(): HtmlDocument {
        while (true) {
            var token = tokenizer.next(allowCdata = foreignContext)
            if (skipLf) {
                skipLf = false
                if (token is Characters && token.data.startsWith('\n')) {
                    if (token.data.length == 1) continue
                    token = Characters(token.data.substring(1))
                }
            }
            if (token !is Characters && tableText.isNotEmpty()) flushTableText()
            if (token is Characters && splitsWhitespace()) {
                // In e.g. <head>, leading whitespace stays in the head, then text starts the body.
                val data = token.data
                var start = 0
                while (start < data.length) {
                    var end = start + 1
                    if (splitsWhitespace()) {
                        val space = data[start].isSpace()
                        while (end < data.length && data[end].isSpace() == space) end++
                    } else {
                        end = data.length
                    }
                    dispatch(if (start == 0 && end == data.length) token else Characters(data.substring(start, end)))
                    start = end
                }
            } else {
                dispatch(token)
            }
            if (token == Eof) {
                if (selectedContents.isNotEmpty()) factory.populateSelections(selectedContents)
                return document
            }
        }
    }

    private fun splitsWhitespace(): Boolean = when (mode) {
        INITIAL, BEFORE_HTML, BEFORE_HEAD, IN_HEAD, IN_HEAD_NOSCRIPT, AFTER_HEAD, IN_COLUMN_GROUP,
        AFTER_BODY, IN_FRAMESET, AFTER_FRAMESET, AFTER_AFTER_BODY, AFTER_AFTER_FRAMESET -> true
        else -> false
    }

    // Reprocessing uses a loop, including EOF in arbitrarily many unclosed templates.
    fun reprocess(next: Mode = mode) {
        mode = next
        repeatToken = true
    }

    private fun dispatch(token: Token) {
        do {
            repeatToken = false
            when (token) {
                is Comment -> insertMisc(factory.comment(token.data))
                is Instruction -> insertMisc(factory.instruction(token.target, token.data))
                is Doctype -> if (mode == INITIAL) {
                    document.insert(factory.doctype(token))
                    document.mode = token.documentMode()
                    mode = BEFORE_HTML
                }
                else -> {
                    val node = adjusted
                    if (node != null && node.useForeignRules(token)) foreign(token, node.namespace)
                    else html(token)
                }
            }
        } while (repeatToken)
    }

    private fun insertMisc(node: HtmlNode) {
        // An end tag can change the insertion mode while foreign elements remain open.
        // Comments and instructions still go to the adjusted node's foreign context.
        if (foreignContext) return place(node)
        when (mode) {
            INITIAL, BEFORE_HTML, AFTER_AFTER_BODY, AFTER_AFTER_FRAMESET -> document.insert(node)
            AFTER_BODY -> open.first().insert(node)
            else -> place(node)
        }
    }

    fun html(token: Token) {
        when (mode) {
            INITIAL, BEFORE_HTML, BEFORE_HEAD -> beforeHead(token)
            IN_HEAD -> inHead(token)
            IN_HEAD_NOSCRIPT -> inHeadNoscript(token)
            AFTER_HEAD -> afterHead(token)
            IN_BODY -> inBody(token)
            TEXT -> if (token is Characters) {
                insertText(token.data)
            } else {
                open.pop()
                mode = originalMode
                if (token == Eof) reprocess()
            }
            IN_TABLE -> inTable(token)
            IN_CAPTION -> inCaption(token)
            IN_COLUMN_GROUP -> inColumnGroup(token)
            IN_TABLE_BODY -> inTableBody(token)
            IN_ROW -> inRow(token)
            IN_CELL -> inCell(token)
            IN_TEMPLATE -> inTemplate(token)
            AFTER_BODY, AFTER_AFTER_BODY -> afterBody(token)
            IN_FRAMESET, AFTER_FRAMESET, AFTER_AFTER_FRAMESET -> frameset(token)
        }
    }

    fun resetMode() {
        for (i in open.indices.reversed()) {
            val node = if (i == 0 && context != null) context else open[i]
            mode = when (node.htmlName) {
                in cells if i != 0 -> IN_CELL
                "tr" -> IN_ROW
                in tableSections -> IN_TABLE_BODY
                "caption" -> IN_CAPTION
                "colgroup" -> IN_COLUMN_GROUP
                "table" -> IN_TABLE
                "template" -> templates.last()
                "head" if i != 0 -> IN_HEAD
                "body" -> IN_BODY
                "frameset" -> IN_FRAMESET
                "html" -> if (head == null) BEFORE_HEAD else AFTER_HEAD
                else -> if (i == 0) IN_BODY else continue
            }
            return
        }
    }

    // HTML's "appropriate place for inserting a node". Stray content in tables may be
    // inserted before the table or redirected to a more recently opened template.
    private inline fun atInsertionPoint(target: HtmlParent, action: (HtmlParent, HtmlElement?) -> Unit) {
        if (foster && target is HtmlElement && target.htmlName in tableParents) {
            val index = open.indexOfLast { it.isHtml("template") || it.isHtml("table") }
            if (index < 0) return action(open.first(), null)
            val anchor = open[index]
            val parent = anchor.parent
            when {
                anchor.content != null -> action(anchor.content, null)
                parent != null -> action(parent, anchor)
                else -> action(open[index - 1], null)
            }
        } else {
            action((target as? HtmlElement)?.content ?: target, null)
        }
    }

    fun place(node: HtmlNode, target: HtmlParent = open.lastOrNull() ?: document) {
        atInsertionPoint(target) { parent, before -> parent.insert(node, before) }
    }

    fun insertText(data: String) {
        atInsertionPoint(current) { parent, before -> parent.insertText(data, before, factory) }
    }

    fun insert(tag: StartTag, push: Boolean = true): HtmlElement {
        val element = factory.element(tag.name, tag.attributes)
        tracker?.inserted(tag, element)
        place(element)
        if (element.isHtml("selectedcontent")) selectedContents.add(element)
        if (push) open.push(element)
        return element
    }

    fun textElement(tag: StartTag, state: TextMode = TextMode.RAWTEXT) {
        val element = insert(tag)
        if (element.isHtml("noscript")) element.rawNoscript = true
        tokenizer.mode = state
        originalMode = mode
        mode = TEXT
    }
}
