package io.heapy.kotag

/** Normalize adjacent character tokens so transport boundaries do not affect comparisons. */
internal fun Sequence<HtmlToken>.coalesce(): List<HtmlToken> {
    val result = mutableListOf<HtmlToken>()
    val text = StringBuilder()
    fun flush() {
        if (text.isNotEmpty()) {
            result.add(HtmlToken.Text(text.toString()))
            text.clear()
        }
    }
    for (event in this) {
        if (event is HtmlToken.Text) text.append(event.data) else {
            flush()
            result.add(event)
        }
    }
    flush()
    return result
}

internal class EventCapture : HtmlTokenHandler {
    val events = mutableListOf<HtmlToken>()
    override fun onStartTag(name: String, attributes: Map<String, String>, selfClosing: Boolean) =
        events.add(HtmlToken.StartTag(name, attributes, selfClosing))
    override fun onEndTag(name: String) = events.add(HtmlToken.EndTag(name))
    override fun onText(data: String) = events.add(HtmlToken.Text(data))
    override fun onComment(data: String) = events.add(HtmlToken.Comment(data))
    override fun onProcessingInstruction(target: String, data: String) =
        events.add(HtmlToken.ProcessingInstruction(target, data))
    override fun onDoctype(name: String?, publicId: String?, systemId: String?, forceQuirks: Boolean) =
        events.add(HtmlToken.Doctype(name, publicId, systemId, forceQuirks))
}
