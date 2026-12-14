# Sanitizing HTML with Kotag

Use the sanitizer for a complete HTML fragment that will go inside an ordinary HTML container such as a `div`. It builds a corrected fragment tree, checks each element and decoded attribute, then writes new markup. The parser, selectors and source-editing APIs on their own preserve untrusted content.

## Standalone HTML

Add the sanitizer to `commonMain.dependencies` after configuring the [local Maven bundle](install.md).

```kotlin
implementation("io.heapy.kotag:kotag-sanitizer:0.1.0-local")
```

```kotlin
import io.heapy.kotag.sanitizer.HtmlPolicy
import io.heapy.kotag.sanitizer.HtmlSanitizer

val sanitizer = HtmlSanitizer {
    policy(HtmlPolicy.Markdown)
    allowElements("details", "summary", "kbd")
    allowAttributes("href", "title").on("a")
    allowAttributes("src", "alt", "width", "height").on("img")
    allowUrlProtocols("https", "http")
}
val clean = sanitizer.sanitize("""<details><summary>Keys</summary><kbd style="color:red">K</kbd></details>""")
check(clean == "<details><summary>Keys</summary><kbd>K</kbd></details>")
```

The configuration is copied on construction. Reuse an instance across calls and threads.

Java callers can use a preset directly.

```java
import io.heapy.kotag.sanitizer.HtmlPolicy;
import io.heapy.kotag.sanitizer.HtmlSanitizer;

class Filter {
    private static final HtmlSanitizer FILTER = new HtmlSanitizer(HtmlPolicy.Markdown);

    static String clean(String html) {
        return FILTER.sanitize(html);
    }
}
```

## Using Kotmark

