package io.heapy.kotag.benchmarks;

import ch.digitalfondue.jfiveparse.JFiveParse;
import com.fleeksoft.ksoup.Ksoup;
import io.heapy.kotag.*;
import nu.validator.htmlparser.dom.HtmlDocumentBuilder;
import org.jsoup.Jsoup;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Independent of JMH. Project the five public DOMs into the WPT tree dump format.
 * Compare documents and contextual fragments without a required scripting mode.
 */
public final class TreeComparison {
    private static final String HTML = "http://www.w3.org/1999/xhtml";
    private static final Path INPUT = Path.of("build/conformance");
    private static final Path OUTPUT = Path.of("benchmarks/jmh/build/trees");

    private record Case(String label, String html, String expected, String tag, Namespace ns) {}

    private static List<Case> fixtures(boolean fragments) throws Exception {
        var fixtures = new ArrayList<Case>();
        var separator = Pattern.compile("\n\n(?=#(?:description|data)\n)");
        try (var stream = Files.list(INPUT)) {
            for (Path path : stream.sorted().toList()) {
                var name = path.getFileName().toString();
                if (!name.endsWith(".dat") || name.startsWith("scripted_")) continue;
                int index = 0;
                for (String test : separator.split(Files.readString(path))) {
                    index++;
                    int data = test.indexOf("#data\n") + "#data\n".length();
                    int errors = test.indexOf("#errors\n", data);
                    int document = test.indexOf("#document\n", errors);
                    String options = test.substring(errors, document);
                    if (options.contains("#script-") || options.contains("#document-fragment\n") != fragments) continue;
                    String tag = "";
                    Namespace ns = Namespace.HTML;
                    if (fragments) {
                        String context = options.split("#document-fragment\n", 2)[1].split("\n", 2)[0];
                        if (context.startsWith("svg ")) ns = Namespace.SVG;
                        else if (context.startsWith("math ")) ns = Namespace.MATHML;
                        tag = context.substring(context.indexOf(' ') + 1);
                    }
                    String html = test.substring(data, errors);
                    if (html.endsWith("\n")) html = html.substring(0, html.length() - 1);
                    String expected = test.substring(document + "#document\n".length()).replaceFirst("\n+$", "");
                    String label = name + " #" + index + (fragments ? " " + ns + " " + tag : "");
                    fixtures.add(new Case(label, html, expected, tag, ns));
                }
            }
        }
        if (fixtures.size() != (fragments ? 206 : 1725)) throw new IllegalStateException("Unexpected case count " + fixtures.size());
        return fixtures;
    }

    private interface Engine { List<?> parse(Case test) throws Exception; }

    private static void compare(String name, List<Case> fixtures, Engine engine) throws Exception {
        int matches = 0;
        int exceptions = 0;
        int withoutDoctype = 0;
        int withoutDoctypeMatches = 0;
        var differences = new StringBuilder();
        for (Case test : fixtures) {
            String actual;
            try {
                actual = dump(engine.parse(test));
            } catch (Exception ex) {
                exceptions++;
                actual = ex.toString();
            }
            // Some DOM sinks omit the doctype node. Also report the independent subset
            // with no doctype in the expected tree. Never strip nodes from either side.
            if (!test.expected().contains("| <!DOCTYPE ")) {
                withoutDoctype++;
                if (test.expected().equals(actual)) withoutDoctypeMatches++;
            }
            if (test.expected().equals(actual)) {
                matches++;
            } else {
                differences.append("\n").append(test.label()).append("\nINPUT\n").append(test.html())
                    .append("\nEXPECTED\n").append(test.expected()).append("\nACTUAL\n").append(actual).append("\n");
            }
        }
        // A parser may produce isolated surrogates or controls. Keep the report readable UTF-8.
        var escaped = new StringBuilder();
        differences.codePoints().forEach(cp -> {
            if ((cp < 32 && cp != '\n') || (cp >= 0xd800 && cp <= 0xdfff)) {
                escaped.append(String.format("\\u%04x", cp));
            } else escaped.appendCodePoint(cp);
        });
        Files.writeString(OUTPUT.resolve(name + ".diff"), escaped);
        System.out.printf("%s,%d,%d,%d,%d,%d%n", name, matches, fixtures.size() - matches - exceptions,
                exceptions, withoutDoctypeMatches, withoutDoctype);
        if (name.startsWith("kotag") && matches != fixtures.size()) {
            throw new IllegalStateException("Check " + OUTPUT.resolve(name + ".diff"));
        }
    }

