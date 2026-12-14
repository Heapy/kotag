package io.heapy.kotag

import kotlin.jvm.JvmStatic

/** Invalid or unsupported CSS syntax. [offset] indexes the selector in UTF-16 code units. */
public class HtmlSelectorException internal constructor(public val offset: Int, reason: String) :
    IllegalArgumentException("$reason at selector offset $offset")

/** A reusable selector. Each query owns its evaluation state, so compiled selectors can be shared. */
public class HtmlSelector private constructor(
    public val css: String,
    private val alternatives: List<SelectorChain>,
) {
    public companion object {
        /** Parse a CSS selector list once. Throws [HtmlSelectorException] for unsupported syntax. */
        @JvmStatic
        public fun compile(css: String): HtmlSelector = HtmlSelector(css, SelectorParser(css).parse())
    }

    internal fun first(root: HtmlParent): HtmlElement? {
        val context = QueryContext(root)
        root.forEachDescendant { node ->
            if (node is HtmlElement && alternatives.matches(node, context)) return node
        }
        return null
    }

    internal fun all(root: HtmlParent): List<HtmlElement> {
        val context = QueryContext(root)
        val results = ArrayList<HtmlElement>()
        root.forEachDescendant { node ->
            if (node is HtmlElement && alternatives.matches(node, context)) results.add(node)
        }
        return results
    }

    internal fun sequenceIn(root: HtmlParent): Sequence<HtmlElement> = sequence {
        val context = QueryContext(root)
        var node = root.firstChild
        while (node != null) {
            if (node is HtmlElement && alternatives.matches(node, context)) yield(node)
            node = node.nextWithin(root)
        }
    }

    internal fun matches(element: HtmlElement): Boolean = alternatives.matches(element, QueryContext(element))

    internal fun closest(element: HtmlElement): HtmlElement? {
        val context = QueryContext(element)
        var node: HtmlElement? = element
        while (node != null) {
            if (alternatives.matches(node, context)) return node
            node = node.parent as? HtmlElement
        }
        return null
    }
}

internal fun interface SelectorTest {
    fun matches(element: HtmlElement, context: QueryContext): Boolean
}

internal enum class Combinator { DESCENDANT, CHILD, ADJACENT, SIBLING }

internal class SelectorStep(val relation: Combinator, private val tests: List<SelectorTest>) {
    fun matches(element: HtmlElement, context: QueryContext): Boolean {
        for (i in tests.indices) if (!tests[i].matches(element, context)) return false
        return true
    }
}

internal class QueryContext(base: HtmlParent) {
    val scope = if (base is HtmlDocument) base.documentElement else base as? HtmlElement
    val root: HtmlParent
    val quirks: Boolean
    private var relatives: MutableMap<SelectorStep, MutableMap<HtmlElement, Boolean>>? = null
    private var subjects: MutableMap<SelectorChain, Set<HtmlElement>>? = null
    private var formState: FormState? = null
    private var ranks: MutableMap<PositionTest, MutableMap<HtmlParent, IntArray>>? = null

    init {
        var top = base
        while (true) top = top.parent ?: break
        root = top
        quirks = top is HtmlDocument && top.mode == DocumentMode.QUIRKS
    }

    fun cached(step: SelectorStep, node: HtmlElement): Boolean? = relatives?.get(step)?.get(node)

    fun remember(step: SelectorStep, node: HtmlElement, answer: Boolean) {
        val cache = relatives ?: HashMap<SelectorStep, MutableMap<HtmlElement, Boolean>>().also { relatives = it }
        cache.getOrPut(step) { HashMap() }[node] = answer
    }

    fun subjectsOf(relative: SelectorChain): Set<HtmlElement> {
        val cache = subjects ?: HashMap<SelectorChain, Set<HtmlElement>>().also { subjects = it }
        return cache.getOrPut(relative) { relative.subjects(this) }
    }

    val forms: FormState get() = formState ?: FormState(root).also { formState = it }

    fun positions(test: PositionTest, parent: HtmlParent): IntArray {
        val cache = ranks ?: HashMap<PositionTest, MutableMap<HtmlParent, IntArray>>().also { ranks = it }
        return cache.getOrPut(test) { HashMap() }.getOrPut(parent) { test.ranks(parent, this) }
    }
}

internal fun List<SelectorChain>.matches(element: HtmlElement, context: QueryContext): Boolean {
    for (i in indices) if (this[i].matches(element, context)) return true
    return false
}

internal class SelectorChain(private val steps: List<SelectorStep>) {
    fun matches(element: HtmlElement, context: QueryContext): Boolean = matchesAt(steps.lastIndex, element, context)

    private fun matchesAt(index: Int, element: HtmlElement, context: QueryContext): Boolean {
        val step = steps[index]
        if (!step.matches(element, context)) return false
        if (index == 0) return true
        val ancestor = when (step.relation) {
            Combinator.CHILD -> return matchesAt(index - 1, element.parent as? HtmlElement ?: return false, context)
            Combinator.ADJACENT -> return matchesAt(index - 1, element.previousElementSibling ?: return false, context)
            Combinator.DESCENDANT -> true
            Combinator.SIBLING -> false
        }

        // Match right to left. Remember long and branching searches to avoid examining
        // every ancestor or preceding sibling again for each successive candidate.
        var candidate = if (ancestor) element.parent as? HtmlElement else element.previousElementSibling
        val first = candidate ?: return false
        var distance = 0
        var result = false
        while (candidate != null) {
            val known = context.cached(step, candidate)
            if (known != null) {
                result = known
                break
            }
            distance++
            if (matchesAt(index - 1, candidate, context)) {
                result = true
                break
            }
            candidate = if (ancestor) candidate.parent as? HtmlElement else candidate.previousElementSibling
        }
        if (distance > 8 || index > 1 || candidate !== first && candidate != null) {
            context.remember(step, first, result)
        }
        return result
    }

    // A relative selector in :has() starts at each possible subject. Propagating
    // matches back from the rightmost step avoids rescanning every nested subtree.
    fun subjects(context: QueryContext): Set<HtmlElement> {
        var candidates: Set<HtmlElement>? = null
        for (i in steps.indices.reversed()) {
            val step = steps[i]
            val previous = HashSet<HtmlElement>()
            fun consider(element: HtmlElement) {
                if (!step.matches(element, context)) return
                when (step.relation) {
                    Combinator.CHILD -> (element.parent as? HtmlElement)?.let { previous.add(it) }
                    Combinator.ADJACENT -> element.previousElementSibling?.let { previous.add(it) }
                    Combinator.DESCENDANT -> {
                        var ancestor = element.parent as? HtmlElement
                        while (ancestor != null && previous.add(ancestor)) ancestor = ancestor.parent as? HtmlElement
                    }
                    Combinator.SIBLING -> {
                        var sibling = element.previousElementSibling
                        while (sibling != null && previous.add(sibling)) sibling = sibling.previousElementSibling
                    }
                }
            }
            if (candidates == null) context.root.forEachDescendant { if (it is HtmlElement) consider(it) }
            else for (element in candidates) consider(element)
            if (previous.isEmpty()) return emptySet()
            candidates = previous
        }
        return checkNotNull(candidates)
    }
}
