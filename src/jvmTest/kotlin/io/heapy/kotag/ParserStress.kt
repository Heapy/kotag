package io.heapy.kotag

internal fun main(args: Array<String>) {
    val count = args.single().toInt()
    require(count > 0) { "Expected a positive stressCases count" }
    checkGeneratedMarkup(count)
    println("Checked $count generated documents and contextual fragments")
}
