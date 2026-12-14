package io.heapy.kotag.sanitizer.fixtures

import io.heapy.kotag.sanitizer.HtmlPolicy
import io.heapy.kotag.sanitizer.forEachSanitizerCase
import io.heapy.kotag.sanitizer.generatedCases
import java.io.File
import kotlin.io.encoding.Base64

internal fun main(args: Array<String>) {
    File(args.single()).bufferedWriter().use { out ->
        fun record(label: String, policy: HtmlPolicy, result: String) {
            out.appendLine(label + "\t" + policy.name + "\t" + Base64.encode(result.encodeToByteArray()))
        }
        forEachSanitizerCase(::record)
        generatedCases(10_000, ::record)
    }
}
