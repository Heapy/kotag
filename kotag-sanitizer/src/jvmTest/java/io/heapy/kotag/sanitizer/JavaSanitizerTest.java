package io.heapy.kotag.sanitizer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class JavaSanitizerTest {
    @Test
    public void reusableSanitizerDoesNotShareFootnoteIdsOrOutputBetweenCalls() throws Exception {
        HtmlSanitizer sanitizer = new HtmlSanitizer(HtmlPolicy.GitHub);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(6);
        List<Future<?>> tasks = new ArrayList<>();
        try {
            for (int i = 0; i < 6; ++i) {
                final String text = "worker-" + i;
                tasks.add(workers.submit(() -> {
                    start.await();
                    for (int j = 0; j < 200; j++) {
                        String body = "<a href='#ref' onclick='discard'>" + text + "</a>";
                        String heading = "<h2 id='ref'>" + j + "</h2>";
                        String expected = "<a href=\"#user-content-ref\">" + text + "</a>" +
                                "<h2 id=\"user-content-ref\">" + j + "</h2>";
                        StringBuilder output = new StringBuilder();
                        sanitizer.sanitizeTo(body + heading, output);
                        assertEquals(expected, output.toString());
                        assertEquals("<a href=\"#ref\">" + text + "</a>", sanitizer.sanitize(body));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> task : tasks) task.get(30, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(30, TimeUnit.SECONDS));
        }
    }
}
