package io.heapy.kotag

/** Verify that a stream can exceed a single JVM string, with a heap smaller than the input. */
internal object StreamStress {
    @JvmStatic
    fun main(args: Array<String>) {
        val mebibytes = args.single().toInt()
        require(mebibytes > 0) { "Expected a positive streamMiB" }
        val url = "/news?src=x&y=1"
        val text = "World 🌍 — Zażółć 世界 & end"
        val row = """<a href="/news?src=x&amp;y=1" class="link">World 🌍 — Zażółć 世界 &amp; end</a>""" + "\r\n"
        // A prime chunk size drifts across references, attribute names, scalars and CRLF.
        // Reuse a small block of bytes. Each UTF-8 decoding pass produces fresh strings.
        val rowsPerBlock = 257
        val bytes = row.repeat(rowsPerBlock).encodeToByteArray()
        val pieces = bytes.asList().chunked(4093) { it.toByteArray() }
        val blocks = (mebibytes * 1024L * 1024 + bytes.size - 1) / bytes.size
        val input = sequence {
            var block = 0L
            while (block++ < blocks) yieldAll(pieces)
        }

        val handler = object : HtmlTokenHandler {
            var links = 0L
            var lines = 0L
            var inside = false
            var position = 0

            override fun onStartTag(name: String, attributes: Map<String, String>, selfClosing: Boolean): Boolean {
                check(!inside && position == 0 && links == lines)
                check(name == "a" && !selfClosing && attributes["href"] == url && attributes["class"] == "link")
                inside = true
                return true
            }

            override fun onText(data: String): Boolean {
                for (unit in data) {
                    if (inside) {
                        check(text[position++] == unit)
                    } else {
                        check(unit == '\n' && links == lines + 1)
                        lines++
                    }
                }
                return true
            }

            override fun onEndTag(name: String): Boolean {
                check(inside && position == text.length && name == "a")
                inside = false
                position = 0
                links++
                return true
            }
        }
        check(HtmlParser.scan(HtmlInput.utf8(input), handler, maxTokenChars = 256))
        val expected = blocks * rowsPerBlock
        check(!handler.inside && handler.links == expected && handler.lines == expected)
        val units = expected * (row.length - 1) // CRLF is normalized to LF.
        println("Checked $expected links, " + blocks * bytes.size + " UTF-8 bytes and $units normalized UTF-16 units")
        println("Maximum JVM heap in bytes: " + Runtime.getRuntime().maxMemory())
    }
}