    static String dump(Iterable<?> children) {
        var dump = new TreeComparison();
        for (Object child : children) dump.node(child, 0);
        return dump.output.toString();
    }

    private static String documentTree(Iterable<?> nodes) {
        // Validator.nu's W3C DOM sink omits the doctype. Ignore only the leading
        // HTML doctype on the timing corpus. WPT comparisons keep the entire tree.
        return dump(nodes).replaceFirst("\\A\\| <!DOCTYPE html>\n", "");
    }

    // Keep the projections local so each mismatch can be inspected with a plain text diff.
    private static String saveTree(Path dir, String engine, Iterable<?> nodes) throws Exception {
        String tree = documentTree(nodes);
        Files.writeString(dir.resolve(engine + ".txt"), tree);
        return tree;
    }

    private static void compareWorkloads() throws Exception {
        var names = Pages.INSTANCE.getNames();
        System.out.println("page,jsoup,ksoup,jfiveparse,validator-nu,kotag_serialization,ksoup_serialization");
        for (String page : names) {
            var bench = new ParseBenchmark();
            bench.page = page;
            bench.setup();
            var ours = bench.kotag();
            var ksoup = bench.ksoup();
            var dir = Files.createDirectories(OUTPUT.resolve("workloads").resolve(page));
            var expected = saveTree(dir, "kotag", ours.getChildNodes());
            System.out.printf("%s,%s,%s,%s,%s,%s,%s%n", page,
                    saveTree(dir, "jsoup", bench.jsoup().childNodes()).equals(expected),
                    saveTree(dir, "ksoup", ksoup.childNodes()).equals(expected),
                    saveTree(dir, "jfiveparse", bench.jfiveparse().getChildNodes()).equals(expected),
                    saveTree(dir, "validator-nu", children(bench.validatorNu())).equals(expected),
                    Pages.INSTANCE.fingerprint(ours.outerHtml()), Pages.INSTANCE.fingerprint(ksoup.outerHtml()));
        }
    }

