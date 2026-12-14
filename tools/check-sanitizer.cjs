// Check sanitized JVM output with independent browser tree builders and URL parsers.
// Use an inert document and never insert a fragment into the live page.
const fs = require("node:fs");
const path = require("node:path");
const { dir, withBrowsers } = require("./browser-helper.cjs");

function read(name, count) {
    const rows = fs.readFileSync(path.join(dir, name + ".tsv"), "utf8").split(/\r?\n/);
    if (rows.pop() !== "" || rows.length !== count) throw Error("Incomplete " + name + " export");
    return rows.map(line => {
        const [label, policy, content] = line.split("\t");
        return { label, policy, html: Buffer.from(content, "base64").toString("utf8") };
    });
}

// Runs inside each engine. This intentionally shares no allowlist or URL code with Kotlin.
function inspect(rows) {
    const basic = "p br strong b em i s u code pre blockquote ul ol li";
    const markdown = basic + " hr a img h1 h2 h3 h4 h5 h6";
    const github = markdown + " del ins kbd sub sup mark details summary div section span" +
        " table caption thead tbody tfoot tr th td dl dt dd input";
    const tags = {
        PlainText: new Set(), Basic: new Set(basic.split(" ")),
        Markdown: new Set(markdown.split(" ")), GitHub: new Set(github.split(" ")),
    };
    const inert = document.implementation.createHTMLDocument("");
    const base = "https://sanitizer.invalid/article/";
    const container = inert.createElement("div");
    const classValues = {
        code: /^language-[\w+.#-]{1,64}$/,
        div: /^markdown-alert markdown-alert-(note|tip|important|warning|caution)$/,
        p: /^markdown-alert-title$/, section: /^footnotes$/, sup: /^footnote-ref$/, a: /^footnote-backref$/,
    };
    function attribute(tag, name, value, policy, ids) {
        if (policy === "Basic") return false;
        switch (name) {
            case "href": case "src": {
                if (!value || value.startsWith("//") || /[\x00-\x20\\]/.test(value)) return false;
                const url = new URL(value, base);
                if (url.username || url.password) return false;
                if (name === "src") return tag === "img" && url.protocol === "https:";
                return tag === "a" && ["http:", "https:", "mailto:"].includes(url.protocol);
            }
            case "title": return tag === "a" || tag === "img";
            case "alt": return tag === "img";
            case "height": case "width": return tag === "img" && /^\d+$/.test(value) && +value > 0 && +value <= 8192;
            case "start": return tag === "ol" && /^-?\d+$/.test(value);
            case "rel": return tag === "a" && value === "nofollow";
            case "class": return (policy === "GitHub" || tag === "code") && classValues[tag]?.test(value);
        }
        if (policy !== "GitHub") return false;
        switch (name) {
            case "id":
                if (!/^(a|li|h[1-6])$/.test(tag) || !value.startsWith("user-content-") || ids.has(value)) return false;
                ids.add(value);
                return true;
            case "checked": case "disabled": return tag === "input" && value === "";
            case "type": return tag === "input" && value === "checkbox";
            case "open": return tag === "details" && value === "";
            case "align": return /^(td|th)$/.test(tag) && ["left", "center", "right"].includes(value);
            case "colspan": case "rowspan":
                return /^(td|th)$/.test(tag) && /^\d+$/.test(value) && +value > 0 && +value <= 100;
            case "aria-label": return tag === "a";
            default: return false;
        }
    }
    let count = 0;
    for (const {label, policy, html} of rows) {
        let markup = html;
        for (let pass = 1; pass <= 3; pass++) {
            container.innerHTML = markup;
            const ids = new Set();
            const walker = inert.createTreeWalker(container, NodeFilter.SHOW_ALL);
            for (let node; (node = walker.nextNode());) {
                if (node.nodeType === Node.TEXT_NODE) continue;
                const tag = node.localName;
                if (node.namespaceURI !== "http://www.w3.org/1999/xhtml" || !tags[policy].has(tag)) {
                    throw Error([label, pass, "unexpected node", node.nodeName].join(" "));
                }
                if (tag === "input" && (!node.disabled || node.type !== "checkbox")) throw Error(label + " form control");
                if (tag === "img" && !node.hasAttribute("src")) throw Error(label + " missing source");
                for (const a of node.attributes) {
                    if (a.namespaceURI || !attribute(tag, a.name, a.value, policy, ids)) {
                        throw Error([label, pass, tag, "unexpected attribute or value", a.name].join(" "));
                    }
                }
            }
            markup = container.innerHTML;
            count++;
        }
    }
    return count;
}

async function run() {
    const cases = read("sanitizer", 21647);
    await withBrowsers(async (page, engine, version) => {
        let checks = 0;
        const errors = [];
        page.on("pageerror", e => errors.push(String(e)));
        for (let i = 0; i < cases.length; i += 500) {
            checks += await page.evaluate(inspect, cases.slice(i, i + 500));
        }
        if (checks !== cases.length * 3 || errors.length) throw Error("Incomplete checks " + errors.join(", "));
        console.log(engine, version, cases.length, "fragments,", checks, "DOM inspections passed");
    });
}

run().catch(e => { console.error(e); process.exitCode = 1; });
