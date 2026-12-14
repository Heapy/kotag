package io.heapy.kotag

// Static equivalent of the "children parsed" steps for options and customizable selects.
// Do this once the tree is stable, so misnested formatting in the option has been repaired.
internal fun NodeFactory.populateSelections(targets: List<HtmlElement>) {
    for ((select, copies) in targets.groupBy { it.ownerSelect() }) {
        if (select == null) continue
        val options = select.options()
        val multiple = "multiple" in select.attributes
        val selected = select.selectedOption(options)
        for (target in copies) {
            target.clearChildren()
            if (multiple) {
                for (option in options) {
                    val copy = copy(option)
                    target.insert(copy)
                    cloneContents(option, copy)
                }
            } else if (selected != null) {
                cloneContents(selected, target)
            }
        }
    }
}

internal fun HtmlElement.options(): List<HtmlElement> =
    getElementsByTagName("option").filter { it.isHtml("option") && it.ownerSelect() === this }

internal fun HtmlElement.selectedOption(options: List<HtmlElement>): HtmlElement? =
    options.lastOrNull { "selected" in it.attributes }
        ?: if (singleRow()) options.firstOrNull { it.enabledOption() } else null

private fun HtmlElement.singleRow(): Boolean {
    val size = attributes["size"] ?: return true
    val digits = size.trimStart { it.isSpace() }.removePrefix("+").takeWhile { it in '0'..'9' }
    return digits.isEmpty() || digits.trimStart('0') == "1"
}

internal fun HtmlElement.ownerSelect(): HtmlElement? {
    var node = parent
    var select: HtmlElement? = null
    var inGroup = false
    val option = isHtml("option")
    while (node is HtmlElement) {
        when (node.htmlName) {
            "option", "selectedcontent" -> return null
            "datalist", "hr" -> if (option) return null
            "optgroup" -> if (option) {
                if (inGroup) return null
                inGroup = true
            }
            "select" -> {
                if (option) return node
                if (select != null) return null
                select = node
            }
        }
        node = node.parent
    }
    return select
}

private fun HtmlElement.enabledOption(): Boolean {
    if ("disabled" in attributes) return false
    var node = parent
    while (node is HtmlElement && !node.isHtml("select")) {
        if (node.isHtml("optgroup")) return "disabled" !in node.attributes
        node = node.parent
    }
    return true
}

private val excluded = setOf("script", "frame", "iframe", "embed", "object")

private fun NodeFactory.cloneContents(source: HtmlElement, target: HtmlElement) {
    val pending = ArrayDeque<Pair<HtmlParent, HtmlParent>>()
    pending.addLast(source to target)
    while (pending.isNotEmpty()) {
        val (from, to) = pending.removeLast()
        for (child in from.childNodes) {
            val copy = when (child) {
                is HtmlText -> text(child.data)
                is HtmlComment -> comment(child.data)
                is HtmlProcessingInstruction -> instruction(child.target, child.data)
                is HtmlElement -> {
                    if (child.htmlName in excluded || child.namespace == Namespace.SVG && child.tagName == "script") continue
                    val element = copy(child)
                    pending.addLast((child.content ?: child) to (element.content ?: element))
                    element
                }
                else -> error("Invalid option child")
            }
            to.insert(copy)
        }
    }
}
