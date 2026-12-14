# Verification guide

This guide covers the parser. The [sanitizer guide](sanitizer.md#verification) describes the additional tests and browser checks for the sanitizer.

The common tests run against the same production sources on each target. The optional upstream suites use external expectations. Comparing two paths through a single implementation can reveal a regression in one path, but agreement between them cannot prove the underlying algorithm is correct.

## How the APIs stay consistent

[Tokenizer](../src/commonMain/kotlin/io/heapy/kotag/Tokenizer.kt) reads either a string or the current chunk window. Four paths share that code. Their tests compare the results that each public contract promises.

| API | Shared behavior and differences | Regression checks |
| --- | --- | --- |
| Documents and fragments | [TreeBuilder](../src/commonMain/kotlin/io/heapy/kotag/TreeBuilder.kt) controls text mode and insertion rules. A fragment supplies its context and namespace. | [Tree fixtures](../src/conformanceTest/kotlin/io/heapy/kotag/TreeConformanceTest.kt) compare the actual tree for strings, single-unit chunks and source tracking. |
| Callbacks and lazy tokens | [TokenStream](../src/commonMain/kotlin/io/heapy/kotag/TokenStream.kt) handles lexical context. Callbacks receive values directly. Lazy iteration snapshots tokens that callers can retain. | [API invariants](../src/conformanceTest/kotlin/io/heapy/kotag/ApiInvariants.kt) compare event order and content after merging adjacent text. [Stream tests](../src/commonTest/kotlin/io/heapy/kotag/StreamTest.kt) fail if the parser reads past a requested stop. |
| Highlighting and edits | [SourceTracker](../src/commonMain/kotlin/io/heapy/kotag/HtmlSource.kt) observes the tree builder's tokens before recovery can change their meaning. It translates normalized positions back to the original input. | [Source tests](../src/commonTest/kotlin/io/heapy/kotag/SourceTest.kt) check coordinates and implied nodes. [Edit tests](../src/commonTest/kotlin/io/heapy/kotag/HtmlSourceEditTest.kt) check exact spelling, escaping and validation before writing. |
| Selectors and traversal | [HtmlSelector](../src/commonMain/kotlin/io/heapy/kotag/HtmlSelector.kt) shares compiled syntax between first, all, lazy and element queries. Each evaluation owns its caches. | [Selector fixtures](../src/conformanceTest/kotlin/io/heapy/kotag/SelectorConformanceTest.kt) check IDs, order and syntax. [JVM tests](../src/jvmTest/java/io/heapy/kotag/JavaApiTest.java) exercise concurrent access. |

An event reader can see a token before the tree builder knows its final parent. Comparing callbacks directly with a traversal of the final tree would reject correct recovery in cases such as text moved before a table.

## Reproduce the checks

Use a JDK 17+ build environment and the checked-in wrapper. Native tasks require a compatible host and toolchain. The experimental [Kotlin/Wasm WASI target](https://kotlinlang.org/docs/wasm-wasi.html) uses Wasmtime. The wrapper can download Node, Wasmtime and Kotlin/Native dependencies on first use. On Apple platforms, install the iOS, tvOS and watchOS simulator runtimes in Xcode to run all simulator tests.

```sh
./gradlew build
./gradlew -Pconformance -Pcoverage verifyJvmCoverage
./gradlew -Pconformance allTests
./gradlew jvmStress jvmStreamStress
```

The default suite uses `kotlin.test` and local data. Only `-Pconformance` needs Python 3 and the [GitHub CLI](https://cli.github.com/) with access to public repositories for the first download. The [fixture lock](../tools/conformance.lock) pins repository revisions and 93 Git blob IDs. [The fetcher](../tools/fetch-conformance.py) checks raw bytes, preserves line endings and embeds the inputs in test-only Kotlin under `build/conformance/generated`. It reuses verified files under `build/conformance` offline. A clean removes that cache. The selector extractor reads literals and does not execute downloaded JavaScript. Only these test sources need kotlinx.serialization JSON.

To update a suite, change its revision in the lock, refresh the cache with `./gradlew clean` and run `python3 tools/fetch-conformance.py --update-lock`. Review the manifest and test-count changes before accepting a new baseline.

The optional `verifyJvmCoverage` task runs the JVM suite and the [JaCoCo](https://www.jacoco.org/jacoco/trunk/doc/counters.html) report. It checks a floor of 99% line coverage and 94% branch coverage on the common and JVM production classes, with no project-specific class exclusions. Use `jvmCoverage` for the report alone. Open `build/reports/jacoco/jvmCoverage/html/index.html` to see uncovered branches. Coverage measures execution, so it is only one part of the evidence.

## Verified configurations

| Runtime | Ordinary tests | With upstream data |
| --- | ---: | ---: |
| JVM | 97 | 101 |
| JS, Wasm/JS, Wasm/WASI (Wasmtime 49.0.1), macOS ARM64, iOS Simulator ARM64, each | 93 | 97 |
| Linux ARM64 and Linux x64, each | 93 | 97 |

The full JVM run passed on JDK 8, 11, 17, 21, and 25. The measured JVM coverage was **2,878 of 2,894 lines (99.45%)** and **3,403 of 3,586 branches (94.90%)**. These are JVM bytecode counters. A shared implementation does not guarantee identical coverage after JS, WebAssembly or native compilation.

The Linux tests ran in network-disabled containers with the test binaries mounted read-only. The ordinary suite was built from the unpacked source ZIP. Linux x64 used emulation on an ARM64 host. The Windows x64 test executable linked and the iOS, tvOS and watchOS device targets compiled. We ran all 97 parser tests with upstream data on the ARM64 simulators for each of those Apple platforms. Gradle can skip foreign targets even when `allTests` succeeds.

The [local Maven bundle](install.md) was consumed in a separate Gradle project. The examples exercise selectors, fragment parsing, chunked input, source edits, UTF-8, filtering and Kotmark rendering. They passed on JVM, both Wasm targets, JS, macOS ARM64 and the iOS, tvOS and watchOS simulators. A Java client compiled against the packaged JARs with `--release 8` and ran on Java 8. Each of the two Kotag libraries has one common module and fifteen target modules.

### Android runtime and shrinking

The Android check uses the JVM implementation. The [D8 compiler](https://developer.android.com/tools/d8) from R8 9.6.1 converted the library, its test dependencies and all 101 tests into a DEX archive with no diagnostics. All **101 tests passed** on an Android 17 ARM64 emulator reporting API 37 and a 16 KiB page size. They passed again on a separately optimized archive built by R8. This exercises the parser on ART. The check runs without an app UI or Android Gradle plugin. The DEX target of 21 does not establish compatibility with older OS versions.

To reproduce it, use a JDK 21 shell with `ANDROID_HOME` pointing to an SDK with platform `android-37.0`. The compiler bundled with Build Tools 37.0.0 warned that it could only read Kotlin metadata through 2.4. The following commands use an updated compiler from Google's Maven repository. The digest check uses `shasum`.

```sh
./gradlew -Pconformance prepareAndroidTests
mkdir -p build/android
cd build
curl -fsSL https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.6.1/r8-9.6.1.jar \
    -o android/r8-9.6.1.jar
echo '1067d4bb884a065f7a73119e8adbfecfe260d5c53018a4cb4f2592061cbf62a2  android/r8-9.6.1.jar' | shasum -a 256 -c - || exit 1
jar --create --file android-tests.jar -C android-inputs io/heapy/kotag
java -cp android/r8-9.6.1.jar com.android.tools.r8.D8 --min-api 21 \
    --lib "$ANDROID_HOME/platforms/android-37.0/android.jar" \
    --output android/tests.jar android-tests.jar android-inputs/*.jar
cd ..
```

R8 used test-only rules so that JUnit can still discover the tests by reflection. The production library has no keep rule in this check. The generated mapping showed that R8 renamed the tokenizer, tree builder and selector parser. R8 reported duplicate Java 9 `module-info.class` resources among test dependencies and unused kotlinx.serialization rules. Neither warning prevented execution.

```sh
cd build
cat > android/tests.pro <<'RULES'
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature
-keep class org.junit.** { *; }
-keep class org.hamcrest.** { *; }
-keepclasseswithmembers class io.heapy.kotag.** {
    public <init>();
    @org.junit.Test public void *(...);
}
RULES
java -Xmx1g -cp android/r8-9.6.1.jar com.android.tools.r8.R8 --release --min-api 21 \
    --lib "$ANDROID_HOME/platforms/android-37.0/android.jar" \
    --pg-conf android/tests.pro --pg-map-output android/mapping.txt \
    --output android/release-tests.jar android-tests.jar android-inputs/*.jar
cd ..
```

Run on a disposable emulator with `adb` on the path. Set `SERIAL` to that emulator's serial. The commands copy the two test archives into a temporary directory on the emulator and invoke JUnit with `app_process`. Delete the temporary emulator afterwards.

```sh
(
    set -eu
    case "$SERIAL" in emulator-[0-9]*) ;; *) exit 1 ;; esac
    tests=$(printf '%s\n' build/test-results/jvmTest/TEST-io.heapy.kotag.*.xml |
        sed 's@.*/TEST-@@;s@\.xml$@@' | tr '\n' ' ')
    d=$(adb -s "$SERIAL" shell 'mktemp -d /data/local/tmp/kotag-XXXXXXXX' | tr -d '\r')
    case "$d" in /data/local/tmp/kotag-*) ;; *) exit 1 ;; esac
    for jar in tests.jar release-tests.jar
    do
        adb -s "$SERIAL" push "build/android/$jar" "$d/$jar"
        adb -s "$SERIAL" shell "chmod 444 $d/$jar && CLASSPATH=$d/$jar app_process /system/bin org.junit.runner.JUnitCore $tests"
    done
)
```

### Linux binaries built on another host

On Linux, use the matching Gradle test task directly. A cross-compiled binary can also run inside a compatible Linux container. The following commands reproduce the two runs with the same container images. The host needs to support the requested architecture or provide emulation. The images must be present locally for `--pull=never`.

```sh
./gradlew -Pconformance linkDebugTestLinuxArm64 linkDebugTestLinuxX64
docker run --pull=never --rm --platform=linux/arm64 --network=none --cap-drop=ALL \
    --security-opt=no-new-privileges --user 65534:65534 --read-only \
    --mount type=bind,source="$PWD/build/bin/linuxArm64/debugTest/test.kexe",target=/test.kexe,readonly \
    python@sha256:9aaa474097d094040649f2162a627c0049b408f52138d980916788d80f04802f /test.kexe
docker run --pull=never --rm --platform=linux/amd64 --network=none --cap-drop=ALL \
    --security-opt=no-new-privileges --user 65534:65534 --read-only \
    --mount type=bind,source="$PWD/build/bin/linuxX64/debugTest/test.kexe",target=/test.kexe,readonly \
    debian@sha256:e67eeead736ff7bbe258ef088bff683635c561b1fcfefad0806c1df4ab49ce0e /test.kexe
```

## What the tests check

The table counts independent cases within the test methods. The selector rows total 794 checks.

| Independent suite | Scope on each runtime |
| --- | --- |
| [html5lib tokenizer](https://github.com/html5lib/html5lib-tests/tree/c5495c539ca8a79c3c5107f5f14010bcff9a35d5/tokenizer) | 7,046 input and initial-state combinations. Compare regular, source-tracked and single-UTF-16-unit chunk paths against expected tokens, including identifiers and self-closing flags. Compare all 2,779 expected tokenizer error codes and locations in tracked mode. |
| [Web Platform Tests tree construction](https://github.com/web-platform-tests/wpt/tree/7795c4ddf52023f309cf045d7557ecb75bcefd07/html/syntax/parsing/resources) | 1,967 documents and contextual fragments, totaling 3,898 runs with the required scripting flags. Compare hierarchy, namespaces, attributes, node data and template contents against upstream dumps. Require tracked and single-unit chunk parsing to reproduce the same tree. |
| [WPT DOM selector cases](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/dom/nodes/selectors.js) | 615 static HTML cases from the parent-node selector tests. These cover 193 document queries, 194 element queries, 194 fragment queries and 34 invalid selectors. Check ordered IDs, first result, lazy sequence and individual matches. |
| [WPT CSS selectors](https://github.com/web-platform-tests/wpt/tree/7795c4ddf52023f309cf045d7557ecb75bcefd07/css/selectors) and [form states](https://github.com/web-platform-tests/wpt/tree/7795c4ddf52023f309cf045d7557ecb75bcefd07/html/semantics/selectors/pseudo-classes) | 66 `:has` assertions, 53 involving `:is`, `:where` and complex `:not`, 23 for large `:nth-*` coefficients, 7 initial form-state queries before script mutations, and 2 selector checks adapted from a computed-style test. |
| [WPT `Element.closest`](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/dom/nodes/Element-closest.html) | 28 checks of the actual returned element, including `:scope`, sibling combinators and no-match cases. The `:invalid` test needs form constraint validation. |

We skip `xmlViolation.test` (XML infoset coercion) and four `scripted_*.dat` files that depend on JavaScript changing the tree. The selector sample covers HTML `querySelectorAll` cases that can run against the static fixture. It omits URL-target navigation, script-injected namespaces, XML and other browser-dependent variants. The tree comparison checks results, including error recovery, and does not grade tree-construction error reports. The test numbers count distinct cases per runtime, without multiplying by the number of API variants.

A total of 10,602 inputs and modes also exercise consistency between lexical callbacks, lazy tokens and chunked versions, merging adjacent text. These checks use the 3,898 tree runs and 6,704 tokenizer inputs that begin in the data state. Source spans must be ordered, in bounds and discoverable by offset. Additional unit tests cover serialization, source edits, early exit, limits, deep nesting, foreign namespaces, Java interop and concurrent reads. [The UTF-8 tests](../src/commonTest/kotlin/io/heapy/kotag/HtmlInputTest.kt) round-trip all 1,112,064 Unicode scalar values through Kotlin's UTF-8 encoder and both decoding APIs. The chunked check uses a 127-byte stride to split multibyte sequences. The tests also include truncated and interrupted sequences from [WPT TextDecoder](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/encoding/textdecoder-eof.any.js) at every split, with empty and one-byte chunks.

`jvmStress` uses the same [seeded generator](../src/commonTest/kotlin/io/heapy/kotag/GeneratedMarkup.kt) as the short multiplatform run. It mixes malformed tags, scripts, references, templates, Unicode, incomplete markup, SVG, MathML and arbitrary chunk boundaries. For each input it compares serialization across three entry points and verifies source offsets, ownership, and sibling links. The default is one million cases. To run a shorter prefix use `./gradlew jvmStress -PstressCases=10000`.

`jvmStreamStress` generates at least 3 GiB of UTF-8 input under a 32 MiB Java heap. It scans lazy chunks of 4,093 bytes and checks each decoded link, each UTF-16 unit of text and each normalized newline. The run checked **35,398,152 links**, 3,221,231,832 UTF-8 bytes and 2,761,055,856 normalized UTF-16 units. The input exceeds the maximum length of one JVM string. The check uses short independent records, a token limit of 256 and a constant-size handler. It does not bound process memory or prove constant space on arbitrary markup. Use `-PstreamMiB=16` for a smaller run.

## Selector scope

The syntax is a subset of [Selectors Level 4](https://www.w3.org/TR/selectors-4/), for static HTML trees.

- Supported combinators are descendant whitespace, `>`, `+` and `~`. Groups are deduplicated in document order. `:has` accepts relative selectors and rejects nested `:has`. `:is` and `:where` skip invalid alternatives.
- Attribute operators are presence, `=`, `~=`, `|=`, `^=`, `$=` and `*=`. Modifiers `i` and `s` override default value comparisons. The namespace forms `*|` and `|` are supported. Named prefix bindings are unavailable.
- Structural tests include `:scope`, `:root`, `:empty`, `:first-*`, `:last-*`, `:only-*`, `:nth-*` and `:nth-last-*` with the child and of-type variants. Filtered child ranks accept `of` lists. The parser clamps oversized integer coefficients to the signed 32-bit range and computes position differences in 64 bits, as exercised by the [large coefficient](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/css/selectors/nth-child-large-anplusb-clamp.html) and [negative offset](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/css/selectors/nth-child-large-negative-b-no-overflow.html) cases. Selector chains have a limit of 128 steps and selector-list nesting is limited to 32 levels.
- `:lang` supports inherited basic language ranges. `:link`, `:any-link`, `:checked`, `:default`, `:indeterminate`, `:enabled`, `:disabled`, `:required` and `:optional` consult static markup. Form ownership uses tree ancestry and explicit form references in a document. The evaluator does not model a browser's mutable state or every parser-inserted form association in broken markup.
- Recognized pseudo-elements and dynamic states such as `:hover`, `:visited`, `:target` and `:focus` produce no matches. Other unsupported syntax throws `HtmlSelectorException`. HTML quirks mode affects ID and class selectors. Adjusted SVG and MathML names follow the [HTML selector case rules](https://html.spec.whatwg.org/multipage/semantics-other.html#case-sensitivity-of-selectors).

## Optional cross-engine checks

The comparison tools depend on the opt-in JVM benchmark project. Install that project and fetch upstream fixtures before running them. The benchmark build also uses Python 3, `gh` and `curl` for its [pinned pages](benchmarks.md#inputs).

```sh
./gradlew -Pbenchmarks prepareConformance :benchmarks:jmh:installDist
./gradlew -Pconformance jsNodeTest wasmJsNodeTest
java -cp 'benchmarks/jmh/build/install/jmh/lib/*' io.heapy.kotag.benchmarks.TreeComparison
```

The [machine-readable scores](../benchmarks/results/trees.csv) include mismatch and exception counts. [TreeComparison](../benchmarks/jmh/src/main/java/io/heapy/kotag/benchmarks/TreeComparison.java) reads each default parser's public DOM. It uses the 1,725 WPT documents and 206 contextual fragments with no explicit scripting requirement. It supplies both tag and namespace for each fragment. It sorts attributes, renders namespaces, preserves text and comments, and maps inline or fragment-backed HTML template children to the same dump notation. It writes every difference to `benchmarks/jmh/build/trees`. Exposed node models differ, so a mismatch can reflect a DOM limitation or an adapter issue as well as an algorithm difference.

| JVM library and DOM | Full documents / 1,725 | Subset without doctype / 1,038 | Fragments / 206 |
| --- | ---: | ---: | ---: |
| Kotag | 1,725 | 1,038 | 206 |
| jfiveparse 2.1.1 | 1,716 | 1,034 | 206 |
| jsoup 1.24.1 | 1,660 | 999 | 205 |
| Fleeksoft Ksoup 0.2.6 | 1,371 | 798 | 121 |
| Validator.nu 1.4.16, W3C DOM | 833 | 833 | 174 |

All five libraries returned results without exceptions in this comparison. Validator.nu's W3C DOM sink omitted the doctype despite enabling reporting. The middle column isolates the subset that does not require that node. The nine jfiveparse differences were five cases involving `search` and four involving `selectedcontent`. The one jsoup fragment difference was two adjacent text nodes in place of one combined node in a template. These scores are strict matches to the pinned corpus and cannot estimate a real site's failure rate.

To compare selectors with installed browser engines, install Playwright separately under the ignored build directory. Use a compatible local Node release.

```sh
npm install --prefix build/browser-check --no-save playwright@1.64.0
build/browser-check/node_modules/.bin/playwright install chromium webkit
node tools/compare-selectors.cjs chromium webkit
node tools/compare-trees.cjs chromium webkit
node tools/browser-tests.cjs chromium webkit
```

[The browser check](../tools/compare-selectors.cjs) builds two local HTML pages and queries them without any external page resources. It compares ordered IDs or syntax errors with the JVM results. Reports under `build/browser-check` include the selector, scope and both results for each difference. The numbers are samples from a fixed grammar and two documents. They do not measure coverage of all CSS.

The Playwright Firefox build could not open a profile on this host. To use the stock Firefox binary as in this run, install Puppeteer alongside Playwright. The script runs Firefox headlessly with a fresh profile.

```sh
npm install --prefix build/browser-check --no-save playwright@1.64.0 puppeteer-core@26.1.0
export FIREFOX_EXECUTABLE_PATH=/Applications/Firefox.app/Contents/MacOS/firefox
node tools/compare-selectors.cjs firefox
node tools/compare-trees.cjs firefox
node tools/browser-tests.cjs firefox
```

| Browser | Generated queries / 3,930 | Form queries / 21 |
| --- | ---: | ---: |
| Chromium 156.0.8078.4 | 3,928 | 21 |
| WebKit 27.2 | 3,930 | 21 |
| Firefox 162.0 | 3,930 | 19 |

Chromium matched the lowercase spellings `lineargradient` and `[viewbox]` against the adjusted SVG names `linearGradient` and `viewBox`. WebKit, Firefox and Kotag required exact case. For `:optional`, the implementation follows Chromium, WebKit and the [hidden input WPT](https://github.com/web-platform-tests/wpt/blob/7795c4ddf52023f309cf045d7557ecb75bcefd07/html/semantics/selectors/pseudo-classes/required-optional-hidden.html), including hidden inputs and treating buttons as optional. This is broader than the [HTML Standard's wording](https://html.spec.whatwg.org/multipage/semantics-other.html#selector-optional). Firefox followed the narrower interpretation in the two queries that differed. The handling of very large `:nth-child()` coefficients follows the pinned WPT expectations. Browsers also differ on some of those extreme values.

### Tree checks in browsers

[The tree check](../tools/compare-trees.cjs) uses `DOMParser` and `innerHTML` on detached contexts. The first two columns compare with WPT expectations. The last compares browser output with the Kotag trees for the [14 document and 2 fragment benchmarks](benchmarks.md#inputs), including the doctypes. No script from a test input is executed. The harness writes differences into `build/browser-check`.

| Browser | WPT documents / 1,725 | WPT fragments / 206 | Benchmark trees / 16 |
| --- | ---: | ---: | ---: |
| Chromium 156.0.8078.4 | 1,713 | 201 | 16 |
| WebKit 27.2 | 1,626 | 206 | 15 |
| Firefox 162.0 | 1,633 | 199 | 16 |

WebKit split the long `pre` text into four adjacent text nodes. Joining the parts gives the same text and tree as Kotag. The strict comparison retains the three extra boundaries. In 83 document cases from `processing-instructions.dat`, WebKit and Firefox returned comments where the pinned WPT expects processing instructions. In five `search-element.dat` cases Chromium and WebKit built a different tree around misnested formatting. The score reflects a particular fixture revision and browser build.

### Running Kotlin inside browsers

[The browser test runner](../tools/browser-tests.cjs) loads Gradle's compiled Kotlin/JS and Wasm/JS test binaries in a fresh page per target, using a temporary loopback HTTP server. The server exposes only the compiled modules needed by the tests. The runner receives tests through the Kotlin test framework adapter, awaits each test, fails on skipped tests or browser exceptions, and checks the registered counts against Gradle's Node reports. Both binaries passed all **97 tests** in each of Chromium, WebKit and Firefox. This exercises the Kotlin implementation inside each engine independently of the browser DOM comparisons.
