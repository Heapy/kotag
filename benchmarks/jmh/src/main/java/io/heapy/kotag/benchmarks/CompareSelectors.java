package io.heapy.kotag.benchmarks;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.stream.Collectors;
import io.heapy.kotag.HtmlParser;
import io.heapy.kotag.HtmlSelectorException;

/** JVM side of tools/compare-selectors.cjs. Keep order, duplicate handling and syntax failures visible. */
public final class CompareSelectors {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        var doc = HtmlParser.INSTANCE.parse(Files.readString(dir.resolve("page.html")));
        for (String line : Files.readAllLines(dir.resolve("queries.tsv"))) {
            var fields = line.split("\t", 2);
            var parent = fields[0].equals("doc") ? doc : Objects.requireNonNull(doc.getElementById(fields[0]));
            try {
                System.out.println(parent.querySelectorAll(fields[1]).stream()
                    .map(e -> Objects.toString(e.get("id"), "")).collect(Collectors.joining(",")));
            } catch (HtmlSelectorException e) {
                System.out.println("SYNTAX");
            }
        }
    }
}
