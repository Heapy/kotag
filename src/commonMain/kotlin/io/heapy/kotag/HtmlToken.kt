package io.heapy.kotag

/** An immutable snapshot of a lexical event, in input order. */
public sealed interface HtmlToken {
    public data class StartTag(
        public val name: String,
        public val attributes: Map<String, String>,
        public val selfClosing: Boolean,
    ) : HtmlToken

    public data class EndTag(public val name: String) : HtmlToken
    public data class Text(public val data: String) : HtmlToken
    public data class Comment(public val data: String) : HtmlToken
    public data class ProcessingInstruction(public val target: String, public val data: String) : HtmlToken
    public data class Doctype(
        public val name: String?,
        public val publicId: String?,
        public val systemId: String?,
        public val forceQuirks: Boolean,
    ) : HtmlToken
}

internal fun Token.snapshot(): HtmlToken = when (this) {
    is StartTag -> HtmlToken.StartTag(name, attributes, selfClosing)
    is EndTag -> HtmlToken.EndTag(name)
    is Characters -> HtmlToken.Text(data)
    is Comment -> HtmlToken.Comment(data)
    is Instruction -> HtmlToken.ProcessingInstruction(target, data)
    is Doctype -> HtmlToken.Doctype(name, publicId, systemId, forceQuirks)
    Eof -> error("End of input is not a token")
}
