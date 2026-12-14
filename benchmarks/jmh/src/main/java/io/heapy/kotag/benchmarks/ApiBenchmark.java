package io.heapy.kotag.benchmarks;

import ch.digitalfondue.jfiveparse.JFiveParse;
import ch.digitalfondue.jfiveparse.Node;
import ch.digitalfondue.jfiveparse.NodeMatcher;
import com.fleeksoft.ksoup.Ksoup;
import com.mohamedrejeb.ksoup.html.parser.KsoupHtmlHandler;
import com.mohamedrejeb.ksoup.html.parser.KsoupHtmlOptions;
import com.mohamedrejeb.ksoup.html.parser.KsoupHtmlParser;
import kotlin.Unit;
import kotlin.sequences.Sequence;
import io.heapy.kotag.HtmlDocument;
import io.heapy.kotag.HtmlElement;
import io.heapy.kotag.HtmlParseResult;
import io.heapy.kotag.HtmlParser;
import io.heapy.kotag.HtmlSelector;
import io.heapy.kotag.HtmlToken;
import io.heapy.kotag.HtmlTokenHandler;
import org.jsoup.Jsoup;
import org.openjdk.jmh.annotations.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Distinct operations on the same decoded article page. Only compare like operations. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(value = 2, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
@State(Scope.Thread)
public class ApiBenchmark {
    private static final String CSS = "article.news > h2 > a[href]";
    private final String html = Pages.INSTANCE.html("articles");
    private final List<String> pieces = new ArrayList<>();
    private final Sequence<String> chunks = pieces::iterator;
    private HtmlDocument page;
    private HtmlSelector query;
    private org.jsoup.nodes.Document jsoup;
    private org.jsoup.select.Evaluator jsoupQuery;
    private org.jsoup.select.Evaluator firstAnchor;
    private com.fleeksoft.ksoup.nodes.Document ksoup;
    private com.fleeksoft.ksoup.select.Evaluator ksoupQuery;
    private ch.digitalfondue.jfiveparse.Document jfive;
    private NodeMatcher<Node> jfiveQuery;

    @Setup
    public void setup() throws Exception {
        for (int i = 0; i < html.length(); i += 4096) {
            pieces.add(html.substring(i, Math.min(i + 4096, html.length())));
        }
        page = HtmlParser.INSTANCE.parse(html);
        query = HtmlSelector.compile(CSS);
        jsoup = Jsoup.parse(html);
        jsoupQuery = org.jsoup.select.Selector.evaluatorOf(CSS);
        firstAnchor = org.jsoup.select.Selector.evaluatorOf("a[href]");
        ksoup = Ksoup.INSTANCE.parse(html, "");
        ksoupQuery = com.fleeksoft.ksoup.select.QueryParser.Companion.parse(CSS);
        jfive = JFiveParse.parse(html, ParseBenchmark.STATIC_HTML);
        jfiveQuery = ch.digitalfondue.jfiveparse.Selector.parseSelector(CSS);
        List<String> links = page.querySelectorAll(query).stream().map(e -> e.get("href")).toList();
        if (links.size() != 250 || !links.equals(streamKotag()) || !links.equals(streamKsoup()) ||
                !links.equals(chunkedEvents()) || !links.equals(callbackKotag()) ||
                !links.get(0).equals(firstCallback()) || !links.get(0).equals(firstChunkedCallback()) ||
                !links.get(0).equals(firstKsoup()) || !links.get(0).equals(firstJsoup()) ||
                !links.equals(queryJsoup().stream().map(e -> e.attr("href")).toList()) ||
                !links.equals(queryKsoup().stream().map(e -> e.attr("href")).toList()) ||
                !links.equals(queryJfiveparse().stream().map(e ->
                        ((ch.digitalfondue.jfiveparse.Element) e).getAttribute("href")).toList())) {
            throw new IllegalStateException("Extracted links differ");
        }
    }

    // Already parsed trees and compiled selectors. Return all matching elements.
    @Benchmark public List<HtmlElement> queryKotag() { return page.querySelectorAll(query); }
    @Benchmark public org.jsoup.select.Elements queryJsoup() { return jsoup.select(jsoupQuery); }
    @Benchmark public com.fleeksoft.ksoup.select.Elements queryKsoup() { return ksoup.select(ksoupQuery); }
    @Benchmark public List<Node> queryJfiveparse() { return jfive.getAllNodesMatching(jfiveQuery); }

    // Event-based extraction of all decoded anchor hrefs from the same complete string.
    @Benchmark public List<String> streamKotag() { return extract(HtmlParser.INSTANCE.tokens(html)); }

    private List<String> extract(Sequence<HtmlToken> events) {
        List<String> links = new ArrayList<>();
        var tokens = events.iterator();
        while (tokens.hasNext()) {
            if (tokens.next() instanceof HtmlToken.StartTag tag && tag.getName().equals("a")) {
                String href = tag.getAttributes().get("href");
                if (href != null) links.add(href);
            }
        }
        return links;
    }

    @Benchmark public List<String> callbackKotag() {
        List<String> links = new ArrayList<>();
        HtmlParser.INSTANCE.scan(html, new HtmlTokenHandler() {
            @Override public boolean onStartTag(String name, java.util.Map<String, String> attributes, boolean selfClosing) {
                if (name.equals("a")) {
                    String href = attributes.get("href");
                    if (href != null) links.add(href);
                }
                return true;
            }
        });
        return links;
    }

    @Benchmark public List<String> streamKsoup() {
        List<String> links = new ArrayList<>();
        var handler = new KsoupHtmlHandler.Builder().onOpenTag((name, attributes, implied) -> {
            if (name.equals("a")) {
                String href = attributes.get("href");
                if (href != null) links.add(href);
            }
            return Unit.INSTANCE;
        }).build();
        var parser = new KsoupHtmlParser(handler, new KsoupHtmlOptions());
        // Optional reproduction of an upstream boundary failure outside scored runs.
        if (Boolean.getBoolean("checkKsoupChunks")) {
            for (String piece : pieces) parser.write(piece);
        } else {
            parser.write(html);
        }
        parser.end("");
        return links;
    }

    // Time to the first decoded anchor URL. StreamParser constructs partial elements,
    // the two callback engines observe source events. The fixture has identical results.
    private static final class FirstLink implements HtmlTokenHandler {
        String href;
        @Override public boolean onStartTag(String name, java.util.Map<String, String> attributes, boolean selfClosing) {
            if (name.equals("a")) href = attributes.get("href");
            return href == null;
        }
    }

    @Benchmark public String firstCallback() {
        var handler = new FirstLink();
        HtmlParser.INSTANCE.scan(html, handler);
        return handler.href;
    }

    @Benchmark public String firstChunkedCallback() {
        var handler = new FirstLink();
        HtmlParser.INSTANCE.scan(chunks, handler);
        return handler.href;
    }

    @Benchmark public String firstKsoup() {
        class First {
            String href;
            final KsoupHtmlParser parser = new KsoupHtmlParser(
                new KsoupHtmlHandler.Builder().onOpenTag((name, attributes, implied) -> {
                    if (name.equals("a") && attributes.containsKey("href")) stop(attributes.get("href"));
                    return Unit.INSTANCE;
                }).build(), new KsoupHtmlOptions());
            void stop(String url) {
                href = url;
                parser.pause();
            }
        }
        var first = new First();
        first.parser.write(html);
        return first.href;
    }

    @Benchmark public String firstJsoup() throws java.io.IOException {
        try (var parser = new org.jsoup.parser.StreamParser(org.jsoup.parser.Parser.htmlParser())) {
            return parser.parse(html, "").selectFirst(firstAnchor).attr("href");
        }
    }

    // The following measurements isolate the costs of other APIs in this library.
    @Benchmark public List<String> chunkedEvents() { return extract(HtmlParser.INSTANCE.tokens(chunks)); }
    @Benchmark public HtmlDocument chunkedTree() { return HtmlParser.INSTANCE.parse(chunks); }
    @Benchmark public HtmlParseResult<HtmlDocument> trackedTree() { return HtmlParser.INSTANCE.parseWithSource(html); }
    @Benchmark public String serialize() { return page.outerHtml(); }
}
