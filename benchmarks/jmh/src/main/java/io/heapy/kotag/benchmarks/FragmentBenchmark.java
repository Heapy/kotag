package io.heapy.kotag.benchmarks;

import ch.digitalfondue.jfiveparse.JFiveParse;
import io.heapy.kotag.HtmlFragment;
import io.heapy.kotag.HtmlParser;
import nu.validator.htmlparser.dom.HtmlDocumentBuilder;
import org.openjdk.jmh.annotations.*;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Parse a fragment from a decoded string and the context tag name. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(value = 2, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
@State(Scope.Thread)
public class FragmentBenchmark {
    @Param({"cards", "rows"})
    public String page;

    String html;
    String context;
    private HtmlDocumentBuilder validator;

    @Setup
    public void setup() throws Exception {
        boolean rows = page.equals("rows");
        String source = Pages.INSTANCE.html(rows ? "table" : "articles");
        context = rows ? "table" : "div";
        String open = rows ? "<table>" : "<body>";
        String close = rows ? "</table>" : "</body>";
        html = source.substring(source.indexOf(open) + open.length(), source.lastIndexOf(close));
        validator = new HtmlDocumentBuilder();
        validator.setScriptingEnabled(false);
        var result = kotag();
        var expected = TreeComparison.dump(result.getChildNodes());
        if (result.getElementsByTagName(rows ? "tr" : "article").size() != (rows ? 1000 : 250) ||
                !TreeComparison.dump(jsoup()).equals(expected) ||
                !TreeComparison.dump(ksoup()).equals(expected) ||
                !TreeComparison.dump(jfiveparse()).equals(expected) ||
                !TreeComparison.dump(TreeComparison.children(validatorNu())).equals(expected)) {
            throw new IllegalStateException("Fragment trees disagree for " + page);
        }
    }

    @Benchmark public HtmlFragment kotag() { return HtmlParser.INSTANCE.parseFragment(html, context); }

    @Benchmark public List<?> jsoup() {
        return org.jsoup.parser.Parser.parseFragment(html, new org.jsoup.nodes.Element(context), "");
    }

    @Benchmark public List<?> ksoup() {
        return com.fleeksoft.ksoup.parser.Parser.Companion.htmlParser()
                .parseFragmentInput(html, new com.fleeksoft.ksoup.nodes.Element(context), "");
    }

    @Benchmark public List<?> jfiveparse() {
        return JFiveParse.parseFragment(new ch.digitalfondue.jfiveparse.Element(context), html, ParseBenchmark.STATIC_HTML);
    }

    @Benchmark public org.w3c.dom.DocumentFragment validatorNu() throws Exception {
        return validator.parseFragment(new InputSource(new StringReader(html)), context);
    }
}
