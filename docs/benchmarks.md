# JVM and multiplatform measurements

In the main JVM run, Kotag had the lowest mean parse time and the lowest average allocation on **14 documents and 2 contextual fragments** among the five configurations tested. Its tree was also the smallest by reachable bytes. Two of the closest timings were CERN (53.4 µs compared with 56.8 µs for jsoup) and XWiki (171.6 µs compared with 181.0 µs for jfiveparse). The [longer run](#longer-jvm-comparison) checks those inputs again. Tree differences, confidence intervals and the hardware matter when interpreting these results.

Choose the result that the caller needs. A callback can return the first link before seeing the rest of the input. A complete parse must resolve all implied tags and reparenting. A selector query on a prebuilt tree skips parsing entirely.

The measurements below are from **one Apple M4 Max** with 14 CPU cores and 36 GiB of RAM, running macOS 27.2.1 on ARM64. They cover static, decoded HTML. They exclude network I/O, byte decoding and input generation. Lower times and allocations are better. Compare within a row and workload. The libraries have different feature sets, including tree mutability.

For an interactive breakdown, run `python3 benchmarks/explore.py` and open `build/reports/benchmarks.html`. The report runs offline. It includes time, allocation, object graph sizes, individual samples and markers for differences between the JVM trees. The checked-in data are [JMH results](../benchmarks/results/jvm.csv), [release results](../benchmarks/results/kmp.csv) and [tree comparisons](../benchmarks/results/equivalence.csv).

## Inputs

[Pages.kt](../benchmarks/src/commonMain/kotlin/io/heapy/kotag/benchmarks/Pages.kt) defines seven repeatable page shapes. [The input script](../benchmarks/fetch-inputs.py) pins seven existing pages by SHA-256, preserves CRLF and generates the same strings for all targets. Compressed files are verified before decompression. Downloaded pages remain in the benchmark build directory. They are excluded from the library and source archive.

| Name | UTF-16 units | Workload or origin |
| --- | ---: | --- |
| small | 142 | One paragraph and a link |
| articles | 59,784 | 250 news cards, headings, links, images and attributes |
| table | 38,617 | 1,000 rows, 4,000 cells and omitted end tags |
| recovery | 15,774 | 200 cases with misnested formatting and stray text in tables |
| text | 295,024 | Prose in `pre` and JavaScript text in `script` |
| entities | 40,584 | Named and numeric references, Polish and Japanese text |
| mixed | 55,598 | Custom tags, unique values, SVG, CRLF and multilingual text |
| cern | 18,258 | [CERN snapshot from parse5](https://github.com/inikulin/parse5/blob/1f6011aa3dd81f6d960ff4cc6d604a78977fae81/test/data/location-info/cern/data.html) |
| servo | 21,905 | [Servo site from html5ever](https://github.com/servo/html5ever/blob/492f52a02fd07c2321e59ccff90038e26b9c90bc/html5ever/data/bench/servo.org.html) |
| github | 45,217 | [GitHub project page from parse5](https://github.com/inikulin/parse5/blob/1f6011aa3dd81f6d960ff4cc6d604a78977fae81/test/data/location-info/github-parse5/data.html) |
| xwiki | 55,556 | [XWiki administration screen from jsoup](https://github.com/jhy/jsoup/blob/d90d57521d931db7bf7ee464a4c0a1a9293db088/src/test/resources/htmltests/xwiki-1324.html.gz) |
| yahoo | 82,891 | [Yahoo! Japan snapshot from jsoup](https://github.com/jhy/jsoup/blob/d90d57521d931db7bf7ee464a4c0a1a9293db088/src/test/resources/htmltests/yahoo-jp.html.gz) |
| wiki | 221,512 | [Wikipedia article from parse5](https://github.com/inikulin/parse5/blob/1f6011aa3dd81f6d960ff4cc6d604a78977fae81/test/data/location-info/wiki-42/data.html) |
| rfc9110 | 1,184,898 | [HTTP Semantics, RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html), 1,187,554 bytes |

The two fragments remove the outer document from the article example or take just the table rows. Their context elements are `div` and `table` respectively.

## JVM documents and fragments

[ParseBenchmark](../benchmarks/jmh/src/main/java/io/heapy/kotag/benchmarks/ParseBenchmark.java) and [FragmentBenchmark](../benchmarks/jmh/src/main/java/io/heapy/kotag/benchmarks/FragmentBenchmark.java) return each library's full tree. Each method includes normal parser creation. Validator.nu reuses a document builder per thread and receives a new `StringReader` for each operation. JMH consumes the result. The columns use Kotag, jsoup 1.24.1, Fleeksoft Ksoup 0.2.6, jfiveparse 2.1.1 and Validator.nu 1.4.16 with the W3C DOM sink. jfiveparse and Validator.nu are explicitly configured with scripting disabled. jfiveparse's default mode treats `noscript` text differently. On the Yahoo! Japan snapshot, that changed its link count from 245 to 243. All five configurations used below return 245.

[OpenJDK JMH](https://openjdk.org/projects/code-tools/jmh/) 1.37 ran on Liberica OpenJDK 25.0.4+9 with one worker thread, G1 and a fixed 512 MiB heap. Each combination had two fresh JVM forks. Each fork warmed up for four one-second iterations and measured for six one-second iterations. The CSV includes all twelve time samples, the mean and JMH's 99.9% confidence margins. The tables round values for readability. Each sample has an allocation measurement as well as a time. Small differences inside those margins are inconclusive.

### Mean microseconds per tree

| Input | Kotag | jsoup | Fleeksoft | jfiveparse | Validator.nu |
| --- | ---: | ---: | ---: | ---: | ---: |
| small | 0.857 | 1.74 | 1.53 | 1.49 | 7.98 |
| articles | 231 | 389 | 430 | 327 | 2,782 |
| table | 382 | 483 | 616 | 445 | 1,703 |
| recovery | 163 | 231 | 256 | 215 | 812 |
| text | 68.6 | 204 | 238 | 268 | 6,694 |
| entities | 165 | 370 | 429 | 320 | 4,298 |
| mixed | 233 | 378 | 559 | 329 | 2,394 |
| cern | 53.4 | 56.8 | 64.4 | 102 | 596 |
| servo | 51.3 | 79.3 | 92.5 | 85.0 | 741 |
| github | 170 | 224 | 332 | 245 | 1,955 |
| xwiki | 172 | 191 | 301 | 181 | 2,056 |
| yahoo | 188 | 264 | 332 | 333 | 2,835 |
| wiki | 911 | 1,250 | 1,901 | 1,348 | 9,660 |
| rfc9110 | 3,752 | 4,567 | 5,646 | 4,779 | 45,592 |
| cards | 206 | 366 | 426 | 316 | 2,808 |
| rows | 338 | 480 | 619 | 462 | 1,733 |

### Mean allocated KiB per tree

The GC profiler reports `gc.alloc.rate.norm` in bytes per operation. These figures show cumulative allocation divided by 1,024. Retained tree sizes and peak memory require separate measurements.

| Input | Kotag | jsoup | Fleeksoft | jfiveparse | Validator.nu |
| --- | ---: | ---: | ---: | ---: | ---: |
| small | 1.85 | 4.63 | 6.20 | 4.42 | 8.96 |
| articles | 306 | 362 | 572 | 1,114 | 588 |
| table | 506 | 667 | 864 | 1,349 | 644 |
| recovery | 207 | 289 | 387 | 503 | 314 |
| text | 290 | 1,249 | 1,537 | 1,364 | 31,788 |
| entities | 281 | 360 | 594 | 849 | 375 |
| mixed | 378 | 473 | 831 | 996 | 536 |
| cern | 66.9 | 71.5 | 102 | 224 | 128 |
| servo | 75.1 | 91.6 | 126 | 262 | 144 |
| github | 196 | 219 | 423 | 684 | 341 |
| xwiki | 182 | 215 | 363 | 670 | 340 |
| yahoo | 244 | 460 | 746 | 843 | 1,053 |
| wiki | 1,081 | 1,311 | 2,203 | 3,697 | 1,804 |
| rfc9110 | 4,153 | 5,429 | 8,034 | 15,974 | 7,959 |
| cards | 306 | 366 | 576 | 1,115 | 587 |
| rows | 506 | 698 | 862 | 1,347 | 643 |

### How much memory does a completed tree reference?

[OpenJDK JOL](https://github.com/openjdk/jol) 0.17 measured the JVM object graph in a separate process, with instrumentation active from startup, G1 and a 1,536 MiB maximum heap. [The measurement](../benchmarks/jmh/src/main/java/io/heapy/kotag/benchmarks/TreeFootprints.java) parses the same string twice with the same configuration. It walks the first result and then both results together. Each walk counts an object only once, even if several nodes refer to it.

The table reports **KiB reachable from one result** immediately after parsing, with no user query or traversal. This includes shared strings and objects reachable through the library's node model. For source tracking it includes the retained input, token spans and diagnostics. The last column is an additional feature of Kotag. The timed fragments use the regular entry points.

| Input | Kotag | jsoup | Fleeksoft | jfiveparse | Validator.nu | Kotag + source |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| small | 1.8 | 28.8 | 29.0 | 2.5 | 2.5 | 5.1 |
| articles | 257 | 349 | 404 | 834 | 462 | 960 |
| table | 497 | 685 | 880 | 1,092 | 627 | 1,363 |
| recovery | 200 | 283 | 362 | 388 | 221 | 570 |
| text | 289 | 316 | 316 | 642 | 290 | 681 |
| entities | 142 | 216 | 235 | 349 | 228 | 565 |
| mixed | 285 | 397 | 464 | 683 | 409 | 1,030 |
| cern | 56.0 | 88.6 | 94.7 | 144 | 76.3 | 194 |
| servo | 70.7 | 113 | 122 | 181 | 111 | 252 |
| github | 176 | 228 | 254 | 497 | 293 | 680 |
| xwiki | 151 | 205 | 221 | 444 | 249 | 563 |
| yahoo | 212 | 280 | 312 | 551 | 313 | 789 |
| wiki | 986 | 1,184 | 1,353 | 2,694 | 1,535 | 3,723 |
| rfc9110 | 3,934 | 5,105 | 5,669 | 11,460 | 6,849 | 15,821 |
| cards | 256 | 350 | 405 | 835 | 461 | — |
| rows | 496 | 684 | 879 | 1,091 | 626 | — |

For the 14 documents and both fragments, the regular Kotag result had the smallest reachable graph by byte count of the five tested configurations. The source-aware document used a median of 3.66 times as many bytes as the regular document. This is one practical reason to make source positions optional.

The [graph data](../benchmarks/results/footprints.csv) also list object counts and how many extra bytes and objects became reachable when adding the second result. The second measurement excludes objects shared with the first tree, including a reference to the same source string. Neither number is the process's peak memory use or the amount that a garbage collection would reclaim. The JMH allocation results count temporary allocations and exclude pre-existing shared objects. JVM settings, string representation and node mutability can all affect this comparison.

### Do the outputs agree?

Preflight checks count a specific element on each page. The fragment preflight also requires identical dumps from all five parsers. For documents, a separate check compares sorted attributes, namespaces, text, comments and structure with Kotag. It ignores only a leading `<!DOCTYPE html>` because the Validator.nu DOM adapter omits it. The [upstream fixture comparison](testing.md#optional-cross-engine-checks) retains the doctype.

Running `TreeComparison --workloads` also saves each tree under `benchmarks/jmh/build/trees/workloads/<input>`. Compare the text files there to inspect the differences. The files are generated locally and excluded from the source bundle.

The five JVM trees matched on **5 of 14 documents** and both fragments. These were the differences after removing the leading doctype.

- Fleeksoft Ksoup differed on `recovery`.
- jsoup and Fleeksoft Ksoup differed on `mixed` and `servo`.
- jsoup, Fleeksoft Ksoup and Validator.nu differed on `cern`, `github`, `xwiki`, `yahoo`, `wiki` and `rfc9110`.

On `mixed`, normalizing CRLF and CR to LF in the jsoup and Fleeksoft dumps was enough to reconcile them. After that normalization and omitting whitespace-only text nodes, both also matched Kotag on all seven archived pages. Whitespace can matter, so the strict results above retain it. On `recovery`, Fleeksoft left the stray word `outside` in the table. The other four parsers moved it before the table. In the archived snapshots the Validator.nu DOM adapter sometimes dropped comments or recoded attribute names.

jfiveparse and Kotag matched one another on every timed tree. As an independent check, [Chromium and Firefox matched all 16 Kotag trees](testing.md#tree-checks-in-browsers). WebKit matched 15 and split a long text node on the remaining input. These strict comparisons can count differences in node boundaries, namespace handling and source whitespace. They do not measure error rates on other sites.

## JVM operations on the article page

[ApiBenchmark](../benchmarks/jmh/src/main/java/io/heapy/kotag/benchmarks/ApiBenchmark.java) verifies the 250 decoded links in order, or the same first link, before timing extraction and queries. The selector `article.news > h2 > a[href]` is compiled before timing. Queries return matching elements. Event-based methods read the HTML and return URLs. The lexical events and corrected DOM agree on this input.

| Operation | Mean µs ± margin | KiB allocated |
| --- | ---: | ---: |
| Select all · Kotag | 35.4 ± 0.851 | 4.48 |
| Select all · jsoup | 41.0 ± 0.950 | 4.73 |
| Select all · Fleeksoft Ksoup | 49.7 ± 1.86 | 4.63 |
| Select all · jfiveparse | 171 ± 4.57 | 182 |
| All links · Kotag callback | 187 ± 12.3 | 166 |
| All links · Kotag lazy tokens | 217 ± 17.1 | 241 |
| All links · Rejeb Ksoup callback | 481 ± 16.2 | 878 |
| All links · Kotag chunked tokens | 259 ± 12.8 | 436 |
| First link · Kotag callback | 0.610 ± 0.008 | 1.93 |
| First link · Kotag chunked callback | 0.758 ± 0.011 | 1.98 |
| First link · jsoup StreamParser | 2.67 ± 0.022 | 6.22 |
| First link · Rejeb Ksoup callback | 1.65 ± 0.048 | 3.38 |
| Kotag · build tree from chunks | 316 ± 17.3 | 501 |
| Kotag · tree with source tracking | 592 ± 6.56 | 1,204 |
| Kotag · serialize to a string | 105 ± 3.85 | 204 |

Fleeksoft Ksoup is the DOM library in the query rows. Mohamed Rejeb's Ksoup 0.6.0 is a separate callback library in the extraction rows. Both full-string scanners stop early in the first-link benchmark, using a false callback or `pause()`. jsoup's `StreamParser.selectFirst` also builds partial DOM nodes. Its work is different. Chunked methods receive a lazy sequence of pre-split 4,096-unit strings. Serialization starts from an already parsed Kotag tree.

## Kotlin/JS, Wasm/JS and Kotlin/Native

[The shared runner](../benchmarks/src/commonMain/kotlin/io/heapy/kotag/benchmarks/Main.kt) measures release binaries from Kotlin 2.5.0. JS and Wasm/JS use Node 24.22.1. Native runs directly on macOS ARM64. Each pair alternates execution order over twelve rounds. A sample is the average per document in a window of at least 150 ms, looping in batches of four. The first four windows warm up the engine. Each median pools eight timed windows from each of three fresh processes. No slow measurements were removed.

Each cell shows **Kotag / Fleeksoft Ksoup** in microseconds per document. These are medians, while JMH reports means. The runtime checks element counts on each target and records each engine's serialized length and a 64-bit FNV-1a checksum over UTF-16 units. The checksums reveal cross-platform drift within one engine. They do not establish correctness. The detailed tree comparisons above apply to JVM builds.

| Input | JS | Wasm/JS | macOS ARM64 |
| --- | ---: | ---: | ---: |
| small | 6.56 / 17.0 | 2.79 / 10.8 | 2.88 / 8.92 |
| articles | 1,997 / 4,922 | 953 / 2,385 | 869 / 2,324 |
| table | 2,880 / 5,711 | 1,563 / 2,951 | 1,702 / 4,321 |
| recovery | 1,365 / 2,371 | 658 / 1,402 | 737 / 1,738 |
| text | 234 / 13,919 | 1,114 / 2,813 | 426 / 1,924 |
| entities | 1,800 / 3,234 | 828 / 1,609 | 501 / 1,554 |
| mixed | 1,797 / 4,920 | 919 / 2,214 | 846 / 2,230 |
| cern | 378 / 1,150 | 237 / 380 | 187 / 332 |
| servo | 366 / 1,480 | 224 / 511 | 190 / 463 |
| github | 1,145 / error | 620 / 1,365 | 542 / 1,273 |
| xwiki | 978 / error | 562 / 1,285 | 435 / 1,112 |
| yahoo | 1,284 / error | 818 / 1,685 | 665 / 1,640 |
| wiki | 7,050 / error | 3,546 / 7,102 | 3,613 / 7,615 |
| rfc9110 | 22,742 / error | 14,718 / 33,021 | 11,872 / 29,590 |

Kotag had a lower median on all **37 paired workloads** where both libraries completed. The median of the 37 ratios (Fleeksoft time divided by Kotag time, each input and runtime weighted equally) was **2.44**. The ratios ranged from 1.60 to 59.57. The largest gap was the long text and script input on JS. Each of the 111 comparisons of per-process medians also favored Kotag. The text workload is an outlier. The JS median on it went from 798 µs in the earlier full Kotag run to 234 µs after speeding up raw text and script scanning. The corresponding Wasm/JS medians were 1,562 and 1,114 µs, and the macOS ARM64 medians were 732 and 426 µs.

All 42 Kotag results and all 37 completed Fleeksoft results matched their own JVM serialization lengths and checksums. The three release processes agreed on every checksum. A matching checksum cannot guarantee identical trees, and the two libraries' normalized serializations can differ.

In this release build, Fleeksoft Ksoup 0.2.6 on Kotlin/JS threw a `TypeError` reading `nameIs` on the GitHub, XWiki, Yahoo! Japan, Wikipedia and RFC pages. The preflight failed before timing. The table leaves those times unavailable and keeps Kotag's measurements. For the other inputs the order alternated as described above. Only complete pairs appear in the speed comparisons.

To isolate a failing page from the rest of the harness, run the following after building the release JS benchmark. Each invocation uses a fresh Node process. Pass `benchmarks/build/inputs/servo.html` to check a successful case.

```sh
node - benchmarks/build/inputs/github.html <<'JS'
const fs = require("node:fs");
const {Ksoup} = require("./build/js/packages/kotag-benchmarks/kotlin/ksoup.js").com.fleeksoft.ksoup;
const file = process.argv[2];
const bytes = fs.readFileSync(file);
const source = file.endsWith(".gz") ? require("node:zlib").gunzipSync(bytes) : bytes;
const doc = Ksoup.parse(source.toString("utf8"));
console.log(doc.outerHtml().length);
JS
```

## Earlier runs

The [full JVM baseline](../benchmarks/results/baseline-jvm.csv) and [full multiplatform baseline](../benchmarks/results/baseline-kmp.csv) use the same inputs and measurement settings as the tables above. The implementation then changed how it scans script, raw text and RCDATA, and how it normalizes CRLF in a slice of a string. The bytecode comparisons and conformance checks were rerun with the changes. Tree dumps, serialization checksums and JVM object graph sizes stayed the same.

In that baseline run, Kotag had the lowest JVM time on 12 of 14 documents and both fragments. The mixed SVG page favored jfiveparse and the CERN snapshot favored jsoup by mean time. Six inputs had overlapping timing intervals with another parser. The longer run below includes those six inputs. The earlier measurements remain separate.

The [earlier JVM sample](../benchmarks/results/pilot-jvm.csv) used the seven generated documents, RFC 9110, the two fragments and the same API tasks. The [earlier release sample](../benchmarks/results/pilot-kmp.csv) used the seven generated documents. They predate the added snapshots and fixes for empty ID lookups and large CSS coefficients. The earlier jfiveparse run used default scripting. The initial data are kept separate from the results above. All measured windows remain available, including a period of elevated host load during the JS run.

## Longer JVM comparison

A [longer run](../benchmarks/results/repeat-jvm.csv) used the six pages whose timing intervals overlapped in the full baseline. It includes every engine involved in those overlaps. It used the final library, the same single worker and heap, three forks per combination, six one-second warmups and eight one-second measurements per fork. The means and 99.9% margins below use all 24 measured iterations in microseconds per document. They are separate from the main run.

| Input | Kotag | jsoup | Fleeksoft | jfiveparse |
| --- | ---: | ---: | ---: | ---: |
| cern | 51.2 ± 1.4 | 57.0 ± 1.0 | 83.3 ± 12.1 | 94.3 ± 0.5 |
| mixed | 231.7 ± 1.1 | 372.0 ± 2.3 | 572.3 ± 76.8 | 320.0 ± 2.0 |
| recovery | 161.9 ± 0.9 | 210.2 ± 1.3 | 269.7 ± 10.9 | 214.9 ± 0.9 |
| wiki | 945.2 ± 50.9 | 1,239.6 ± 16.7 | 1,847.4 ± 191.6 | 1,281.0 ± 21.0 |
| xwiki | 174.1 ± 2.8 | 192.1 ± 4.6 | 379.1 ± 61.4 | 184.2 ± 4.0 |
| yahoo | 186.7 ± 7.3 | 254.3 ± 3.7 | 362.8 ± 25.0 | 322.2 ± 6.4 |

Kotag again had the lowest mean on these six inputs. None of its reported intervals overlapped those of another parser on the same input. These pages were selected using the earlier measurements, so this is a repeatability check on the same machine and corpus. It cannot establish an overall ranking on other workloads.

## Reproduce the measurements

Run these commands from the repository root. The optional benchmark projects are enabled only by `-Pbenchmarks`. Use a JDK 17+ build environment, Python 3, `curl`, and a working [GitHub CLI](https://cli.github.com/) for the initial fixture download. The release commands below target an ARM64 Mac. The benchmark build uses Gradle 9.8.1.

```sh
./gradlew -Pbenchmarks :benchmarks:jmh:installDist
mkdir -p benchmarks/build/results
java -cp 'benchmarks/jmh/build/install/jmh/lib/*' io.heapy.kotag.benchmarks.TreeComparison --workloads \
    > benchmarks/build/results/equivalence.csv
benchmarks/jmh/build/install/jmh/bin/jmh -foe true -prof gc -rf json \
    -rff benchmarks/build/results/jmh.json
./gradlew -Pbenchmarks :benchmarks:jmh:treeFootprints
```

To reproduce the longer run with the same four methods and six inputs, use the following commands.

```sh
benchmarks/jmh/build/install/jmh/bin/jmh 'ParseBenchmark.(kotag|jsoup|jfiveparse|ksoup)' \
    -p page=recovery,mixed,cern,xwiki,yahoo,wiki -foe true -prof gc -f 3 -wi 6 -i 8 \
    -rf json -rff benchmarks/build/results/repeats.json
python3 benchmarks/report.py --jmh benchmarks/build/results/repeats.json \
    --out benchmarks/build/results/repeats
```

Run each benchmark client separately on an otherwise idle machine. Preserve all three processes' logs.

```sh
d=benchmarks/build/results
mkdir -p "$d"
for n in 1 2 3
do
    ./gradlew -Pbenchmarks --no-parallel --max-workers=1 --console=plain \
        :benchmarks:jsNodeProductionRun :benchmarks:wasmJsNodeProductionRun \
        :benchmarks:linkReleaseExecutableMacosArm64 > "$d/node-$n.log" || exit 1
    benchmarks/build/bin/macosArm64/releaseExecutable/benchmarks.kexe > "$d/mac-$n.csv" || exit 1
done
python3 benchmarks/report.py --jmh "$d/jmh.json" \
    --node "$d/node-1.log" --node "$d/node-2.log" --node "$d/node-3.log" \
    --macos "$d/mac-1.csv" --macos "$d/mac-2.csv" --macos "$d/mac-3.csv" --out "$d"
python3 benchmarks/explore.py --results "$d" --out "$d/report.html"
```

For just one suite, `report.py` also accepts `--jmh` alone or paired `--node` and `--macos` files alone. In the CSVs, a vertical bar separates JVM forks or fresh processes. The interactive report reads `jvm.csv`, `kmp.csv` and `equivalence.csv`. It adds the two graph metrics if `footprints.csv` is present. The `treeFootprints` task starts a new JVM with the OpenJDK JOL agent. It has no effect on the library or JMH runtime classpath.

The [verification guide](testing.md) covers the independent tree and selector suites, coverage and browser checks. Run those before interpreting a speed comparison on different inputs.
