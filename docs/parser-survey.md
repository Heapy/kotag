# Choosing an HTML parser

A good test of a parser is what it does with `<table>before<tr><td>A<td>B`. A browser moves the text before the table, inserts a `tbody`, and makes the cells siblings. Parsing the same markup as a fragment inside a `tr` requires a different starting state. A stream of start and end tags alone cannot tell you the final parents of those nodes.

For a **browser-like tree**, choose an implementation of the [WHATWG parsing algorithm](https://html.spec.whatwg.org/multipage/parsing.html) with tests for malformed documents and context-dependent fragments. For **streaming extraction or rewriting**, callback APIs can avoid keeping an entire tree in memory. For **scraping**, selectors and the ease of navigating the result can matter more than the tokenizer.

| Ecosystem | First choice for a tree | Other useful choices and tradeoffs |
| --- | --- | --- |
| Kotlin Multiplatform | [Fleeksoft Ksoup](https://github.com/fleeksoft/ksoup) ports jsoup and provides DOM operations and CSS selectors. It is a good starting point for scraping that also requires mutable trees. | [Mohamed Rejeb’s Ksoup](https://github.com/MohamedRejeb/Ksoup) is a separate project. Its callbacks and incremental input suit tag, text and attribute extraction. The two libraries use different coordinates and APIs. |
| Rust | [html5ever](https://docs.rs/html5ever/latest/html5ever/) separates tokenization from tree construction and accepts a custom tree sink. [scraper](https://docs.rs/scraper/) adds traversal and selectors. | [lol_html](https://docs.rs/lol_html/) is a strong fit for rewriting large responses on the fly with limited buffering. |
| Go | [golang.org/x/net/html](https://pkg.go.dev/golang.org/x/net/html) has a tokenizer, document and fragment parsers, and a renderer. | [goquery](https://pkg.go.dev/github.com/PuerkitoBio/goquery) adds convenient selection and traversal over the resulting tree. |
| C++ | For a standalone C++ application I would embed [Lexbor](https://lexbor.org/modules/html/) through its C API. It supports chunks and fragments. | [Blink’s C++ parser](https://chromium.googlesource.com/chromium/src/+/main/third_party/blink/renderer/core/html/parser/) is a useful browser reference with engine dependencies. The [original Google Gumbo project](https://github.com/google/gumbo-parser) is archived and advises against using it. |
| JavaScript | [parse5](https://parse5.js.org/) is my reference for static HTML in Node. Browser code can use the built-in [DOMParser](https://developer.mozilla.org/en-US/docs/Web/API/DOMParser/parseFromString) for documents. | [htmlparser2](https://github.com/fb55/htmlparser2) supports callbacks and deliberately trades some browser behavior for speed. |
| Python | [html5lib](https://html5lib.readthedocs.io/en/latest/) targets the browser algorithm. [Beautiful Soup](https://www.crummy.com/software/BeautifulSoup/bs4/doc/#differences-between-parsers) can use it as a backend. | [lxml](https://lxml.de/parsing.html#parsing-html) is useful for libxml2 recovery and XPath. The standard [html.parser](https://docs.python.org/3/library/html.parser.html) exposes events without matching all start and end tags. |

## Other languages and the JVM

| Ecosystem | What to use or study |
| --- | --- |
| Java / JVM | [jsoup](https://jsoup.org/) combines a mutable tree, CSS, XPath, fetching, and cleaning. Its [StreamParser](https://jsoup.org/cookbook/input/streamparser-dom-sax) can process completed elements progressively. [jfiveparse](https://github.com/digitalfondue/jfiveparse) is a particularly useful comparison for tree construction, fragments, and selectors. [Validator.nu](https://about.validator.nu/htmlparser/) integrates with DOM, SAX, and XOM and documents the constraints of streaming error recovery. |
| Scala / JVM | [scala-scraper](https://github.com/ruippeixotog/scala-scraper) layers selectors and typed extraction over browser implementations such as `JsoupBrowser`. It is a useful example of separating a scraping API from its underlying parser. |
| C | [Lexbor](https://lexbor.org/modules/html/) exposes tokenization, tree construction, chunked parsing, fragments and serialization. It is also a candidate for language bindings. |
| C# / .NET | [AngleSharp](https://github.com/AngleSharp/AngleSharp) aims at familiar web DOM APIs, including SVG and MathML. [Html Agility Pack](https://html-agility-pack.net/) fits existing XPath and XSLT code. |
| Ruby | [Nokogiri HTML5](https://nokogiri.org/rdoc/Nokogiri/HTML5.html) supports documents, fragments, and configurable error and resource limits. Its HTML5 backend is unavailable on JRuby. |
| PHP | From PHP 8.4, [Dom\HTMLDocument::createFromString](https://www.php.net/manual/en/dom-htmldocument.createfromstring.php) gives PHP a built-in HTML Living Standard entry point with encoding control. |
| Swift | [SwiftSoup](https://github.com/scinfu/SwiftSoup) is a pure Swift choice with CSS selection and DOM manipulation, useful when sharing an extraction algorithm across Apple platforms and Linux. |
| Dart | [package:html](https://pub.dev/packages/html) grew out of html5lib and exposes document and fragment APIs, byte input, and lower-level parsing. |
| Elixir | [Floki](https://hexdocs.pm/floki/readme.html) offers CSS search and interchangeable parsers. [LazyHTML](https://hexdocs.pm/lazy_html/LazyHTML.html) keeps the tree in native Lexbor memory and executes selectors there. |
| OCaml | [Markup.ml](https://aantron.github.io/markup.ml/) exposes a lazy stream of parser signals, with helpers to build trees and surface recoverable errors. |
| Haskell | [Zenacy HTML](https://hackage.haskell.org/package/zenacy-html) follows the WHATWG state machines. [TagSoup](https://hackage.haskell.org/package/tagsoup) is convenient for extraction from a sequence of tags. |
| Perl | [Mojo::DOM](https://docs.mojolicious.org/Mojo/DOM) offers relaxed HTML and XML parsing, CSS queries and tree edits. Its documentation calls out differences from browser recovery. |
| Nim | [htmlparser](https://nim-lang.org/docs/htmlparser.html) returns an `XmlNode` from a string or stream. One overload collects errors for callers that need diagnostics. |
| Lua | [lua-gumbo](https://gitlab.com/craigbarnes/lua-gumbo) exposes a DOM in Lua. The project [describes its transition](https://github.com/craigbarnes/lua-gumbo) from a C library binding to its own Gumbo fork. |
| Julia | [Gumbo.jl](https://github.com/JuliaWeb/Gumbo.jl) shows the tradeoff of wrapping an existing C engine. Check which upstream version and maintenance branch a binding actually ships. |

### How to interpret “best”

Start by asking what the caller needs to observe. For a corrected HTML tree, compare node types, namespaces, attributes, and text against independent fixtures in both document and fragment mode. For extraction, test selector semantics and the end-to-end operation. For a large stream, measure time to first useful event, buffer limits, and peak memory. For an editor, precise locations in the original input and bounded error reporting matter. [parse5's parser options](https://parse5.js.org/interfaces/parse5.ParserOptions.html) illustrate why those costs should be optional.

An early callback can expose the source order immediately. It cannot promise the final parent of an element that a subsequent token may move. A streaming input API can still produce a corrected DOM when the caller can afford the tree. Treat these as separate contracts, and compare performance only within the same contract.

## Decision for Kotag

For static HTML, this project shares one common Kotlin implementation across the JVM, JS, Wasm and Native. A native binding would add toolchains and require separate distribution for each platform. Using a different engine per platform would make error recovery depend on where the caller runs. Existing Ksoup libraries are sensible choices when an application just needs extraction. This library implements the tokenizer and tree builder directly to make the parsing behavior, tree model, and conformance tests independent of another parser.

Use the [html5lib tokenizer fixtures](https://github.com/html5lib/html5lib-tests/tree/master/tokenizer) and [Web Platform Tests tree fixtures](https://github.com/web-platform-tests/wpt/tree/master/html/syntax/parsing/resources) as independent checks. Parser documentation alone cannot establish conformance. These recommendations compare features and integration costs. No cross-language speed ranking is implied. For a throughput-sensitive application, measure representative pages, including malformed ones, with the same output requirements and memory limits.

For JVM and KMP choices, start with the [independent tree comparison](testing.md#optional-cross-engine-checks) and [time and allocation measurements](benchmarks.md). Use Kotag for a read-only tree, streaming extraction or edits that preserve the spelling of untouched source. For mutable trees, consider jsoup on the JVM or Fleeksoft Ksoup on KMP. For a page that depends on JavaScript, obtain the rendered DOM in a browser engine.

## Where the results differ

I compared fragment serialization on the JVM with parse5 8.1.1 and the DOM `innerHTML` getter in headless Chromium 156.0.8078.4. The following cases came from reducing differences found in generated markup. They are intentionally unusual and do not estimate how often parsers disagree on real pages.

| Context and fragment | Kotag | parse5 | Chromium |
| --- | --- | --- | --- |
| SVG `foreignObject`, `x<![CDATA[y]]>` | Text `xy` | Text `x` followed by a comment | Text `xy` |
| SVG `svg`, two consecutive U+0000 characters | Two replacement characters | One replacement character | Two replacement characters |
| HTML `template`, `<form><form>` | Two nested forms | One form | One form |
| HTML `div`, `<table><template><th></table>text` | Text inside the cell | Text after the cell inside the template | Text inside the cell |
| HTML `table`, `<tr></thead><td>x` | One row | An empty row followed by a row containing `x` | One row |

For a template fragment, the [HTML Standard’s definition of parsing template contents](https://html.spec.whatwg.org/multipage/parsing.html#parsing-template-contents) includes the fragment context. The [form start tag rule](https://html.spec.whatwg.org/multipage/parsing.html#parsing-main-inbody) then allows both forms. This library follows that rule. A consumer that requires exact parity with a particular browser release should test against that engine.

The other examples exercise [CDATA at integration points](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/html/syntax/parsing/cdata-in-integration-point-fragment.html), [foreign character handling](https://html.spec.whatwg.org/multipage/parsing.html#parsing-main-inforeign), and [table scope](https://html.spec.whatwg.org/multipage/parsing.html#has-an-element-in-table-scope). They are covered in [RecoveryTest](../src/commonTest/kotlin/io/heapy/kotag/RecoveryTest.kt).
