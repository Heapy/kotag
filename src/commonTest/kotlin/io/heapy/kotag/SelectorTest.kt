package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class SelectorTestSuite {
    private val page = HtmlParser.parse(
        """<!doctype html><main id="shop">
            <section id="one" class="shelf"><h2>News</h2>
              <article id="a" class="card sale"><a href="/news/1">One</a></article>
              <!-- separator --><article id="b" class="card"><a href="/news/2">Two</a></article>
              <article id="c" class="card sale"><span>Sold</span></article>
            </section>
            <section id="two" class="shelf"><p id="later">Later</p></section>
            <template><article id="hidden">Other document</article></template>
        </main>""",
    )

    private fun HtmlParent.ids(selector: String): List<String> = querySelectorAll(selector).map { it["id"].orEmpty() }

    @Test
    fun compilationScopeAndDocumentOrder() {
        val query = HtmlSelector.compile("article.sale, #a, #b")
        assertEquals(listOf("a", "b", "c"), page.querySelectorAll(query).map { it["id"] })
        val shelf = page.getElementById("one")!!
        assertSame(page.querySelector(query), shelf.select(query).first())
        assertSame(shelf, shelf.closest("section"))
        assertNull(shelf.querySelector("section"))
        assertEquals(listOf("a", "b", "c"), shelf.ids(":scope > article"))
        assertEquals(listOf("a", "b", "c"), shelf.ids("main > .shelf > article"))
        assertEquals(listOf("b", "c"), shelf.ids(".card + article"))
        assertEquals(listOf("c"), shelf.ids("#a ~ .sale"))
        assertEquals(listOf("later"), page.getElementById("two")!!.ids("#one + section p"))
        assertTrue(shelf.matches(":scope#one"))
        assertSame(shelf, shelf.querySelector("a")!!.closest("main .shelf"))
        assertSame(page.documentElement, page.querySelector(":root:scope"))
        assertNull(page.querySelector("#hidden"))
        assertEquals(listOf("hidden"), page.querySelector("template")!!.content!!.ids("article"))
        val other = HtmlParser.parseFragment("<article class=sale id=d>")
        assertEquals("d", other.querySelector(query)?.get("id"))
    }

    @Test
    fun filtersAndRelativeSelectors() {
        assertEquals(listOf("a", "b"), page.ids(".card:has(> a[href^='/news/'])"))
        assertEquals(listOf("a"), page.ids("article:has(+ .card a)"))
        assertEquals(listOf("a", "b"), page.ids("article:has(~ article > span)"))
        assertEquals(listOf("one"), page.ids("section:has(.missing, + section p)"))
        assertEquals(listOf("two"), page.ids("section:not(:has(> article))"))
        assertEquals(listOf("a", "c"), page.ids("article:is(.sale, :unsupported)"))
        assertEquals(listOf("a", "c"), page.ids("article:where(.sale, #other):not(.old, .draft)"))
        assertEquals(emptyList(), page.ids("article:is(:bogus(), #3)"))
        assertEquals(listOf("c"), page.ids(".card:nth-child(2 of .sale)"))
        assertEquals(listOf("b", "c"), page.ids("article:nth-last-child(-n + 2 of .card, .extra)"))
        assertEquals(listOf("a", "c"), page.ids("article:nth-of-type(2n - 1)"))
        assertEquals(listOf("a"), page.ids("article:nth-last-of-type(3n)"))
        assertEquals(listOf("b"), page.ids("article:nth-child(odd)"))
    }

    @Test
    fun escapesAttributeOperatorsAndCase() {
        val doc = HtmlParser.parse(
            """<!doctype html><INPUT id="1:🌍" data-title="Ab c-d" type="ChEcKbOx" class="ab É">
                <svg><linearGradient id="shape" viewBox="1" xlink:href="#g"/></svg>""",
        )
        val input = doc.querySelector("#\\31 \\:\\1F30D ")!!
        assertTrue(input.matches("INPUT.ab"))
        assertFalse(input.matches("input.AB"))
        assertTrue(input.matches("[TYPE=checkbox][type=ChEcKbOx s]"))
        assertFalse(input.matches("[type=checkbox s]"))
        assertTrue(input.matches("[DATA-title~='C-d' i][data-title$='-d'][data-title*='B C' i]"))
        assertFalse(input.matches("[data-title*='']"))
        assertFalse(input.matches("[class~='é' i]"))
        assertTrue(input.matches("[data-title^='A\\62 '][id='1\\:🌍']"))
        assertTrue(input.matches("input/**/.ab"))
        assertTrue(input.matches("[data-title='Ab " + "\\" + "\r\nc-d']"))
        assertEquals("shape", doc.querySelector("*|linearGradient[viewBox][*|href]")?.get("id"))
        assertNull(doc.querySelector("lineargradient, [viewbox], [href], [xlink\\:href]"))
        val quirky = HtmlParser.parse("<p id=Foo class='Bar'>")
        assertTrue(quirky.body.children.single().matches("#foo.bar"))
        assertNull(quirky.querySelector("[id=foo], [class=bar]"))
    }

    @Test
    fun formStateLanguageAndStructuralEmptiness() {
        val fragment = HtmlParser.parseFragment(
            """<fieldset disabled lang='en-US'><legend><input id=a></legend><legend><input id=b></legend>
                <input id=c type=checkbox checked><input id=d type=text checked></fieldset>
                <select><option disabled>A<option id=e>B</select>
                <select multiple><option id=f selected>F<option id=g selected>G</select>
                <p id=h><!--x--></p><p id=i> </p>""",
        )
        assertEquals(listOf("a"), fragment.ids("input:enabled:lang(fr, en)"))
        assertEquals(listOf("b", "c", "d"), fragment.ids("input:disabled"))
        assertEquals(listOf("c", "e", "f", "g"), fragment.ids(":checked"))
        assertEquals(listOf("h"), fragment.ids("p:empty"))
    }

    @Test
    fun rejectsInvalidOrUnsupportedSelectorsWithLocations() {
        for (invalid in listOf(
            "", ",", "article,", "[name=10]", "#0", "p >> q", ":has()", ":not(div,)",
            ":has(:has(input))", ":nth-child(+)", ":nth-of-type(1 of div)", ":nth-child(2 n+1)",
            ":nth-child(2noffset)", "color:unknown", "a::unknown", "[x=y z]", "svg|a",
            ":not(".repeat(200) + ".a" + ")".repeat(200), "a ".repeat(500),
        )) {
            val e = assertFailsWith<HtmlSelectorException>(invalid) { page.querySelector(invalid) }
            assertTrue(e.offset in 0..invalid.length)
        }
    }

    @Test
    fun largePositionCoefficientsClampWithoutWrappingTheRankDifference() {
        val list = HtmlParser.parseFragment("<ul><li id=a><li id=b><li id=c></ul>")
        val huge = "9".repeat(200)
        assertEquals(emptyList(), list.ids("li:nth-child($huge)"))
        assertEquals(listOf("b"), list.ids("li:nth-child(" + huge + "n+2)"))
        assertEquals(listOf("b"), list.ids("li:nth-last-child(-" + huge + "n+2)"))
        // INT_MAX is odd, INT_MIN is even. Clamping before taking the difference matters.
        assertEquals(listOf("a", "c"), list.ids("li:nth-child(-2n+$huge)"))
        assertEquals(listOf("b"), list.ids("li:nth-child(2n-$huge)"))
        assertEquals(listOf("a"), list.ids("li:nth-child(3n-2147483648 of li)"))
        assertEquals(listOf("a"), list.ids("li:nth-child(" + "0".repeat(80) + "1)"))
    }

    @Test
    fun filteredRanksShareWorkEvenOnShortSiblingLists() {
        val root = HtmlParser.parseFragment("<ul>" + "<li>x".repeat(16) + "</ul>")
        val filter = ":nth-child(n of ".repeat(20) + "li" + ")".repeat(20)
        assertEquals(16, root.querySelectorAll(filter).size)
        assertEquals(8, root.querySelectorAll(":nth-last-child(even of $filter)").size)
    }

    @Test
    fun interleaveQueryIteratorsOnDifferentRootsAndResumeEachIndependently() {
        val selector = HtmlSelector.compile(":scope > li:nth-child(odd of :has(a))")
        val doc = HtmlParser.parseFragment(
            "<ul><li id=a><a></a><li id=b><a></a><li><li id=c><a></a></ul>" +
                "<ol><li><li id=x><a></a><li id=y><a></a><li id=z><a></a></ol>",
        )
        val list = doc.children.first().select(selector)
        val left = list.iterator()
        val right = doc.children.last().select(selector).iterator()
        assertEquals("a", left.next()["id"])
        assertEquals("x", right.next()["id"])
        assertEquals(listOf("a", "c"), list.map { it["id"] }.toList())
        assertEquals("z", right.next()["id"])
        assertEquals("c", left.next()["id"])
        assertFalse(right.hasNext())
        assertFalse(left.hasNext())
    }

    @Test
    fun wideListsAndDeepNesting() {
        val list = HtmlParser.parseFragment("<ol>" + "<li>x<!--x-->".repeat(5000) + "</ol>")
        assertEquals(2500, list.querySelectorAll("li:nth-child(even)").size)
        assertEquals(2500, list.querySelectorAll("li:nth-last-of-type(2n+1)").size)
        assertEquals(4999, list.querySelectorAll("li:has(~ li)").size)
        assertNull(list.querySelector(".missing ~ li"))
        val deep = HtmlParser.parseFragment("<div>".repeat(5000) + "<span>leaf")
        assertEquals(5000, deep.querySelectorAll("div:has(span)").size)
        assertNull(deep.querySelector("aside div div div"))
        assertEquals("leaf", deep.querySelector("div div > div span")!!.textContent)
    }
}
