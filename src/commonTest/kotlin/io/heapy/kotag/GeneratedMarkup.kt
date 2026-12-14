package io.heapy.kotag

import kotlin.random.Random

/** Check relationships that must hold even when there is no independent expected tree. */
internal fun checkGeneratedMarkup(count: Int) {
    val generator = Random(6428196)
    val partitions = Random(21475)
    val tags = (
        "a b b i u em b strong strong nobr font a a span div p p p form li button br ul ol h1 h6 td td th " +
            "tr tr table caption colgroup tbody thead tfoot col style script html head body title textarea pre " +
            "option optgroup template template template select selectedcontent noscript svg math mtext mi mo " +
            "annotation-xml foreignObject desc g path frameset frame plaintext xmp input hr img applet marquee " +
            "object article rtc rp ruby x x-自 image"
        ).split(" ")
    val snippets = listOf(
        " ", "X", "A\n", "<", "</", "\u0000", "\n\r", "\r\n", "&amp;", "&#xD800;", "<![CDATA[x]]>",
        "<!--c-->", "<?x y?>", "</>", "<font color=red>", "<input type=hidden>", "<foreignObject/>",
        "<svg><foreignObject>", "<a><b></a>", "<b><table><b>", "<p><i></p>", "<template><table>",
        "<math><annotation-xml encoding=text/html>", "<div id=a>", "<script><!--<script>",
        "<select multiple><selectedcontent></selectedcontent><option>", "</script>", "</style>", "</textarea>",
        "&", "&#x", "&#x1F310;", "\ud800", "\udc00", "🌍", "&notin;", "&amp", "<!--", "-->", "]]>", "'",
        "<p a='", "a=1 A=2>", "<input type=text>", "<svg viewBox='1'>", "\ufffe", "</!>", "<!", "</p",
    )
    repeat(count) { index ->
        val scripting = generator.nextBoolean()
        val kind = generator.nextInt(4)
        val html = buildString {
            repeat(generator.nextInt(1, 100)) {
                if (generator.nextInt(5) == 0) append(snippets.random(generator))
                else {
                    val tag = when {
                        kind == 1 -> tags[generator.nextInt(36)]
                        kind == 2 && generator.nextBoolean() -> tags[generator.nextInt(12)]
                        else -> tags.random(generator)
                    }
                    append(if (generator.nextInt(10) < 4) "</" else "<").append(tag)
                    append(if (generator.nextInt(10) == 0) "/>" else ">")
                }
            }
        }
        val context = if (generator.nextInt(3) == 0) null else tags.random(generator)
        val ns = if (generator.nextInt(3) == 0) Namespace.entries.random(generator) else Namespace.HTML
        val chunks = sequence {
            var i = 0
            while (i < html.length) {
                val end = minOf(html.length, i + partitions.nextInt(1, 24))
                yield(html.substring(i, end))
                i = end
            }
        }
        try {
            val root: HtmlParent
            val tracked: HtmlParseResult<*>
            val streamed: HtmlParent
            if (context == null) {
                root = HtmlParser.parse(html, scripting)
                check(root.head.parent === root.documentElement && root.body.parent === root.documentElement)
                tracked = HtmlParser.parseWithSource(html, scripting)
                streamed = HtmlParser.parse(chunks, scripting)
            } else {
                root = HtmlParser.parseFragment(html, context, ns, scripting)
                tracked = HtmlParser.parseFragmentWithSource(html, context, ns, scripting)
                streamed = HtmlParser.parseFragment(chunks, context, ns, scripting)
            }
            val expected = root.outerHtml()
            check(expected == tracked.root.outerHtml()) { "Source tracking changed tree" }
            check(expected == streamed.outerHtml()) {
                "Chunked input changed tree\n$expected\n${streamed.outerHtml()}"
            }
            var end = 0
            for (event in tracked.tokens) {
                val range = event.range
                check(end <= range.start && range.start < range.endExclusive && range.endExclusive <= html.length)
                check(tracked.tokenAt(range.start) === event)
                end = range.endExclusive
            }
            val seen = HashSet<HtmlNode>()
            val pending = ArrayDeque<HtmlParent>()
            pending.addLast(root)
            while (pending.isNotEmpty()) {
                val parent = pending.removeLast()
                var previous: HtmlNode? = null
                for (child in parent.childNodes) {
                    check(seen.add(child) && child.parent === parent)
                    check(child.previousSibling === previous)
                    check((if (previous == null) parent.firstChild else previous.nextSibling) === child)
                    if (child is HtmlElement) pending.addLast(child.content ?: child)
                    previous = child
                }
                check(previous === parent.lastChild && previous?.nextSibling == null)
            }
        } catch (error: Throwable) {
            throw AssertionError("case=$index context=$ns:$context scripting=$scripting input=[$html]", error)
        }
    }
}
