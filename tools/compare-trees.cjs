// Compare the same strict WPT dumps as TreeComparison and the timed trees.
// Run in a detached document. No fixture is ever assigned to the live page.
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");
const { root, dir, lib, withBrowsers } = require("./browser-helper.cjs");

function cases() {
    const data = execFileSync("java", ["-cp", lib, "io.heapy.kotag.benchmarks.TreeComparison", "--browser"], {
        encoding: "utf8", maxBuffer: 32 * 1024 * 1024, cwd: root
    });
    const decode = s => Buffer.from(s, "base64").toString("utf8");
    const suites = {documents: [], fragments: [], workloads: []};
    for (const row of data.trimEnd().split(/\r?\n/)) {
        const [suite, label, ns, tag, input, result] = row.split("\t");
        suites[suite].push({label, ns, tag, html: decode(input), expected: decode(result)});
    }
    if (suites.documents.length !== 1725 || suites.fragments.length !== 206 || suites.workloads.length !== 16) {
        throw Error("Truncated or unexpected JVM export");
    }
    return suites;
}

// Executed via page.evaluate. Read DOM nodes directly, avoiding outerHTML normalization.
function project(inputs) {
    const parser = new DOMParser();
    const prefixes = {
        "http://www.w3.org/1999/xhtml": "",
        "http://www.w3.org/2000/svg": "svg ",
        "http://www.w3.org/1998/Math/MathML": "math ",
        "http://www.w3.org/1999/xlink": "xlink ",
        "http://www.w3.org/XML/1998/namespace": "xml ",
        "http://www.w3.org/2000/xmlns/": "xmlns "
    };
    const prefix = uri => uri ? (prefixes[uri] ?? uri + " ") : "";
    return inputs.map(({ns, tag, html}) => {
        let parent;
        if (tag) {
            const inert = document.implementation.createHTMLDocument("");
            parent = inert.createElementNS(ns, tag);
            parent.innerHTML = html;
            if (parent instanceof HTMLTemplateElement) parent = parent.content;
        } else {
            parent = parser.parseFromString(html, "text/html");
        }
        const lines = [];
        function children(node, depth) {
            const pad = "| " + "  ".repeat(depth);
            for (const n of node.childNodes) {
                if (n.nodeType === Node.ELEMENT_NODE) {
                    lines.push(pad + "<" + prefix(n.namespaceURI) + n.localName + ">");
                    const attrs = Array.from(n.attributes, a => [prefix(a.namespaceURI) + a.localName, a.value]);
                    attrs.sort(([a], [b]) => a < b ? -1 : a > b ? 1 : 0);
                    for (const [name, value] of attrs) lines.push(pad + "  " + name + '="' + value + '"');
                    if (n instanceof HTMLTemplateElement) {
                        lines.push(pad + "  content");
                        children(n.content, depth + 2);
                    } else children(n, depth + 1);
                } else if (n.nodeType === Node.TEXT_NODE) {
                    lines.push(pad + '"' + n.data + '"');
                } else if (n.nodeType === Node.COMMENT_NODE) {
                    lines.push(pad + "<!-- " + n.data + " -->");
                } else if (n.nodeType === Node.DOCUMENT_TYPE_NODE) {
                    const ids = n.publicId || n.systemId ? ' "' + n.publicId + '" "' + n.systemId + '"' : "";
                    lines.push(pad + "<!DOCTYPE " + n.name + ids + ">");
                } else if (n.nodeType === Node.PROCESSING_INSTRUCTION_NODE) {
                    lines.push(pad + "<?" + n.target + " " + n.data + "?>");
                } else throw Error("Unexpected node type " + n.nodeType);
            }
        }
        children(parent, 0);
        return lines.join("\n");
    });
}

async function run() {
    const suites = cases();
    await withBrowsers(async (page, engine, version) => {
        for (const [suite, rows] of Object.entries(suites)) {
            const differences = [];
            const batchSize = suite === "workloads" ? 1 : 100;
            for (let i = 0; i < rows.length; i += batchSize) {
                const batch = rows.slice(i, i + batchSize);
                const trees = await page.evaluate(project, batch.map(({ns, tag, html}) => ({ns, tag, html})));
                if (trees.length !== batch.length) throw Error("Incomplete browser results");
                batch.forEach(({label, html, expected}, j) => {
                    if (trees[j] !== expected) differences.push({label, html, expected, actual: trees[j]});
                });
            }
            console.log(engine, version, suite, (rows.length - differences.length) + "/" + rows.length);
            fs.writeFileSync(path.join(dir, engine + "-" + suite + ".json"), JSON.stringify(differences, null, 2));
            if (differences.length) console.log(differences.slice(0, 10).map(d => d.label));
        }
    });
}

run().catch(e => { console.error(e); process.exitCode = 1; });
