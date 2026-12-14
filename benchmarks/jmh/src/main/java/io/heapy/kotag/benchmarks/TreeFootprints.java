package io.heapy.kotag.benchmarks;

import io.heapy.kotag.HtmlParser;
import org.openjdk.jol.info.GraphLayout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** A separate process from JMH. Walk each finished tree without traversing it through the DOM API. */
public final class TreeFootprints {
    @FunctionalInterface
    private interface Parse {
        Object run() throws Exception;
    }

    private record Size(long bytes, long objects) {}

    private static Size footprint(Object... roots) {
        GraphLayout graph = GraphLayout.parseInstance(roots);
        return new Size(graph.totalSize(), graph.totalCount());
    }

    private static void measure(StringBuilder csv, String input, String method, Parse parse) throws Exception {
        Object first = parse.run();
        Object second = parse.run();
        // Reachability by identity accounts for cycles and shared strings. JOL need not
        // compare object addresses across collections when measuring the two roots together.
        Size single = footprint(first);
        Size pair = footprint(first, second);
        if (pair.bytes <= single.bytes || pair.objects <= single.objects) {
            throw new IllegalStateException("Expected a second tree for " + input + " / " + method);
        }
        csv.append(input).append(',').append(method).append(',')
                .append(single.bytes).append(',').append(single.objects).append(',')
                .append(pair.bytes - single.bytes).append(',').append(pair.objects - single.objects).append('\n');
    }

    public static void main(String[] args) throws Exception {
        StringBuilder csv = new StringBuilder("page,method,bytes,objects,additional_bytes,additional_objects\n");
        for (String page : Pages.INSTANCE.getNames()) {
            ParseBenchmark bench = new ParseBenchmark();
            bench.page = page;
            bench.setup();
            measure(csv, page, "kotag", bench::kotag);
            measure(csv, page, "jsoup", bench::jsoup);
            measure(csv, page, "ksoup", bench::ksoup);
            measure(csv, page, "jfiveparse", bench::jfiveparse);
            measure(csv, page, "validatorNu", bench::validatorNu);
            measure(csv, page, "trackedTree", () -> HtmlParser.INSTANCE.parseWithSource(bench.html));
        }
        for (String page : List.of("cards", "rows")) {
            FragmentBenchmark bench = new FragmentBenchmark();
            bench.page = page;
            bench.setup();
            measure(csv, page, "kotag", bench::kotag);
            measure(csv, page, "jsoup", bench::jsoup);
            measure(csv, page, "ksoup", bench::ksoup);
            measure(csv, page, "jfiveparse", bench::jfiveparse);
            measure(csv, page, "validatorNu", bench::validatorNu);
        }
        Path output = Path.of(args[0]);
        Files.createDirectories(output.getParent());
        Files.writeString(output, csv);
        System.out.println("Saved object graph measurements to " + output);
    }
}
