# Kotag

Kotag is a Kotlin Multiplatform HTML parser and sanitizer from Heapy. The parser shares one tokenizer and tree builder across JVM, JS, Wasm/JS, Wasm/WASI and Native. Its only runtime dependency is the Kotlin standard library. It handles malformed HTML, HTML fragments, template contents, SVG, MathML, character references, and raw text. Parsing never loads resources or executes JavaScript.

```kotlin
import io.heapy.kotag.*

val html = """<!doctype html><title>News</title><ul><li><a href="/1">A &amp; B</a><li>C</ul>"""
val page = HtmlParser.parse(html)
check(page.head.textContent == "News")
check(page.querySelector("li:has(a) > a")?.get("href") == "/1")
check(page.querySelectorAll("li").map { it.textContent } == listOf("A & B", "C"))
```

[Installation](docs/install.md) · [HTML sanitization and Kotmark](docs/sanitizer.md) · [Parser comparison across languages](docs/parser-survey.md) · [Test coverage and reproducibility](docs/testing.md) · [JVM and KMP measurements](docs/benchmarks.md)

## Install

Kotag is available from Maven Central. With `mavenCentral()` configured, add the modules you use to `commonMain.dependencies` or your JVM project's `dependencies`.

```kotlin
implementation("io.heapy.kotag:kotag:0.1.0")
implementation("io.heapy.kotag:kotag-sanitizer:0.1.0")
```

