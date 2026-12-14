package io.heapy.kotag

/**
 * Synchronous, source-order callbacks for low-allocation extraction. Override only the
 * events of interest. Return false to stop before requesting another token. Attribute maps
 * and strings are safe to retain. These callbacks never imply missing tags or close elements.
 */
public interface HtmlTokenHandler {
    public fun onStartTag(name: String, attributes: Map<String, String>, selfClosing: Boolean): Boolean = true
    public fun onEndTag(name: String): Boolean = true
    public fun onText(data: String): Boolean = true
    public fun onComment(data: String): Boolean = true
    public fun onProcessingInstruction(target: String, data: String): Boolean = true
    public fun onDoctype(name: String?, publicId: String?, systemId: String?, forceQuirks: Boolean): Boolean = true
}

internal fun TokenStream.scan(handler: HtmlTokenHandler): Boolean {
    while (true) {
        val more = when (val t = next()) {
            is StartTag -> handler.onStartTag(t.name, t.attributes, t.selfClosing)
            is EndTag -> handler.onEndTag(t.name)
            is Characters -> handler.onText(t.data)
            is Comment -> handler.onComment(t.data)
            is Instruction -> handler.onProcessingInstruction(t.target, t.data)
            is Doctype -> handler.onDoctype(t.name, t.publicId, t.systemId, t.forceQuirks)
            Eof -> return true
        }
        if (!more) return false
    }
}
