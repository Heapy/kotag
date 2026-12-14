package io.heapy.kotag

/**
 * A null entry separates formatting scopes. Index the number of matching entries
 * in each scope so that distinct attributes do not require a quadratic scan.
 */
internal class ActiveFormatting(private val factory: NodeFactory) : AbstractList<HtmlElement?>() {
    private data class Key(val scope: Int, val name: String, val attributes: Map<String, String>)

    private val entries = ArrayList<HtmlElement?>()
    private var counts: MutableMap<Key, Int>? = null
    private var scope = 0

    override val size: Int get() = entries.size
    override fun get(index: Int): HtmlElement? = entries[index]
    override fun lastIndexOf(element: HtmlElement?): Int = entries.lastIndexOf(element)

    fun mark() {
        entries.add(null)
        scope++
    }

    fun clearToMarker() {
        while (entries.isNotEmpty()) {
            if (entries.last() == null) {
                entries.removeAt(entries.lastIndex)
                scope--
                return
            }
            removeAt(lastIndex)
        }
    }

    fun push(element: HtmlElement) {
        // Avoid allocating keys or a map on pages with ordinary inline formatting.
        if (counts == null && size < 12) {
            var matches = 0
            for (i in entries.indices.reversed()) {
                val other = entries[i] ?: break
                if (element.tagName == other.tagName && element.attributes == other.attributes && ++matches == 3) {
                    entries.removeAt(i)
                    break
                }
            }
            entries.add(element)
            return
        }
        val counts = counts ?: indexEntries().also { counts = it }
        val key = Key(scope, element.tagName, element.attributes)
        val count = counts[key] ?: 0
        if (count == 3) {
            // The "Noah's Ark" clause evicts the earliest of three identical entries.
            var remaining = count
            for (i in entries.indices.reversed()) {
                val other = entries[i] ?: break
                if (other.tagName == key.name && other.attributes == key.attributes && --remaining == 0) {
                    entries.removeAt(i)
                    break
                }
            }
        } else {
            counts[key] = count + 1
        }
        entries.add(element)
    }

    private fun indexEntries(): MutableMap<Key, Int> {
        val map = HashMap<Key, Int>()
        var group = 0
        for (entry in entries) {
            if (entry == null) {
                group++
            } else {
                val key = Key(group, entry.tagName, entry.attributes)
                map[key] = (map[key] ?: 0) + 1
            }
        }
        return map
    }

    fun remove(element: HtmlElement) {
        val index = entries.lastIndexOf(element)
        if (index >= 0) removeAt(index)
    }

    fun removeAt(index: Int) {
        val element = checkNotNull(entries.removeAt(index))
        val counts = counts ?: return
        val key = Key(scope, element.tagName, element.attributes)
        val count = counts.getValue(key)
        if (count == 1) counts.remove(key) else counts[key] = count - 1
    }

    // Reconstruction and adoption replace a node without changing its matching key.
    fun replaceWithCopy(index: Int, bookmark: HtmlElement? = null): HtmlElement {
        val replacement = factory.copy(entries[index]!!)
        if (bookmark == null) {
            entries[index] = replacement
        } else {
            entries.removeAt(index)
            entries.add(entries.lastIndexOf(bookmark) + 1, replacement)
        }
        return replacement
    }
}

private fun TreeBuilder.active(name: String): HtmlElement? {
    for (i in formatting.indices.reversed()) {
        val element = formatting[i] ?: break
        if (element.tagName == name) return element
    }
    return null
}

internal fun TreeBuilder.reconstructFormatting() {
    var start = formatting.size
    while (start > 0) {
        val element = formatting[start - 1] ?: break
        if (open.lastIndexOf(element) >= 0) break
        start--
    }
    for (i in start until formatting.size) {
        val replacement = formatting.replaceWithCopy(i)
        place(replacement)
        open.push(replacement)
    }
}

internal fun TreeBuilder.startFormatting(tag: StartTag) {
    if (tag.name == "a") {
        val previous = active("a")
        if (previous != null) {
            adoptFormatting("a")
            formatting.remove(previous)
            open.remove(previous)
        }
    }
    reconstructFormatting()
    if (tag.name == "nobr" && open.inScope("nobr")) {
        adoptFormatting("nobr")
        reconstructFormatting()
    }
    formatting.push(insert(tag))
}

/**
 * WHATWG adoption agency algorithm. The active formatting list and the stack can
 * disagree after malformed markup such as <b>one<p>two</b>three. Move the block
 * out of the old formatting element, wrapping its existing children in a copy.
 */
internal fun TreeBuilder.adoptFormatting(name: String) {
    if (current.isHtml(name) && formatting.lastOrNull() === current) {
        formatting.removeAt(formatting.lastIndex)
        open.pop()
        return
    }
    if (current.isHtml(name) && formatting.lastIndexOf(current) < 0) {
        open.pop()
        return
    }

    repeat(8) {
        val subject = active(name) ?: return ordinaryEnd(name)
        val subjectIndex = open.lastIndexOf(subject)
        if (subjectIndex < 0) {
            formatting.remove(subject)
            return
        }
        if (open.findInScope { it === subject } == null) return

        val blockIndex = (subjectIndex + 1 until open.size).firstOrNull { open[it].special }
        if (blockIndex == null) {
            open.popThrough(subjectIndex)
            formatting.remove(subject)
            return
        }

        val ancestor = open[subjectIndex - 1]
        val block = open[blockIndex]
        var last = block
        var bookmark: HtmlElement? = null
        for (i in blockIndex - 1 downTo subjectIndex + 1) {
            val node = open[i]
            val activeIndex = formatting.lastIndexOf(node)
            if (activeIndex < 0 || blockIndex - i > 3) {
                if (activeIndex >= 0) formatting.removeAt(activeIndex)
                open.pop(i)
                continue
            }
            val replacement = formatting.replaceWithCopy(activeIndex)
            open.pop(i)
            open.push(replacement, i)
            if (bookmark == null) bookmark = replacement
            replacement.insert(last)
            last = replacement
        }
        place(last, ancestor)

        val replacement = formatting.replaceWithCopy(formatting.lastIndexOf(subject), bookmark)
        block.moveChildrenTo(replacement)
        block.insert(replacement)
        open.pop(subjectIndex)
        open.push(replacement, open.lastIndexOf(block) + 1)
    }
}
