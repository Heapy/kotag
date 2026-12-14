package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals

internal class TreeConformanceTest {
    @Test
    fun webPlatformTrees() {
        var count = 0
        val failures = mutableListOf<String>()
        val separator = Regex("""\n\n(?=#(?:description|data)\n)""")
        for ((file, text) in treeFixtures()) {
            if (file.startsWith("scripted_")) continue // scripts mutate the DOM
            val tests = text.trimEnd('\n').split(separator)
            for ((index, test) in tests.withIndex()) {
                val input = test.substringAfter("#data\n").substringBefore("#errors\n").removeSuffix("\n")
                val options = test.substringAfter("\n#errors\n").substringBefore("#document\n")
                val context = options.substringAfter("#document-fragment\n", "").substringBefore('\n')
                val expected = test.substringAfter("#document\n", "").trimEnd('\n')
                val modes = when {
                    "#script-off" in options -> listOf(false)
                    "#script-on" in options -> listOf(true)
                    else -> listOf(true, false)
                }
                for (scripting in modes) {
                    count++
                    val label = file + " #" + (index + 1) + " context=[$context] scripting=$scripting input=[$input]"
                    val actual = try {
                        verifyEventPaths(input, scripting, label)
                        val regular = dump(parse(input, context, scripting))
                        val tracked = dump(parse(input, context, scripting, tracked = true))
                        assertEquals(regular, tracked, "Source tracking changed tree: $label")
                        val streamed = dump(parse(input, context, scripting, chunks = input.chunked(1).asSequence()))
                        assertEquals(regular, streamed, "Chunked input changed tree: $label")
                        regular
                    } catch (e: Exception) {
                        throw AssertionError(label, e)
                    }
                    if (actual != expected) {
                        failures += "$label\nEXPECTED\n$expected\nACTUAL\n$actual\n"
                    }
                }
            }
        }
        println("Web Platform Tests tree construction: $count cases, " + failures.size + " differences")
        assertEquals(3898, count)
        assertEquals(0, failures.size, failures.take(30).joinToString("\n"))
    }

    private fun parse(
        input: String, context: String, scripting: Boolean, tracked: Boolean = false, chunks: Sequence<String>? = null,
    ): HtmlParent {
        if (context.isEmpty()) return when {
            chunks != null -> HtmlParser.parse(chunks, scripting)
            tracked -> HtmlParser.parseWithSource(input, scripting).verifySpans()
            else -> HtmlParser.parse(input, scripting)
        }
        val namespace = when (context.substringBefore(' ', "")) {
            "svg" -> Namespace.SVG
            "math" -> Namespace.MATHML
            else -> Namespace.HTML
        }
        val tag = context.substringAfter(' ')
        return when {
            chunks != null -> HtmlParser.parseFragment(chunks, tag, namespace, scripting)
            tracked -> HtmlParser.parseFragmentWithSource(input, tag, namespace, scripting).verifySpans()
            else -> HtmlParser.parseFragment(input, tag, namespace, scripting)
        }
    }

    private fun dump(root: HtmlParent): String = buildString {
        fun line(depth: Int, data: String) {
            if (isNotEmpty()) append('\n')
            append("| ").append("  ".repeat(depth)).append(data)
        }
        fun visit(node: HtmlNode, depth: Int) {
            when (node) {
                is HtmlText -> line(depth, "\"" + node.data + "\"")
                is HtmlComment -> line(depth, "<!-- " + node.data + " -->")
                is HtmlProcessingInstruction -> line(depth, "<?" + node.target + " " + node.data + "?>")
                is HtmlDocumentType -> {
                    val ids = if (node.publicId.isNullOrEmpty() && node.systemId.isNullOrEmpty()) "" else
                        " \"" + node.publicId.orEmpty() + "\" \"" + node.systemId.orEmpty() + "\""
                    line(depth, "<!DOCTYPE " + node.name + ids + ">")
                }
                is HtmlElement -> {
                    val prefix = when (node.namespace) {
                        Namespace.HTML -> ""
                        Namespace.SVG -> "svg "
                        Namespace.MATHML -> "math "
                    }
                    line(depth, "<" + prefix + node.tagName + ">")
                    val attributes = node.attributes.mapKeys { (key, _) ->
                        val ns = node.attributeNamespace(key)
                        if (ns == null) key else ns.name.lowercase() + " " + key.substringAfter(':')
                    }
                    for ((key, value) in attributes.entries.sortedBy { it.key }) line(depth + 1, "$key=\"$value\"")
                    node.content?.let {
                        line(depth + 1, "content")
                        for (child in it.childNodes) visit(child, depth + 2)
                    }
                    for (child in node.childNodes) visit(child, depth + 1)
                }
                else -> error("Only the root can be a document or fragment")
            }
        }
        for (child in root.childNodes) visit(child, 0)
    }
}
