package io.heapy.kotag.benchmarks

import com.fleeksoft.ksoup.Ksoup
import io.heapy.kotag.HtmlParser
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

// Release-mode comparison for platforms without JMH. Alternate order within each pair
// to reduce warm-up and GC bias. Keep the final document reachable until the next sample.
private var sink: Any? = null

private fun sample(parse: () -> Any): Double {
    var count = 0
    val start = TimeSource.Monotonic.markNow()
    do {
        repeat(4) { sink = parse() }
        count += 4
    } while (start.elapsedNow() < 150.milliseconds)
    val nanos = start.elapsedNow().inWholeNanoseconds
    check(sink != null)
    return nanos.toDouble() / count / 1000.0
}

// Isolate preflight failures. A failed parse has no timing, and the other inputs still run.
private fun checkTree(block: () -> String): String = try {
    Pages.fingerprint(block())
} catch (error: Throwable) {
    "ERROR " + error.toString().replace(',', ' ').replace('\r', ' ').replace('\n', ' ').take(200)
}

private fun checkTrees(page: String, html: String): List<String> {
    val (tag, count) = Pages.expected(page)
    return listOf(
        checkTree {
            val doc = HtmlParser.parse(html)
            check(doc.getElementsByTagName(tag).size == count) { "Expected $count $tag elements" }
            doc.outerHtml()
        },
        checkTree {
            val doc = Ksoup.parse(html)
            check(doc.getElementsByTag(tag).size == count) { "Expected $count $tag elements" }
            doc.outerHtml()
        },
    )
}

fun main() {
    println("page,utf16_units,engine,median_us_per_doc,samples_us_per_doc,serialization")
    for (page in Pages.names) {
        val html = Pages.html(page)
        val engines = listOf("kotag", "ksoup")
        val parse = listOf({ HtmlParser.parse(html) }, { Ksoup.parse(html) })
        val fingerprints = checkTrees(page, html)
        val valid = fingerprints.map { !it.startsWith("ERROR ") }
        val samples = List(engines.size) { mutableListOf<Double>() }
        repeat(12) { round ->
            for (i in engines.indices) {
                val index = (i + round) % engines.size
                if (!valid[index]) continue
                val time = sample(parse[index])
                if (round >= 4) samples[index].add(time)
            }
        }
        engines.forEachIndexed { index, engine ->
            if (!valid[index]) {
                println("$page,${html.length},$engine,ERROR,,${fingerprints[index]}")
                return@forEachIndexed
            }
            val runs = samples[index].sorted()
            val median = (runs[3] + runs[4]) / 2
            val values = samples[index].joinToString(" ")
            println("$page,${html.length},$engine,$median,$values,${fingerprints[index]}")
        }
    }
}
