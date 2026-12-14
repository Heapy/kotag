package io.heapy.kotag.benchmarks;

import ch.digitalfondue.jfiveparse.JFiveParse;
import ch.digitalfondue.jfiveparse.Option;
import com.fleeksoft.ksoup.Ksoup;
import io.heapy.kotag.HtmlParser;
import nu.validator.htmlparser.dom.HtmlDocumentBuilder;
import org.jsoup.Jsoup;
import org.openjdk.jmh.annotations.*;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Parse a decoded string to a full DOM. JMH consumes the returned tree. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(value = 2, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
@State(Scope.Thread)
public class ParseBenchmark {
    // jfiveparse defaults to scripting on. Two Yahoo links occur inside noscript.
    static final Set<Option> STATIC_HTML = Set.of(Option.SCRIPTING_DISABLED);

    @Param({"small", "articles", "table", "recovery", "text", "entities", "mixed",
            "cern", "servo", "github", "xwiki", "yahoo", "wiki", "rfc9110"})
    public String page;

    String html;
    private HtmlDocumentBuilder validator;

    @Setup
    public void setup() throws Exception {
        html = Pages.INSTANCE.html(page);
        validator = new HtmlDocumentBuilder();
        validator.setScriptingEnabled(false);
        validator.setReportingDoctype(true);
        var expected = Pages.INSTANCE.expected(page);
        String tag = expected.getFirst();
        int n = expected.getSecond();
        verify("kotag", tag, n, kotag().getElementsByTagName(tag).size());
        verify("jsoup", tag, n, jsoup().getElementsByTag(tag).size());
        verify("ksoup", tag, n, ksoup().getElementsByTag(tag).size());
        verify("jfiveparse", tag, n, jfiveparse().getElementsByTagName(tag).size());
        verify("validator-nu", tag, n, validatorNu().getElementsByTagName(tag).getLength());
    }

    private void verify(String engine, String tag, int expected, int actual) {
        if (actual != expected) {
            throw new IllegalStateException(engine + " on " + page + " expected " + expected +
                    " <" + tag + "> elements, got " + actual);
        }
    }

    @Benchmark public io.heapy.kotag.HtmlDocument kotag() {
        return HtmlParser.INSTANCE.parse(html, false, Integer.MAX_VALUE);
    }

    @Benchmark public org.jsoup.nodes.Document jsoup() { return Jsoup.parse(html); }

    @Benchmark public com.fleeksoft.ksoup.nodes.Document ksoup() { return Ksoup.INSTANCE.parse(html, ""); }

    @Benchmark public ch.digitalfondue.jfiveparse.Document jfiveparse() { return JFiveParse.parse(html, STATIC_HTML); }

    @Benchmark public org.w3c.dom.Document validatorNu() throws Exception {
        return validator.parse(new InputSource(new StringReader(html)));
    }
}
