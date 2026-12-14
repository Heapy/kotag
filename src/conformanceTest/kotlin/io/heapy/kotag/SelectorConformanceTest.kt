package io.heapy.kotag

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

internal class SelectorConformanceTest {
    @Test
    fun additionalCssSelectorsAndStaticFormControls() {
        val fixtures = selectorFixtures().toMap()
        val documents = mutableMapOf<String, HtmlDocument>()
        val cases = Json.parseToJsonElement(fixtures.getValue("extra-queries.json")).jsonArray
        for (case in cases) {
            val item = case.jsonObject
            val file = item.getValue("file").jsonPrimitive.content
            val doc = documents.getOrPut(file) { HtmlParser.parse(fixtures.getValue(file)) }
            val scope = item["root"]?.let { checkNotNull(doc.getElementById(it.jsonPrimitive.content)) }
            val root = scope ?: doc
            val css = item.getValue("selector").jsonPrimitive.content
            val expected = item.getValue("expect").jsonArray.map { it.jsonPrimitive.content }
            fun selected(query: String) = root.querySelectorAll(query).map { it["id"] }
            val label = "$file $case"
            when (val op = item.getValue("op").jsonPrimitive.content) {
                "test_selector_all" -> assertEquals(expected, selected(css), label)
                "sorted_ids" -> assertEquals(expected.sorted(), selected(css).map { checkNotNull(it) }.sorted(), label)
                "compare_selector_all" -> assertEquals(selected(expected.single()), selected(css), label)
                "test_selector" -> assertEquals(expected.single(), root.querySelector(css)?.get("id"), label)
                "test_matches" -> assertEquals(expected.single().toBooleanStrict(), scope!!.matches(css), label)
                "test_closest" -> assertEquals(
                    expected.single().takeIf { it.isNotEmpty() }?.let { checkNotNull(doc.getElementById(it)) },
                    scope!!.closest(css),
                    label,
                )
                else -> error(op)
            }
        }
        // The hidden-input WPT asserts styles. Check the two selectors behind its
        // initial computed style directly, before its script changes the input type.
        val hidden = HtmlParser.parse(fixtures.getValue("required-optional-hidden.html")).getElementById("hiddenInput")!!
        assertEquals(false, hidden.matches(":required"))
        assertEquals(true, hidden.matches(":optional"))
        println("Web Platform Tests selectors: " + cases.size + " CSS and form-state assertions and 2 adapted style checks")
        assertEquals(177, cases.size)
    }

    @Test
    fun staticHtmlQueries() {
        val fixtures = selectorFixtures().toMap()
        val html = fixtures.getValue("ParentNode-querySelector-All-content.html")
        val doc = HtmlParser.parse(html)
        val element = doc.getElementById("root")!!
        val fragment = HtmlParser.parseFragment(element.outerHtml())
        val tests = Json.parseToJsonElement(fixtures.getValue("queries.json")).jsonArray
        val failures = mutableListOf<String>()
        for (entry in tests) {
            val test = entry.jsonObject
            val css = test.getValue("selector").jsonPrimitive.content
            val context = test["context"]?.jsonPrimitive?.content
            try {
                val selector = HtmlSelector.compile(css)
                val root = when (context) {
                    null -> {
                        failures += "Accepted invalid CSS [$css]"
                        continue
                    }
                    "document" -> doc
                    "element" -> element
                    "fragment" -> fragment
                    else -> error(context)
                }
                val expected = test.getValue("expect").jsonArray.map { it.jsonPrimitive.content }
                val matches = root.querySelectorAll(selector)
                val actual = matches.map { it["id"] }
                if (actual != expected) failures += "$context [$css] expected $expected, got $actual"
                if (root.querySelector(selector) !== matches.firstOrNull()) failures += "$context [$css] first"
                if (matches != root.select(selector).toList()) failures += "$context [$css] lazy"
                if (matches.any { !it.matches(selector) }) failures += "$context [$css] element matching"
            } catch (e: HtmlSelectorException) {
                if (context != null) failures += "$context [$css] $e"
            }
        }
        println("Web Platform Tests selectors: " + tests.size + " cases, " + failures.size + " differences")
        assertEquals(615, tests.size)
        assertEquals(0, failures.size, failures.take(30).joinToString("\n"))
    }
}
