package io.heapy.kotag

import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals

internal class TokenizerConformanceTest {
    @Test
    fun html5libTokens() {
        var count = 0
        var errors = 0
        val failures = mutableListOf<String>()
        for ((file, text) in tokenizerFixtures()) {
            if (file == "xmlViolation.test") continue // optional XML infoset coercion
            val tests = Json.parseToJsonElement(text).jsonObject.getValue("tests").jsonArray
            for (test in tests.map { it.jsonObject }) {
                val states = test["initialStates"]?.jsonArray?.map { it.jsonPrimitive.content } ?: listOf("Data state")
                val doubleEscaped = test["doubleEscaped"]?.jsonPrimitive?.boolean == true
                val input = test.getValue("input").jsonPrimitive.content.unescape(doubleEscaped)
                val expected = test.getValue("output").unescape(doubleEscaped)
                for (state in states) {
                    count++
                    val mode = when (state) {
                        "Data state" -> TextMode.DATA
                        "RCDATA state" -> TextMode.RCDATA
                        "RAWTEXT state" -> TextMode.RAWTEXT
                        "PLAINTEXT state" -> TextMode.PLAINTEXT
                        "Script data state" -> TextMode.SCRIPT
                        "CDATA section state" -> TextMode.CDATA
                        else -> error(state)
                    }
                    if (mode == TextMode.DATA) verifyEventPaths(input, false, file + " " + test["description"])
                    val lastTag = test["lastStartTag"]?.jsonPrimitive?.content
                    val tracker = SourceTracker(input, Int.MAX_VALUE)
                    val actual = tokenize(Tokenizer(input, mode, lastTag, tracker))
                    val pieces = ChunkInput(input.chunked(1).iterator(), Int.MAX_VALUE)
                    val chunked = tokenize(Tokenizer("", mode, lastTag, chunks = pieces))
                    if (expected != chunked) {
                        failures += file + " " + test["description"] + " ($state, one-unit chunks)\n$expected != $chunked"
                    }
                    val expectedErrors = test["errors"]?.jsonArray?.map {
                        val e = it.jsonObject
                        Triple(e.getValue("code").jsonPrimitive.content, e.getValue("line").jsonPrimitive.int, e.getValue("col").jsonPrimitive.int)
                    }.orEmpty()
                    val reported = tracker.errors.map { Triple(it.code, it.position.line, it.position.column) }
                    errors += reported.size
                    if (expectedErrors != reported) {
                        failures += file + " " + test["description"] + " ($state) " + test["input"] + "\n$expectedErrors != $reported"
                    }
                    if (expected != actual || expected != tokenize(Tokenizer(input, mode, lastTag))) {
                        failures += file + " " + test["description"] + " ($state)\n$expected != $actual"
                    }
                }
            }
        }
        println("html5lib tokenizer: $count cases, $errors error reports, " + failures.size + " differences")
        assertEquals(7046, count)
        assertEquals(0, failures.size, failures.take(70).joinToString("\n"))
        assertEquals(2779, errors)
    }

    private fun String.unescape(doubleEscaped: Boolean): String =
        if (!doubleEscaped) this else Regex("""\\u([a-fA-F0-9]{4})""").replace(this) {
            it.groupValues[1].toInt(16).toChar().toString()
        }

    private fun JsonElement.unescape(enabled: Boolean): JsonElement = when {
        !enabled -> this
        this is JsonArray -> JsonArray(map { it.unescape(true) })
        this is JsonObject -> JsonObject(entries.associate { it.key.unescape(true) to it.value.unescape(true) })
        this is JsonPrimitive && isString -> JsonPrimitive(content.unescape(true))
        else -> this
    }

    private fun tokenize(tokenizer: Tokenizer): JsonArray = buildJsonArray {
        val text = StringBuilder()
        while (true) {
            val token = tokenizer.next()
            if (token is Characters) {
                text.append(token.data)
                continue
            }
            if (text.isNotEmpty()) {
                addJsonArray {
                    add("Character")
                    add(text.toString())
                }
                text.clear()
            }
            if (token == Eof) break
            addJsonArray {
                when (token) {
                    is StartTag -> {
                        add("StartTag")
                        add(token.name)
                        addJsonObject { token.attributes.forEach { (k, v) -> put(k, v) } }
                        if (token.selfClosing) add(true)
                    }
                    is EndTag -> {
                        add("EndTag")
                        add(token.name)
                    }
                    is Doctype -> {
                        add("DOCTYPE")
                        add(JsonPrimitive(token.name))
                        add(JsonPrimitive(token.publicId))
                        add(JsonPrimitive(token.systemId))
                        add(!token.forceQuirks)
                    }
                    is Comment -> {
                        add("Comment")
                        add(token.data)
                    }
                    is Instruction -> {
                        add("ProcessingInstruction")
                        add(token.target)
                        add(token.data)
                    }
                }
            }
        }
    }
}
