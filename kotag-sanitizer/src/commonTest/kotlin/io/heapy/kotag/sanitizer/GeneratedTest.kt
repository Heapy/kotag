package io.heapy.kotag.sanitizer

import kotlin.random.Random
import kotlin.test.Test

private val atoms = listOf(
    "<a>", "<a href='/article' id=note>", "<a href='#note' title='&quot;'>", "<a href='bad:sample'>",
    "</a>", "<b>", "</b>", "<strong>", "<i>", "</strong>", "</i>", "<span>", "</span>", "<hr>",
    "<p>", "</p>", "<div>", "</div>", "<br>", "<details open>", "<summary>", "</summary>", "</details>",
    "<li id=x>", "<ol>", "<ul>", "</li>", "</ol>", "</ul>", "<h1 id=note>", "</h1>", "<dl>", "<dt>", "<dd>",
    "<table>", "<caption>", "<thead>", "<tbody>", "<tr>", "<th>", "<td align=right>", "</td>", "</tr>", "</table>",
    "<pre>", "</pre>", "<code class=language-kotlin>", "</code>", "<custom>", "</custom>", "<button>", "</button>",
    "<form>", "</form>", "<template>", "</template>", "<svg>", "<foreignObject>", "</foreignObject>", "</svg>",
    "<math>", "<mtext>", "</mtext>", "</math>", "<noscript>", "</noscript>", "<select>", "</select>", "<option>",
    "<style>", "</style>", "<title>", "</title>", "<script>", "</script>", "<textarea>", "</textarea>",
    "<img src=local alt='a&amp;b'>", "<img alt='&lt;example&gt;'>", "<input type=checkbox checked disabled>",
    "<!--hey-->", "<!--", "-->", "<?pi x?>", "<!", "<", ">", "\"", "'", "=", "a", " title='x'", "&lt;",
    "&#13;", "&amp;", "&", "&#x1f642;", "text", "🌱", " ", "\r", "\n", "\t", "\u0000",
)

internal fun generatedCases(count: Int, visit: (String, HtmlPolicy, String) -> Unit) {
    val random = Random(0x71de)
    val policies = listOf(HtmlPolicy.GitHub, HtmlPolicy.Markdown, HtmlPolicy.Basic, HtmlPolicy.PlainText)
    val sanitizers = policies.associateWith { HtmlSanitizer(it) }
    repeat(count) { index ->
        val input = buildString {
            repeat(random.nextInt(1, 45)) { append(atoms.random(random)) }
        }
        val policy = if (index % 2 == 0) HtmlPolicy.GitHub else policies.random(random)
        val sanitizer = sanitizers.getValue(policy)
        val label = "generated/$index/$policy"
        try {
            val result = sanitizer.sanitize(input)
            check(result == sanitizer.sanitize(result)) { "Unstable output" }
            visit(label, policy, result)
        } catch (e: Exception) {
            throw AssertionError("$label (input $input)", e)
        }
    }
}

class GeneratedTest {
    @Test
    fun generatedTreesAndUrlValuesRespectTheSelectedPreset() {
        generatedCases(512) { label, policy, output -> verifyOutput(policy, output, label) }
    }
}
