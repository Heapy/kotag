package io.heapy.kotag;

import org.junit.Test;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import static org.junit.Assert.*;

public class JavaApiTest {
    @Test public void javaOverloadsAndReaderOwnership() throws IOException {
        String html = "<title>Example</title><p id='p'>Hello &amp; goodbye</p>";
        StringReader reader = new StringReader(html);
        HtmlDocument document = HtmlIO.parseHtml(reader);
        assertEquals(-1, reader.read());
        assertEquals(HtmlParser.INSTANCE.parse(html).outerHtml(), document.outerHtml());
        HtmlElement p = document.querySelector(HtmlSelector.compile("p#p"));
        assertNotNull(p);
        StringWriter writer = new StringWriter();
        p.writeInnerHtmlTo(writer);
        assertEquals("Hello &amp; goodbye", writer.toString());
        assertEquals("<p id='p'>", HtmlParser.INSTANCE.parseWithSource(html)
                .tokenAt(html.indexOf("<p")).getRange().textIn(html));
        assertEquals(2, HtmlParser.INSTANCE.parseFragment("<td>1<td>2", "tr").getChildren().size());
    }

    @Test public void shortReadsEarlyStopAndPropagation() {
        Reader reader = new Reader() {
            int read;
            @Override public int read(char[] chars, int off, int len) {
                if (read == 3) throw new IllegalStateException("end of supplied data");
                chars[off] = "<a>".charAt(read++);
                return 1;
            }
            @Override public void close() { fail("Unexpected close"); }
        };
        Iterable<HtmlToken> tokens = HtmlIO.htmlTokens(reader);
        java.util.Iterator<HtmlToken> iterator = tokens.iterator();
        assertEquals("a", ((HtmlToken.StartTag) iterator.next()).getName());
        assertThrows(IllegalStateException.class, iterator::hasNext);
        assertThrows(IllegalStateException.class, tokens::iterator);
        assertThrows(IllegalArgumentException.class, () -> HtmlIO.htmlChunks(new StringReader(""), 0));
    }

    @Test public void readerFailureDuringSplitTokenPreservesCauseAndOwnership() {
        IOException failure = new IOException("incomplete input");
        Reader reader = new Reader() {
            int read;
            @Override public int read(char[] chars, int off, int len) throws IOException {
                if (read++ == 0) return 0;
                if (read > 2) throw failure;
                String prefix = "<a href='";
                prefix.getChars(0, prefix.length(), chars, off);
                return prefix.length();
            }
            @Override public void close() { fail("Unexpected close"); }
        };
        Iterable<HtmlToken> tokens = HtmlIO.htmlTokens(reader);
        java.util.Iterator<HtmlToken> iterator = tokens.iterator();
        assertSame(failure, assertThrows(IOException.class, iterator::hasNext));
        assertThrows(IllegalStateException.class, tokens::iterator);
    }

    @Test public void parallelParsesAndSharedQueriesHaveIndependentState() throws Exception {
        HtmlSelector selector = HtmlSelector.compile("li:nth-child(odd):has(a)");
        HtmlDocument shared = HtmlParser.INSTANCE.parse("<ul><li><a>One</a><li>Two<li><a>Three</a></ul>");
        java.util.concurrent.ExecutorService workers = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                String value = Integer.toString(i);
                results.add(workers.submit(() -> {
                    for (int iteration = 0; iteration < 20; iteration++) {
                        HtmlDocument local = HtmlParser.INSTANCE.parse("<li><a>&euro;" + value + "</a>");
                        assertEquals("€" + value, local.querySelector(selector).getTextContent());
                        assertEquals(2, shared.querySelectorAll(selector).size());
                    }
                }));
            }
            for (Future<?> result : results) result.get();
        } finally {
            workers.shutdownNow();
        }
    }
}
