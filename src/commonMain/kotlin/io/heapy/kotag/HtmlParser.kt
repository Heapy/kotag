package io.heapy.kotag

import kotlin.jvm.JvmOverloads

/**
 * Parser for decoded HTML strings. Calls are independent. Scripts are never executed and no
 * resources are loaded. The scripting flag only affects parsing (in particular, noscript).
 *
 * The optional maxNodes limit counts newly created elements, text, comments, processing
 * instructions and doctypes. This includes implicit and copied nodes, even if later discarded.
 * Document/fragment containers and the temporary fragment context and root are excluded.
 * Exceeding the limit throws [HtmlNodeLimitException] without returning a partial tree.
 */
public object HtmlParser {
    /** Build a complete document, inferring the html, head and body elements when omitted. */
    @JvmOverloads
    public fun parse(
        html: String,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
    ): HtmlDocument = TreeBuilder(html, scriptingEnabled, maxNodes).parse()

    /**
     * Parse the children of a hypothetical element, as for innerHTML.
     * For example, use contextTag = "table" to parse a sequence of rows.
     */
    @JvmOverloads
    public fun parseFragment(
        html: String,
        contextTag: String = "div",
        namespace: Namespace = Namespace.HTML,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
    ): HtmlFragment {
        return parseFragment(html, fragmentContext(contextTag, namespace), scriptingEnabled, maxNodes)
    }

    private fun fragmentContext(contextTag: String, namespace: Namespace): HtmlElement {
        require(contextTag.isNotEmpty() && contextTag.none { it.isSpace() || it == '<' || it == '>' || it == '/' }) {
            "Expected a context tag name"
        }
        val name = if (namespace == Namespace.HTML) contextTag.asciiLowercase() else contextTag
        return HtmlElement(name, namespace = namespace)
    }

    /** Parse in the context of an existing element, preserving its tree and its ancestors. */
    @JvmOverloads
    public fun parseFragment(
        html: String,
        context: HtmlElement,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
    ): HtmlFragment {
        val root = TreeBuilder(html, scriptingEnabled, maxNodes, context).parse().documentElement
        return HtmlFragment().also { root.moveChildrenTo(it) }
    }

    /**
     * Build the same corrected tree from a lazy sequence of decoded chunks.
     * Text, references, tags, CRLF and surrogate pairs may cross chunk boundaries.
     * The input is consumed once. The result retains the tree, not the chunk sequence.
     */
    @JvmOverloads
    public fun parse(
        chunks: Sequence<String>,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
        maxTokenChars: Int = Int.MAX_VALUE,
    ): HtmlDocument = TreeBuilder(
        "", scriptingEnabled, maxNodes, chunks = ChunkInput(chunks.iterator(), maxTokenChars),
    ).parse()

    /** Parse a fragment from decoded chunks in a named context. */
    @JvmOverloads
    public fun parseFragment(
        chunks: Sequence<String>,
        contextTag: String = "div",
        namespace: Namespace = Namespace.HTML,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
        maxTokenChars: Int = Int.MAX_VALUE,
    ): HtmlFragment = parseFragment(chunks, fragmentContext(contextTag, namespace), scriptingEnabled, maxNodes, maxTokenChars)

    /** Parse a fragment from decoded chunks in an existing element's context. */
    @JvmOverloads
    public fun parseFragment(
        chunks: Sequence<String>,
        context: HtmlElement,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
        maxTokenChars: Int = Int.MAX_VALUE,
    ): HtmlFragment {
        val stream = ChunkInput(chunks.iterator(), maxTokenChars)
        val root = TreeBuilder("", scriptingEnabled, maxNodes, context, chunks = stream).parse().documentElement
        return HtmlFragment().also { root.moveChildrenTo(it) }
    }

    /**
     * Lazy lexical events, without building a document. Text may be split across events.
     * There are no implied tags or reparenting. See [parseWithSource] when lexical mode
     * choices must follow full tree correction, including in malformed foreign content.
     */
    @JvmOverloads
    public fun tokens(html: String, scriptingEnabled: Boolean = false): Sequence<HtmlToken> =
        tokenStream(scriptingEnabled) { Tokenizer(html, lazyInput = true) }

    /**
     * Read chunks on demand and stop when the consumer stops. The caller owns the source.
     * [maxTokenChars] limits each normalized token or text segment, not the total input.
     */
    @JvmOverloads
    public fun tokens(
        chunks: Sequence<String>,
        scriptingEnabled: Boolean = false,
        maxTokenChars: Int = Int.MAX_VALUE,
    ): Sequence<HtmlToken> = tokenStream(scriptingEnabled) {
        Tokenizer("", chunks = ChunkInput(chunks.iterator(), maxTokenChars))
    }

    /** Invoke callbacks without allocating token snapshots. Returns false if the handler stopped. */
    @JvmOverloads
    public fun scan(html: String, handler: HtmlTokenHandler, scriptingEnabled: Boolean = false): Boolean =
        TokenStream(Tokenizer(html, lazyInput = true), scriptingEnabled).scan(handler)

    /** Scan decoded chunks on demand. A false callback stops consuming the source immediately. */
    @JvmOverloads
    public fun scan(
        chunks: Sequence<String>,
        handler: HtmlTokenHandler,
        scriptingEnabled: Boolean = false,
        maxTokenChars: Int = Int.MAX_VALUE,
    ): Boolean {
        val tokenizer = Tokenizer("", chunks = ChunkInput(chunks.iterator(), maxTokenChars))
        return TokenStream(tokenizer, scriptingEnabled).scan(handler)
    }

    /** Parse a document and retain input spans and up to [maxErrors] tokenizer diagnostics. */
    @JvmOverloads
    public fun parseWithSource(
        html: String,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
        maxErrors: Int = 100,
    ): HtmlParseResult<HtmlDocument> {
        val tracker = SourceTracker(html, maxErrors)
        val document = TreeBuilder(html, scriptingEnabled, maxNodes, tracker = tracker).parse()
        return HtmlParseResult(document, tracker)
    }

    /** Parse a contextual fragment with the same source information as [parseWithSource]. */
    @JvmOverloads
    public fun parseFragmentWithSource(
        html: String,
        contextTag: String = "div",
        namespace: Namespace = Namespace.HTML,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
        maxErrors: Int = 100,
    ): HtmlParseResult<HtmlFragment> =
        parseFragmentWithSource(html, fragmentContext(contextTag, namespace), scriptingEnabled, maxNodes, maxErrors)

    /** Use an existing context's attributes, form ancestry and document mode. */
    @JvmOverloads
    public fun parseFragmentWithSource(
        html: String,
        context: HtmlElement,
        scriptingEnabled: Boolean = false,
        maxNodes: Int = Int.MAX_VALUE,
        maxErrors: Int = 100,
    ): HtmlParseResult<HtmlFragment> {
        val tracker = SourceTracker(html, maxErrors)
        val root = TreeBuilder(html, scriptingEnabled, maxNodes, context, tracker).parse().documentElement
        val fragment = HtmlFragment().also { root.moveChildrenTo(it) }
        return HtmlParseResult(fragment, tracker)
    }
}