Kotlin 2.5.0 resolves the Kotlin Archive for JS, Wasm and Native automatically. JVM projects can also use the [JVM artifacts](docs/install.md#jvm-only) directly. The sanitizer brings in the parser at runtime.

## Filter HTML for display

The optional `kotag-sanitizer` library filters a complete HTML fragment for use in an ordinary HTML container such as a `div`. The parser alone preserves untrusted markup.

```kotlin
import io.heapy.kotag.sanitizer.HtmlPolicy
import io.heapy.kotag.sanitizer.HtmlSanitizer

val sanitizer = HtmlSanitizer(HtmlPolicy.Markdown)
val clean = sanitizer.sanitize("""<p onclick="unused">Hello <b>world</b></p><script>hidden</script>""")
check(clean == "<p>Hello <b>world</b></p>")
```

For Markdown, [filter the full output of a Kotmark renderer](docs/sanitizer.md#using-kotmark). The Markdown policy permits HTTPS and relative images. See the [policy guide](docs/sanitizer.md) for stricter options, output contexts and limits.

## Choose the output you need

| Task | Entry point | Cost and behavior |
| --- | --- | --- |
| Read a browser-style tree | `HtmlParser.parse` | Keeps a corrected, read-only document in memory. |
| Parse an HTML snippet | `parseFragment` | Uses the surrounding tag, namespace and optional ancestor context. |
| Scrape, filter or traverse | `querySelector`, `querySelectorAll`, `select` | Returns the first match, all matches or a lazy sequence in document order. |
| Inspect events as needed | `tokens` | Produces stable lexical tokens. Stop consuming at any time. |
| Process a large stream | `scan` | Calls the handler directly. Returning `false` stops before the next token. |
| Diagnose, highlight or edit source | `parseWithSource`, `parseFragmentWithSource` | Retains the string, corrected tree, original token spans and bounded tokenizer errors. |
| Produce normalized HTML | `outerHtml`, `innerHtml`, `writeOuterHtmlTo`, `writeInnerHtmlTo` | Writes to a string or the caller's `Appendable`. |
| Preserve source formatting | `rewrite`, `writeEditedTo` | Applies original-offset edits and copies all untouched input exactly. |

### Documents and contextual fragments

A document supplies `documentElement`, `head`, `body` (possibly a frameset), optional `doctype` and doctype-dependent `mode`. Parsing recovers from omitted tags, misnested formatting, stray text in tables and incomplete input. The surrounding element determines what a fragment means.

```kotlin
val rows = "<tr><td>A<td>B"
val table = HtmlParser.parseFragment(rows, contextTag = "table")
check(table.innerHtml() == "<tbody><tr><td>A</td><td>B</td></tr></tbody>")
check(HtmlParser.parseFragment(rows).innerHtml() == "AB")
```

Pass `namespace = Namespace.SVG` or `Namespace.MATHML` for foreign markup. Passing an existing `HtmlElement` as `context` also supplies its attributes, ancestor form and document mode. The original tree stays unchanged. The `scriptingEnabled` flag defaults to `false` and affects how `noscript` is parsed.

### Reusable CSS queries and navigation

```kotlin
val links = HtmlSelector.compile("article.news > h2 > a[href]")
val feed = HtmlParser.parse("<article class=news><h2><a href='/next'>Next</a></h2></article>")
check(feed.select(links).mapNotNull { it["href"] }.take(10).toList() == listOf("/next"))
val next = feed.querySelector(links)!!
check(next.matches(":link"))
check(next.closest("article")?.get("class") == "news")
```

- String and compiled selectors use the same matcher. An element query searches its descendants. Use `matches` to test the element itself and `closest` to include its ancestors. Each query owns its evaluation state.
- Supported syntax includes type, universal, ID, class, attribute operators and `i`/`s` modifiers, lists, descendant, child and sibling combinators, CSS escapes, `:scope`, `:root`, `:empty`, structural and `:nth-*` selectors including `of` lists, `:is`, `:where`, `:not`, relative `:has`, `:lang`, links, and static form states. Unsupported syntax raises `HtmlSelectorException` with an offset. See [selector details](docs/testing.md#selector-scope).
- `childNodes` includes text and comments. `children` contains direct elements. `descendants()` visits nodes lazily. Use `parent`, `firstChild`, `lastChild`, `previousSibling`, `nextSibling`, `previousElementSibling` and `nextElementSibling` for direct navigation. A template's `content` is a separate fragment.
- `getElementById` and `getElementsByTagName` are direct lookups by value. Empty IDs are ignored by `getElementById`. Use `[id='']` to find empty attributes. HTML tag and attribute lookups fold ASCII case. SVG and MathML retain adjusted names. `element["href"]` returns the decoded value or null. A bare boolean attribute has the value `""`. The ordered `attributes` map keeps the first duplicate. `attributeNamespace` distinguishes namespaced attributes.
- `textContent` concatenates descendant text exactly, including script and style text. There is no layout or whitespace collapsing. Serialization normalizes quoting and implied tags. The doctype node retains public and system identifiers while its HTML serialization emits only the name.

### Incremental input and early exit

`parse`, `parseFragment`, `tokens` and `scan` accept a `String` or a lazy `Sequence<String>`. Chunks may split CRLF, tags, references and surrogate pairs. `HtmlInput.utf8` accepts a `ByteArray` or a `Sequence<ByteArray>`, strips one leading UTF-8 BOM and replaces malformed sequences according to the [Encoding Standard](https://encoding.spec.whatwg.org/#utf-8-decoder). Choose or detect the encoding before parsing other byte streams.

```kotlin
val chunks = sequenceOf("<a hr", "ef='/a?x=1&amp;y=2'>link</a>")
val link = HtmlParser.tokens(chunks)
    .filterIsInstance<HtmlToken.StartTag>()
    .first { it.name == "a" }
check(link.attributes["href"] == "/a?x=1&y=2")

val bytes = sequenceOf("<p>🌍</p>".encodeToByteArray())
val fromBytes = HtmlParser.parse(HtmlInput.utf8(bytes))
check(fromBytes.body.textContent == "🌍")

var image: String? = null
val completed = HtmlParser.scan("<img src=cover.jpg><p>later", object : HtmlTokenHandler {
    override fun onStartTag(name: String, attributes: Map<String, String>, selfClosing: Boolean): Boolean {
        if (name == "img") image = attributes["src"]
        return image == null
    }
})
check(!completed && image == "cover.jpg")
```

Events describe **source order**. Text can arrive in pieces. There are no implied start or end tags. For example, `<table>before<tr><td>x` emits a table start before the text. The tree builder moves the text before the table and inserts `tbody`. The lexical APIs track raw text and foreign contexts but cannot predict all tree corrections in malformed markup. For tokens with the tree builder's exact mode decisions, use `parseWithSource`.

### Source locations and changes

```kotlin
val original = "<A HREF='/old' id=a id=b>Go</A>\r\n"
val result = HtmlParser.parseWithSource(original, maxErrors = 10)
val anchor = result.root.querySelector("a")!!
val start = result.startTagOf(anchor)!!
check(start.attributeRanges.getValue("href").textIn(original) == "HREF='/old'")
check(result.errors.single().code == "duplicate-attribute")
val edit = result.attributeEdit(anchor, "href", "/new?a=1&b=2")
check(result.rewrite(listOf(edit)) == "<A HREF=\"/new?a=1&amp;b=2\" id=a id=b>Go</A>\r\n")
```

`tokens`, `tokenAt`, `positionAt`, `startTagOf` and `endTagOf` describe the original input. Offsets are zero-based UTF-16 indices, with exclusive ends. Lines and UTF-16 columns start at one. Implicit tags have no source span. The error list covers tokenizer and input-stream diagnostics. It defaults to 100 entries and sets `errorsTruncated` when further errors occur. Tree-construction errors and validation against HTML authoring rules are outside its scope.

`attributeEdit` encodes an existing attribute's new value. `HtmlSourceEdit(range, replacement)` accepts literal markup. All offsets refer to the unchanged original. Overlapping ranges fail before output begins. Use an empty replacement to delete and a zero-width range to insert. Edits leave the parsed tree intact.

### JVM readers and Java

```java
import java.io.StringReader;
import io.heapy.kotag.*;

try (StringReader input = new StringReader("<p>Hello</p>")) {
    HtmlDocument doc = HtmlIO.parseHtml(input);
    String text = doc.querySelector("p").getTextContent();
}
```

Kotlin callers can use `reader.parseHtml()`, `reader.htmlTokens()` and `reader.htmlChunks(bufferSize = 8192)`. Reader iteration is one-shot. The caller owns and closes the reader. Java can use `HtmlParser.INSTANCE.parse(html)`, `HtmlIO.htmlTokens(reader)` and `HtmlSelector.compile(css)`.

## Resource limits

- `maxNodes` bounds node creation, including implied tags, formatting copies, option clones and nodes later discarded. Moving a node or extending existing text costs no additional node. Document and fragment containers, the temporary context and fragment root are excluded. Exceeding the limit throws `HtmlNodeLimitException`.
- `maxTokenChars` on chunked entry points bounds a single normalized source token or text segment in UTF-16 units. Exceeding it throws `HtmlTokenLimitException`. Both limits default to `Int.MAX_VALUE`. Also cap total input and individual chunk sizes in the caller. A tree retains its nodes, source-aware parsing retains the input, and scanning may buffer an unfinished token or a stack for foreign markup.
- **Parsing and serialization do not sanitize HTML.** Use the [separate sanitizer](docs/sanitizer.md) for filtering. The library supplies a static tree with no live browser, HTTP client, script engine, rendering, encoding detection or XML mode.

## Build and use

Use the wrapper with JDK 17 or newer. The project pins Kotlin 2.5.0 and Gradle 9.8.1. The JVM library targets Java 8.

```sh
./gradlew jvmJar jvmTest
./gradlew jsNodeTest wasmJsNodeTest wasmWasiWasmtimeTest
./gradlew allTests
./gradlew -Pconformance -Pcoverage verifyJvmCoverage
./gradlew sourceZip
./gradlew -PlocalDistribution localRepositoryZip
```

The JVM artifacts are `build/libs/kotag-jvm-0.1.0-local.jar` and `kotag-sanitizer/build/libs/kotag-sanitizer-jvm-0.1.0-local.jar`. The [installation guide](docs/install.md) covers both libraries. `sourceZip` and `localRepositoryZip` write `kotag-source.zip` and `kotag-maven.zip` under `build/distributions`.

The [Maven Central release build](docs/releasing.md) packages each library as a Kotlin Archive (`.kar.xz`) and a separate JVM JAR. The local bundle keeps individual target publications.

Configured targets include JVM, JS, Wasm/JS, Wasm/WASI, macOS ARM64, iOS, tvOS and watchOS devices and ARM64 simulators, Linux x64 and ARM64, and Windows x64 (MinGW). Native test execution depends on the host.

The [verification guide](docs/testing.md) describes the optional pinned upstream suites, coverage reports, platforms tested, and prerequisites. The complete reference table ships in the source. Regenerate it with `python3 tools/generate-entities.py`. The generator verifies the checksum of [WHATWG's entity data](https://html.spec.whatwg.org/entities.json).

## License

Kotag and its sanitizer are licensed under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for the attribution and redistribution terms for data, parsing rules and tables derived from the WHATWG HTML Standard.