With [Kotmark](https://github.com/Heapy/kotmark) and `kotag-sanitizer` in the same application, use `sanitizeRendered` on the complete HTML fragment. An opening tag and its closing tag can occur in different Markdown nodes. Filtering the whole result covers raw HTML, attribute providers and extension output together.

```kotlin
implementation("io.heapy.kotmark:kotmark:0.1.0")
implementation("io.heapy.kotag:kotag-sanitizer:0.1.0-local")
```

```kotlin
import io.heapy.kotag.sanitizer.HtmlPolicy
import io.heapy.kotag.sanitizer.HtmlSanitizer
import io.heapy.kotmark.parser.parser
import io.heapy.kotmark.renderer.html.htmlRenderer

val sanitizer = HtmlSanitizer(HtmlPolicy.Markdown) {
    disallowElements("img")
    allowUrlProtocols("https")
}
val input = "Hello <em onclick='unused'>**world**</em> <a href='demo:example'>link</a>"
val document = parser().parse(input)
val renderer = htmlRenderer()
val html = sanitizer.sanitizeRendered { output -> renderer.render(document, output) }
check(html.trim() == "<p>Hello <em><strong>world</strong></em> <a>link</a></p>")
```

Kotmark owns the optional renderer extension. It will remain disabled until Kotag is published. The example above works without it.

Choose `HtmlPolicy.GitHub` if you enabled Kotmark's table, task list, alert, footnote or strikethrough extensions. The policy controls what survives and does not enable Markdown syntax. Filter only a renderer's string or appendable output. Direct `FlowContent` and DOM events bypass this step. Never send raw content to a live DOM to collect the HTML.

If readers should see raw tags literally, use Kotmark's `escapeHtml = true`. Kotmark's `sanitizeUrls` option only checks Markdown link and image destinations. Leave it enabled as a first check.

## Choosing a policy

| Policy | Elements and attributes retained |
| --- | --- |
| `PlainText` | Encoded text only. For example, `&lt;b&gt;` stays encoded for HTML display. |
| `Basic` | `p br b strong i em s u code pre blockquote ul ol li`, without attributes. |
| `Markdown` | Basic plus `h1` through `h6`, `hr a img`. Allows checked link and image URLs, titles, alt text, dimensions, `rel="nofollow"`, ordered-list starts and bounded `language-…` code classes. |
| `GitHub` | Markdown plus `del ins kbd sub sup mark details summary div section span table caption thead tbody tfoot tr th td dl dt dd` and disabled checkboxes. Preserves selected alignment, span, disclosure, alert, heading and footnote metadata. |
| `Custom` | Start with no tags, attributes or explicit URL protocols. This is the default for `HtmlSanitizer()` and `HtmlSanitizer { … }`. |

All policies skip comments, processing instructions and doctypes. They discard SVG, MathML, templates, scripts, styles, raw-text and fallback containers, embedded objects, audio, video, canvas, text areas, selects, datalists and buttons with their descendants. Other disallowed elements lose their tags while their children are filtered. For example, removing a link preserves its text. A rejected image URL becomes encoded alt text if that attribute is allowed. Removing the image element itself drops the entire image.

### Customization

- Call `policy(...)` first. It resets the allowlist and URL options. Resource limits survive a policy change. `allowElements` and `allowAttributes(...).on(...)` extend the allowlist. An attribute rule alone never enables a tag. Use `disallowElements` or `disallowAttributes(...).on(...)` to narrow a preset.
- The supported tag set is the GitHub set plus `abbr article aside bdi bdo cite dfn figcaption figure footer header main nav q rp rt ruby samp small time var wbr`. Unsupported elements and attribute combinations throw `IllegalArgumentException` during configuration.
- The `input` rule only emits a fixed disabled checkbox when the source has both `type=checkbox` and `disabled`. It can retain the checked state. Form names, submission URLs and other input attributes are always omitted.
- You may allow `title`, `lang` and `dir` on supported non-input elements. Language codes are restricted to short ASCII tokens. Direction is `ltr`, `rtl` or `auto`. Other supported rules are listed below. Built-in validators still apply when enabling an attribute explicitly.

| Element | Supported attributes and restrictions |
| --- | --- |
| `a` | `href`, `rel` limited to `nofollow` on accepted links, `aria-label`, scoped `id`, Kotmark footnote `class` |
| `img` | `src`, `alt`, integer `height` and `width` from 1 to 8192 |
| `ol` | `start` as a signed 32-bit integer |
| `th td` | `align` limited to left, center or right, `rowspan` and `colspan` from 1 to 100 |
| `details` | Boolean `open` |
| `li h1 h2 h3 h4 h5 h6` | Scoped `id` |
| `section sup div p` | Exact Kotmark footnote and standard alert classes |
| `code` | A single `language-` class with a 1–64 character ASCII token |

The GitHub policy prefixes accepted IDs with `user-content-` once and adjusts matching local links, including forward references. IDs use letters, digits, dot, underscore and hyphen. The first occurrence wins. Reserve this namespace for user content in the host page. Uniqueness is scoped to one sanitized fragment. Other policies strip IDs unless you explicitly add the restricted rule. The sanitizer never copies `name`, arbitrary classes, `data-*`, event handlers, inline CSS, `srcset`, `target` or namespaced attributes. These restrictions help limit [DOM clobbering](https://cheatsheetseries.owasp.org/cheatsheets/DOM_Clobbering_Prevention_Cheat_Sheet.html#1-html-sanitization).

### URL and image behavior

Markdown and GitHub allow explicit `https` and `http` link URLs and a simple single-recipient `mailto` address without headers. Absolute image URLs require HTTPS. The filter examines decoded attributes, rejects control characters, backslashes, network-path references and credentials, and accepts a conservative subset of URL syntax. Use an ASCII host or punycode, with an optional port from 1 to 65535. Bracketed IPv6 literals and URLs over 8,192 UTF-16 units are excluded. This filter does not check domain reputation, ownership or redirects. Never use its result to authorize a server-side fetch.

| Need | Configuration |
| --- | --- |
| Allow HTTPS as the only explicit scheme | `allowUrlProtocols("https")` |
| Also remove relative URLs, query-only links and local fragments | `allowRelativeUrls = false` |
| Keep relative URLs only | `allowUrlProtocols()` |
| Keep external links but omit absolute image sources | `allowRemoteImages = false` |
| Prevent image requests from this markup | `disallowElements("img")` |

`allowUrlProtocols` replaces the set of permitted explicit schemes. The relative URL setting is independent and defaults to true. Use a trusted HTTP(S) base URL. A relative image can still cause a request to that base. With the default Markdown policy, viewing the fragment can contact a third-party image host. The Kotlin library never loads resources.

### Bounds and failure behavior

| Option | Default | Scope |
| --- | ---: | --- |
| `maxInputChars` | 1,000,000 | UTF-16 units of input HTML, including output from a renderer |
| `maxNodes` | 50,000 | Nodes created per parse, including discarded nodes and implicit tags |
| `maxOutputChars` | 4,000,000 | UTF-16 units of encoded markup in each pass |

Parsing uses a `div` context with the scripting flag on so `noscript` is handled consistently. No scripts run. The writer emits ordinary HTML data, constant allowlisted names, double-quoted attributes and encoded text. It never splices untrusted source ranges back into the result. Unwrapping an element can change tree construction, so the sanitizer checks the resulting markup for stability, with a maximum of four passes. Stability alone cannot establish browser safety.

Exceeding a budget throws `HtmlSanitizationLimitException` with `resource` and `maximum`. Reject the input on failure. Never fall back to the original HTML. `sanitizeTo(html, output)` finishes filtering before writing to the destination. `sanitizeRendered { sink -> … }` accepts a renderer that writes to an `Appendable` and checks input length as it writes. All three buffer a complete fragment. Enforce separate limits on the original Markdown, execution time, request size, concurrency and any later processing.

### Security boundary

- Use the result as UTF-8 markup in an ordinary HTML body container. It is unsuitable for insertion into attribute values, JavaScript, CSS, comments, raw text, XML, SVG, MathML or a template engine. Avoid postprocessing or concatenating unsanitized strings into the output. [OWASP explains context-specific encoding and sanitization](https://cheatsheetseries.owasp.org/cheatsheets/Cross_Site_Scripting_Prevention_Cheat_Sheet.html#html-sanitization).
- Keep application behavior separate from user content. Check whether a client framework, syntax highlighter or other script interprets surviving text, IDs, links or classes. A valid link may still be misleading. A sanitizer cannot determine the safety of a destination.
- Browser parsing can differ after serialization. The [HTML Standard discusses mutation XSS](https://html.spec.whatwg.org/multipage/dynamic-markup-insertion.html#sanitizer-security-mxss). Use a maintained browser sanitizer at the final DOM insertion point for high-risk deployments. Test the actual insertion context and the exact integrations used in your application.
- This is a new library without an independent security audit. For hostile public input, require security review before relying on it as the sole XSS defense. Established alternatives include [OWASP Java HTML Sanitizer](https://owasp.org/projects/java-html-sanitizer) and [DOMPurify](https://github.com/cure53/DOMPurify).

## Verification

Run the common tests with the Gradle wrapper and a JDK 17+ build environment. The optional upstream data requires Python 3 and `gh`. The test binaries run without network access.

```sh
./gradlew :kotag-sanitizer:jvmTest
./gradlew -Pconformance -Pcoverage verifyJvmCoverage
./gradlew -Pconformance jsNodeTest wasmJsNodeTest wasmWasiWasmtimeTest
./gradlew :kotag-sanitizer:sanitizerStress
./gradlew -Pconformance exportSanitizerCases
```

The JVM stress task checks one million seeded malformed fragments by default. Change the count with `-PstressCases=10000`. It checks stability and inspects parsed output independently of the production policy tables. Configuration tests cover rejected policy declarations, URL decoding, limits, ID scoping, concurrency and appendable output.

The optional inputs are pinned by Git blob hashes in `tools/conformance.lock` and `tools/sanitizer.lock`. The extraction scripts read text and JSON data. They never execute upstream JavaScript. These are policy tests on the original inputs. DOMPurify, browser Sanitizer API, CommonMark and GFM have different output contracts, so these checks do not claim identical output or new specification conformance.

| Input source | Count | What is checked |
| --- | ---: | --- |
| [DOMPurify test inputs](https://github.com/cure53/DOMPurify/blob/c88b45ee28df64abdf8754ccf22ea9ea7939a1e6/test/fixtures/expect.mjs) | 223 | Four presets |
| [Web Platform Tests sanitizer data](https://github.com/web-platform-tests/wpt/tree/7795c4ddf52023f309cf045d7557ecb75bcefd07/sanitizer-api) | 227 | Four presets |
| [WPT static HTML tree inputs](https://github.com/web-platform-tests/wpt/tree/7795c4ddf52023f309cf045d7557ecb75bcefd07/html/syntax/parsing/resources) | 1,967 | Four presets, fragment context |
| [CommonMark spec](https://github.com/commonmark/commonmark-spec/blob/8a5f7646e9f67c3004f023d262b3e6b596afc2ed/spec.txt) | 655 | Reference HTML with Markdown policy |
| [commonmark-java spec and GFM inputs](https://github.com/commonmark/commonmark-java/tree/9477a93b6b0965efc54c55bd40ad88fbbe25bc6f/commonmark-test-util/src/main/resources) | 652 + 672 | Reference HTML with Markdown or GitHub policy |

The test downloads and generated test data stay in build directories and outside the library and source archives. DOMPurify is by Cure53 and contributors, under Apache-2.0 or MPL-2.0. Web Platform Tests retain their [upstream terms](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/LICENSE.md). CommonMark is by John MacFarlane, copyright 2014–16, and the GFM specification is by GitHub. Both use [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). The generator extracts the reference HTML from each Markdown example and converts visible tab markers to tabs.

### Browser checks

After the Node tests and `exportSanitizerCases` above, run these from the project root.

```sh
npm install --prefix build/browser-check --no-save playwright@1.64.0 puppeteer-core@26.1.0
build/browser-check/node_modules/.bin/playwright install chromium webkit
export FIREFOX_EXECUTABLE_PATH=/Applications/Firefox.app/Contents/MacOS/firefox
node tools/check-sanitizer.cjs chromium webkit firefox
node tools/browser-tests.cjs chromium webkit firefox
```

Set `FIREFOX_EXECUTABLE_PATH` to a local Firefox binary, or omit it and install Playwright's Firefox. The first runner passes filtered results to inert browser documents and checks the actual namespace, element, attribute and URL values at three stages, including two browser serialization and reparsing cycles. The second runs the Kotlin/JS and Wasm/JS test binaries in each engine.

### Observed results

- All 34 sanitizer tests passed on JVM 8, 11, 17, 21 and 25. The sanitizer reached 348/349 JVM lines (99.71%) and 507/512 branches (99.02%).
- Both Android 17 ARM64 emulator runs passed all 34 sanitizer tests, before and after R8 optimization. The JVM artifact was used on Android. R8 warned about duplicate Java 9 module descriptors in test dependencies.
- All 33 common sanitizer tests passed on JS, Wasm/JS, Wasm/WASI, macOS ARM64, Linux ARM64, Linux x64 and the ARM64 simulators for iOS, tvOS and watchOS. The Apple device builds compiled and the Windows x64 test binary linked. These device and Windows binaries were not executed here.
- Chromium 156, WebKit 27.2 and Firefox 162 each checked 21,647 fragments (9,668 policy results, 1,979 Markdown reference fragments and 10,000 generated results). Each passed 64,941 DOM inspections.
