package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals

internal class HtmlInputTest {
    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun checkEverySplit(data: ByteArray, expected: String) {
        assertEquals(expected, HtmlInput.utf8(data))
        for (split in 0..data.size) {
            val pieces = sequenceOf(data.copyOfRange(0, split), byteArrayOf(), data.copyOfRange(split, data.size))
            assertEquals(expected, HtmlInput.utf8(pieces).joinToString(""), "split at $split")
        }
        val singleBytes = data.asSequence().map { byteArrayOf(it) }
        assertEquals(expected, HtmlInput.utf8(singleBytes).joinToString(""))
    }

    @Test
    fun bomAndEveryLengthOfScalarValue() {
        val text = "<p id='原'>£é — 🌞 &amp; 世界</p>"
        val data = ("\ufeff" + text).encodeToByteArray()
        checkEverySplit(data, text)
        checkEverySplit("\ufeff\ufeffA\ufeff".encodeToByteArray(), "\ufeffA\ufeff")
        checkEverySplit(byteArrayOf(), "")
        checkEverySplit(bytes(0xf4, 0x8f, 0xbf, 0xbf), "\udbff\udfff")
        val page = HtmlParser.parse(HtmlInput.utf8(data.asSequence().map { byteArrayOf(it) }))
        assertEquals("£é — 🌞 & 世界", page.querySelector("#原")!!.textContent)
    }

    @Test
    fun everyUnicodeScalarDecodesWholeAndAcrossChunkBoundaries() {
        // Work in small batches to bound memory, including on Wasm and native targets.
        // A non-BOM prefix keeps U+FEFF in the text. No surrogate is a scalar on its own.
        var count = 0
        for (start in 0..0x10ffff step 1024) {
            if (start in 0xd800..0xdfff) continue
            val expected = buildString {
                append('x')
                for (cp in start until start + 1024) {
                    if (cp <= 0xffff) append(cp.toChar())
                    else {
                        val value = cp - 0x10000
                        append((0xd800 + (value ushr 10)).toChar())
                        append((0xdc00 + (value and 1023)).toChar())
                    }
                    count++
                }
            }
            val encoded = expected.encodeToByteArray(throwOnInvalidSequence = true)
            assertEquals(expected, HtmlInput.utf8(encoded), "whole batch at $start")
            val split = (encoded.indices step 127).asSequence().map {
                encoded.copyOfRange(it, minOf(it + 127, encoded.size))
            }
            assertEquals(expected, HtmlInput.utf8(split).joinToString(""), "split batch at $start")
        }
        assertEquals(1_112_064, count)
    }

    @Test
    fun utf8ReplacementAndReconsumption() {
        checkEverySplit(bytes(0x00, 0xfe, 0xff), "\u0000��")
        checkEverySplit(bytes(0x80), "�")
        checkEverySplit(bytes(0xc0, 0x80), "��")
        checkEverySplit(bytes(0xf0, 0x90, 0x80), "�")
        checkEverySplit(bytes(0xf0, 0x80, 0x80), "���")
        checkEverySplit(bytes(0xef, 0xbb), "�")
        checkEverySplit(bytes(0xe0, 0x80, 0x80), "���")
        checkEverySplit(bytes(0xed, 0xa0, 0x80), "���")
        checkEverySplit(bytes(0xf4, 0x90, 0x80, 0x80), "����")
        checkEverySplit(bytes(0xe0, 0xa0, 0x80, 0xed, 0x9f, 0xbf), "\u0800\ud7ff")
        checkEverySplit(bytes(0xe2, 0x82, 0x3c, 0x70, 0x3e), "�<p>")
        checkEverySplit(bytes(0xc2, 0xef, 0xbb, 0xbf), "�\ufeff")
    }

    @Test
    fun truncatedAndInterruptedSequencesAroundEndOfInput() {
        // WPT encoding/textdecoder-eof.any.js. Also vary all boundaries and empty chunks.
        checkEverySplit(bytes(0xf0), "�")
        checkEverySplit(bytes(0xf0, 0x9f), "�")
        checkEverySplit(bytes(0xf0, 0x9f, 0x92), "�")
        checkEverySplit(bytes(0xf0, 0x9f, 0x41), "�A")
        checkEverySplit(bytes(0xf0, 0x41, 0x42), "�AB")
        checkEverySplit(bytes(0xf0, 0x41, 0xf0), "�A�")
        checkEverySplit(bytes(0xf0, 0x8f, 0x92), "���")
        checkEverySplit(bytes(0xf0, 0xc2, 0x80, 0x2a), "�\u0080*")
    }

    @Test
    fun streamingDecodingDoesNotForceTheRemainder() {
        val source = sequence {
            yield(bytes(0xef))
            yield(bytes(0xbb, 0xbf, 0x3c, 0x70, 0x3e, 0xf0))
            error("Read after complete token")
        }
        val tag = HtmlParser.tokens(HtmlInput.utf8(source)).first()
        assertEquals(HtmlToken.StartTag("p", emptyMap(), false), tag)
    }
}
