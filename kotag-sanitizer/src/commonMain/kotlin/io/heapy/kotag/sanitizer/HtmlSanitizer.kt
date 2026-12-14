package io.heapy.kotag.sanitizer

import io.heapy.kotag.HtmlNodeLimitException
import io.heapy.kotag.HtmlParser
import kotlin.jvm.JvmOverloads

/**
 * A reusable, immutable filter for HTML fragments in ordinary HTML body containers
 * such as div. Do not interpolate the result into attributes, scripts, CSS, templates,
 * foreign content or raw-text elements. Use a trusted HTTP(S) base and UTF-8.
 *
 * Without a policy the allowlist starts empty. A configuration block may call
 * [HtmlSanitizerBuilder.policy] before customizing a preset.
 */
public class HtmlSanitizer @JvmOverloads public constructor(
    policy: HtmlPolicy = HtmlPolicy.Custom,
    configure: HtmlSanitizerBuilder.() -> Unit = {},
) {
    private val rules = HtmlSanitizerBuilder(policy).apply(configure).build()

    /** Return a newly encoded fragment. Exceeding any budget fails without returning partial HTML. */
    public fun sanitize(html: String): String {
        if (html.length > rules.maxInputChars) throw HtmlSanitizationLimitException("input", rules.maxInputChars)
        var input = html
        // Filtering can remove a wrapper that previously affected HTML tree construction.
        // Settle such changes before returning. Safety comes from the fixed output grammar,
        // never from assuming that the browser agrees with the parser on an input tree.
        repeat(MAX_PASSES) {
            val root = try {
                HtmlParser.parseFragment(input, contextTag = "div", scriptingEnabled = true, maxNodes = rules.maxNodes)
            } catch (_: HtmlNodeLimitException) {
                throw HtmlSanitizationLimitException("nodes", rules.maxNodes)
            }
            val result = FragmentWriter(rules).write(root)
            if (result == input || '<' !in result) return result
            input = result
        }
        throw HtmlSanitizationLimitException("normalization passes", MAX_PASSES)
    }

    /** Finish filtering before the first write to the caller's destination. */
    public fun sanitizeTo(html: String, output: Appendable) {
        output.append(sanitize(html))
    }

    /**
     * Collect one complete fragment from an appendable-based renderer with the input
     * budget enforced as it writes. Raw markup can span several calls to append.
     */
    public fun sanitizeRendered(render: (Appendable) -> Unit): String {
        val buffer = LimitedBuffer("input", rules.maxInputChars)
        render(buffer)
        return sanitize(buffer.toString())
    }

    private companion object {
        const val MAX_PASSES = 4
    }
}

/** A resource limit was reached. Reject the input instead of falling back to the original HTML. */
public class HtmlSanitizationLimitException internal constructor(
    public val resource: String,
    public val maximum: Int,
) : IllegalStateException("HTML sanitization limit exceeded ($resource, $maximum)")
