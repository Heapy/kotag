package io.heapy.kotag.sanitizer

import kotlin.test.Test
import kotlin.test.assertEquals

internal fun forEachSanitizerCase(checkResult: (String, HtmlPolicy, String) -> Unit) {
    fun checkInputs(source: String, examples: List<String>, policy: HtmlPolicy) {
        val sanitizer = HtmlSanitizer(policy)
        for ((index, input) in examples.withIndex()) {
            val label = "$source/$index/$policy"
            val result = sanitizer.sanitize(input)
            check(result == sanitizer.sanitize(result)) { "$label changed on subsequent sanitization" }
            checkResult(label, policy, result)
        }
    }

    val inputs = listOf("dompurify" to purifyInputs(), "sanitizer" to sanitizerInputs(), "tree" to treeInputs())
    for (policy in listOf(HtmlPolicy.PlainText, HtmlPolicy.Basic, HtmlPolicy.Markdown, HtmlPolicy.GitHub)) {
        for ((source, examples) in inputs) checkInputs(source, examples, policy)
    }
    checkInputs("spec", commonMarkHtml(), HtmlPolicy.Markdown)
    checkInputs("java", commonMarkJavaHtml(), HtmlPolicy.Markdown)
    checkInputs("gfm", gfmHtml(), HtmlPolicy.GitHub)
}

class SanitizerCorpusTest {
    @Test
    fun pinnedInputsRespectEachPolicy() {
        var count = 0
        forEachSanitizerCase { label, policy, result ->
            verifyOutput(policy, result, label)
            count++
        }
        assertEquals(4 * (223 + 227 + 1967) + 655 + 652 + 672, count)
    }
}
