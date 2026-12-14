package io.heapy.kotag.sanitizer

internal fun main(args: Array<String>) {
    val count = args.single().toInt()
    require(count > 0) { "Expected a positive stressCases count" }
    generatedCases(count) { label, policy, output -> verifyOutput(policy, output, label) }
    println("Checked $count generated sanitizer cases")
}
