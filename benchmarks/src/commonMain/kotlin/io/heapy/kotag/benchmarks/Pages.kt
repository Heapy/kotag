package io.heapy.kotag.benchmarks

/** Shared, deterministic page shapes. Generation is never part of a timed operation. */
object Pages {
    // Length and FNV-1a over UTF-16 units for a cheap drift check within an engine.
    // Different DOM libraries intentionally serialize differently. Compare their trees separately.
    fun fingerprint(serialized: String): String {
        var hash = 0xcbf29ce484222325uL
        for (c in serialized) hash = (hash xor c.code.toULong()) * 1099511628211uL
        return serialized.length.toString() + "-" + hash.toString(16)
    }

    val names = listOf(
        "small", "articles", "table", "recovery", "text", "entities", "mixed",
        "cern", "servo", "github", "xwiki", "yahoo", "wiki", "rfc9110",
    )

    // Check an element count outside the timed section on every platform.
    fun expected(page: String): Pair<String, Int> = when (page) {
        "small" -> "p" to 1
        "articles" -> "article" to 250
        "table" -> "td" to 3000
        "recovery" -> "td" to 400
        "text" -> "script" to 1
        "entities" -> "p" to 500
        "mixed" -> "a" to 180
        "cern" -> "a" to 32
        "servo" -> "a" to 58
        "github" -> "a" to 99
        "xwiki" -> "a" to 80
        "yahoo" -> "a" to 245
        "wiki" -> "a" to 1604
        "rfc9110" -> "a" to 5430
        else -> error("Missing preflight check for $page")
    }

    fun html(name: String): String = recordedPage(name) ?: buildString {
        append("<!doctype html><html lang=en><head><title>Results</title></head><body>")
        when (name) {
            "small" -> append("<p id=one>Visit <a href='/next'>Kotlin &amp; HTML</a>.</p>")
            "articles" -> repeat(250) { i ->
                append("<article id='story-$i' class='card news' data-rank='$i'>")
                append("<h2><a href='/read/$i?ref=rss&amp;page=2'>Story $i</a></h2>")
                append("<p>City news, <em>updates</em> and a short summary.</p>")
                append("<img loading=lazy alt='' width=240 src='/media/$i.jpg'></article>\n")
            }
            "table" -> {
                append("<table>")
                repeat(1000) { i -> append("<tr><th>$i<td>Value<td>${i * 3}<td>Pending") }
                append("</table>")
            }
            "recovery" -> repeat(200) { i ->
                append("<div><p><b>Issue $i<i>!</b> test</i><table>outside<tr><td>x<td>y</table></div>")
            }
            "text" -> {
                append("<pre>")
                repeat(4096) { append("A long line of prose with only an occasional markup boundary.\n") }
                append("</pre><script>")
                repeat(1024) { append("if (a < b) results.push('<b>item</b>');\n") }
                append("</script>")
            }
            "entities" -> repeat(500) {
                append("<p title='A &quot;quote&quot;'>Zażółć 日本語 &lt; &#x1F320; &amp; &copy; &euro;</p>\n")
            }
            "mixed" -> {
                // Mostly unique values and custom tags, interleaved with foreign content.
                repeat(180) { i ->
                    val key = (i * 81281 + 127).toString(16)
                    append("<news-item id='item-$key' data-label='Zażółć $key' lang='pl'>")
                    append("<h3><a href='/story/$key?date=$i'>未来の都市 $i 🌆</a></h3>")
                    append("<svg viewBox='0 0 32 32'><path d='M0 0 L$i 32'/></svg>")
                    append("<ul><li>$key pierwsza<li>друга $i<li>測試 $key</ul>")
                    append("<p>Read $i of 180. A value of &#${3000 + i}; was recorded in $key.</p></news-item>\r\n")
                }
            }
            else -> error("Unknown page $name")
        }
        append("</body></html>")
    }
}