    private static String encoded(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    // Send literal data only. The browser check uses an inert document and never navigates to a fixture.
    private static void export(String suite, Case c) {
        System.out.println(String.join("\t", suite, c.label(), c.ns().getUri(), c.tag(),
                encoded(c.html()), encoded(c.expected())));
    }

    private static void browserCases() throws Exception {
        for (Case c : fixtures(false)) export("documents", c);
        for (Case c : fixtures(true)) export("fragments", c);
        var names = Pages.INSTANCE.getNames();
        for (String page : names) {
            var bench = new ParseBenchmark();
            bench.page = page;
            bench.setup();
            export("workloads", new Case(page, bench.html, dump(bench.kotag().getChildNodes()), "", Namespace.HTML));
        }
        for (String page : List.of("cards", "rows")) {
            var bench = new FragmentBenchmark();
            bench.page = page;
            bench.setup();
            export("workloads", new Case(page, bench.html, dump(bench.kotag().getChildNodes()), bench.context, Namespace.HTML));
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--browser")) {
            browserCases();
            return;
        }
        if (args.length == 1 && args[0].equals("--workloads")) {
            compareWorkloads();
            return;
        }
        var cases = fixtures(false);
        Files.createDirectories(OUTPUT);
        System.out.println("engine,matched,different,exceptions,no_doctype_matched,no_doctype_cases");
        compare("kotag", cases, c -> HtmlParser.INSTANCE.parse(c.html()).getChildNodes());
        compare("jsoup", cases, c -> Jsoup.parse(c.html()).childNodes());
        compare("ksoup", cases, c -> Ksoup.INSTANCE.parse(c.html(), "").childNodes());
        compare("jfiveparse", cases, c -> JFiveParse.parse(c.html()).getChildNodes());
        compare("validator-nu", cases, c -> {
            var builder = new HtmlDocumentBuilder();
            builder.setReportingDoctype(true);
            return children(builder.parse(new InputSource(new StringReader(c.html()))));
        });
        var fragments = fixtures(true);
        compare("kotag-fragments", fragments, c ->
                HtmlParser.INSTANCE.parseFragment(c.html(), c.tag(), c.ns()).getChildNodes());
        compare("jsoup-fragments", fragments, c ->
                org.jsoup.parser.Parser.parseFragment(c.html(), new org.jsoup.nodes.Element(c.tag(), c.ns().getUri()), ""));
        compare("ksoup-fragments", fragments, c -> com.fleeksoft.ksoup.parser.Parser.Companion.htmlParser()
                .parseFragmentInput(c.html(), new com.fleeksoft.ksoup.nodes.Element(c.tag(), c.ns().getUri()), ""));
        compare("jfiveparse-fragments", fragments, c -> JFiveParse.parseFragment(
                new ch.digitalfondue.jfiveparse.Element(c.tag(), c.ns().getUri()), c.html(), java.util.Set.of()));
        compare("validator-nu-fragments", fragments, c -> children(new HtmlDocumentBuilder().parseFragment(
                new InputSource(new StringReader(c.html())), c.tag(), c.ns().getUri())));
    }

    private final StringBuilder output = new StringBuilder();

    private void line(int depth, String data) {
        if (!output.isEmpty()) output.append('\n');
        output.append("| ").append("  ".repeat(depth)).append(data);
    }

    static List<?> children(org.w3c.dom.Node parent) {
        var result = new ArrayList<>();
        for (var n = parent.getFirstChild(); n != null; n = n.getNextSibling()) result.add(n);
        return result;
    }

    private static String key(String namespace, String name) {
        if (namespace == null || namespace.isEmpty()) return name;
        var prefix = switch (namespace) {
            case "http://www.w3.org/1999/xlink" -> "xlink";
            case "http://www.w3.org/XML/1998/namespace" -> "xml";
            case "http://www.w3.org/2000/xmlns/" -> "xmlns";
            default -> namespace;
        };
        return prefix + " " + name.substring(name.indexOf(':') + 1);
    }

    private void element(int depth, String ns, String tag, Map<String, String> attrs, List<?> children) {
        String prefix = switch (ns) {
            case HTML -> "";
            case "http://www.w3.org/2000/svg" -> "svg ";
            case "http://www.w3.org/1998/Math/MathML" -> "math ";
            default -> ns + " ";
        };
        line(depth, "<" + prefix + tag + ">");
        for (var attr : attrs.entrySet()) line(depth + 1, attr.getKey() + "=\"" + attr.getValue() + "\"");
        // Project both fragment-backed and inline template children onto the same representation.
        if (ns.equals(HTML) && tag.equals("template")) line(++depth, "content");
        for (var child : children) node(child, depth + 1);
    }

    private void doctype(int depth, String name, String pub, String sys) {
        pub = Objects.toString(pub, "");
        sys = Objects.toString(sys, "");
        String ids = pub.isEmpty() && sys.isEmpty() ? "" : " \"" + pub + "\" \"" + sys + "\"";
        line(depth, "<!DOCTYPE " + Objects.toString(name, "") + ids + ">");
    }

    private void text(int depth, String value) { line(depth, "\"" + value + "\""); }
    private void comment(int depth, String value) { line(depth, "<!-- " + value + " -->"); }
    private void instruction(int depth, String target, String data) { line(depth, "<?" + target + " " + data + "?>"); }

    private void node(Object node, int d) {
        if (node instanceof HtmlElement e) {
            var attrs = new TreeMap<String, String>();
            e.getAttributes().forEach((k, v) -> {
                var ns = ForeignContentKt.attributeNamespace(e, k);
                attrs.put(key(ns == null ? null : ns.getUri(), k), v);
            });
            element(d, e.getNamespace().getUri(), e.getTagName(), attrs,
                    e.getContent() == null ? e.getChildNodes() : e.getContent().getChildNodes());
        } else if (node instanceof HtmlText t) text(d, t.getData());
        else if (node instanceof HtmlComment c) comment(d, c.getData());
        else if (node instanceof HtmlDocumentType t) doctype(d, t.getName(), t.getPublicId(), t.getSystemId());
        else if (node instanceof HtmlProcessingInstruction t) instruction(d, t.getTarget(), t.getData());
        else if (node instanceof org.jsoup.nodes.Element e) {
            var attrs = new TreeMap<String, String>();
            for (var a : e.attributes()) attrs.put(key(a.namespace(), a.getKey()), a.getValue());
            element(d, e.tag().namespace(), e.tagName(), attrs, e.childNodes());
        } else if (node instanceof org.jsoup.nodes.TextNode t) text(d, t.getWholeText());
        else if (node instanceof org.jsoup.nodes.DataNode t) text(d, t.getWholeData());
        else if (node instanceof org.jsoup.nodes.Comment c) comment(d, c.getData());
        else if (node instanceof org.jsoup.nodes.DocumentType t) doctype(d, t.name(), t.publicId(), t.systemId());
        else if (node instanceof org.jsoup.nodes.ProcessingInstruction t) instruction(d, t.target(), t.data());
        else if (node instanceof org.jsoup.nodes.XmlDeclaration t) instruction(d, t.name(), t.getWholeDeclaration());
        else if (node instanceof com.fleeksoft.ksoup.nodes.Element e) {
            var attrs = new TreeMap<String, String>();
            for (var a : e.attributes()) attrs.put(key(a.namespace(), a.getKey()), a.getValue());
            element(d, e.tag().namespace(), e.tagName(), attrs, e.childNodes());
        } else if (node instanceof com.fleeksoft.ksoup.nodes.TextNode t) text(d, t.getWholeText());
        else if (node instanceof com.fleeksoft.ksoup.nodes.DataNode t) text(d, t.getWholeData());
        else if (node instanceof com.fleeksoft.ksoup.nodes.Comment c) comment(d, c.getData());
        else if (node instanceof com.fleeksoft.ksoup.nodes.DocumentType t) doctype(d, t.name(), t.publicId(), t.systemId());
        else if (node instanceof com.fleeksoft.ksoup.nodes.XmlDeclaration t) instruction(d, t.name(), t.getWholeDeclaration());
        else if (node instanceof ch.digitalfondue.jfiveparse.Element e) {
            var attrs = new TreeMap<String, String>();
            for (var a : e.getAttributes()) attrs.put(key(a.getNamespace(), a.getName()), a.getValue());
            element(d, e.getNamespaceURI(), e.getNodeName(), attrs, e.getChildNodes());
        } else if (node instanceof ch.digitalfondue.jfiveparse.Text t) text(d, t.getData());
        else if (node instanceof ch.digitalfondue.jfiveparse.Comment c) comment(d, c.getData());
        else if (node instanceof ch.digitalfondue.jfiveparse.DocumentType t) doctype(d, t.getName(), t.getPublicId(), t.getSystemId());
        else if (node instanceof ch.digitalfondue.jfiveparse.ProcessingInstruction t) instruction(d, t.getTarget(), t.getData());
        else if (node instanceof org.w3c.dom.Element e) {
            var attrs = new TreeMap<String, String>();
            for (int i = 0; i < e.getAttributes().getLength(); i++) {
                var a = e.getAttributes().item(i);
                attrs.put(key(a.getNamespaceURI(), a.getNodeName()), a.getNodeValue());
            }
            element(d, e.getNamespaceURI(), e.getTagName(), attrs, children(e));
        } else if (node instanceof org.w3c.dom.Text t) text(d, t.getData());
        else if (node instanceof org.w3c.dom.Comment c) comment(d, c.getData());
        else if (node instanceof org.w3c.dom.DocumentType t) doctype(d, t.getName(), t.getPublicId(), t.getSystemId());
        else if (node instanceof org.w3c.dom.ProcessingInstruction t) instruction(d, t.getTarget(), t.getData());
        else throw new IllegalArgumentException("Unrecognized node " + node.getClass().getName());
    }
}
