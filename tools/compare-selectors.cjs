// Optional comparison against local, offline browser engines. The only document is generated here.
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");
const { dir, lib, withBrowsers } = require("./browser-helper.cjs");

function pageHtml() {
    let n = 0;
    let s = '<!doctype html><html id=html lang=en><head id=head></head><body id=body><main id=main>';
    for (let k = 0; k < 6; k++) {
        s += '<section id=s' + k + ' class="box ' + (k % 2 ? 'even' : 'odd') + '">';
        for (let j = 0; j < 20; j++) {
            const tag = ['article', 'div', 'aside', 'div'][j % 4];
            s += '<' + tag + ' id="a' + n++ + '" class="card ' + (j % 3 ? 'regular' : 'hot') +
                '" data-key="Abc-' + j + '" ' + (j % 2 ? '' : ' lang=fr') + '>';
            if (j % 4 !== 1) s += '<span id=span' + n + '><em id=e' + n + '>x</em></span>';
            s += '<!--x--> text <p id=p' + n + '><a id=l' + n + ' ' + (j % 5 ? 'href=/a' : '') +
                '>Link</a></p></' + tag + '>\n';
        }
        s += '</section>';
    }
    return s + '</main><aside id=after></aside><svg id=svg><linearGradient id=g xlink:href="#g" ' +
        'viewBox="1"></linearGradient></svg><ol id=ol><li id=i><li id=j><li id=k></ol></body></html>';
}

function queries() {
    let seed = 99939;
    function pick(options) {
        seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
        return options[seed % options.length];
    }
    const names = ['a', 'p', 'span', 'section', 'div', '*', 'main', 'em', '*', 'aside', 'article', '.card',
        '.box', '.hot', '.regular', '.odd', '#s0', '#a0', '[data-key]', '[data-key^="a" i]', '[lang]',
        'a:link', ':scope', ':root'];
    const suffix = ['', ':last-child', ':first-child', ':nth-child(3n-1)', ':nth-child(odd of .hot, aside)',
        ':nth-last-child(-2n+11)', ':last-of-type', ':not(.odd,.hot)', ':nth-of-type(3n+1)', ':empty',
        ':lang(fr)', ':lang(en)', ':is(.card, em, section)', ':only-child', ':has(> span)', ':has(+ div)',
        ':has(> p > a[href])', ':has(~ .regular span)', ':has(.hot, a:link)', ':has(:scope > span)',
        ':not(:has(span))', ':where(#s1,.hot,div)'];
    const probes = ['#s0:has(> div > p a)', ':scope > section', ':scope *', ':scope', '*',
        ':not(:is(.hot,section)):has(> p)', ':root', '#s0 ~ section:has(+ section)', ':has(:scope > .box)',
        ':is(:oops, .hot)', 'linearGradient', 'lineargradient', '[viewBox]', '[viewbox]', '[xlink\\:href]',
        '[*|href]', '[|href]', 'a:nth-child(odd of :is(a,div))', 'li:has(~ li + li)',
        'div:not(.foo, :has(div))', 'article + div:has(~ div span)', '.box:has(:not(.hot) > p)',
        'div:nth-child(0n+2)', 'section:not(.odd) .card + div > p'];
    const result = new Set();
    for (const q of probes) for (const root of ['doc', 'main', 's0', 'a0']) result.add(root + '\t' + q);
    const make = () => pick(names) + pick(suffix);
    for (let i = 0; i < 4200; i++) {
        let q = make();
        for (let n = pick([0, 1, 1, 2, 2, 3]); n > 0; n--) q += pick([' ', ' > ', ' ~ ', ' + ']) + make();
        if (i % 5 === 0) q += ', ' + make();
        result.add(pick(['doc', 'doc', 'main', 's0', 'a0', 'doc', 'main']) + '\t' + q);
    }
    return Array.from(result);
}

const forms = `<!doctype html><main id=main>
    <form id=f><input id=a name=g type=RADIO checked required><input id=b name=G type=radio checked>
    <input id=c type=radio checked><input id=d type=radio name='' checked>
    <input id=e name=g type=radio checked form=missing><input type=radio name=z id=no>
    <button id=button>default</button><button type=submit id=other>next</button>
    <input type=checkbox id=cb checked><input type=hidden required id=h></form>
    <input id=j name=g type=radio checked form=f><input id=k name=g type=radio checked>
    <select id=choices required><option selected id=one>One<option selected id=two>Two</select>
    <progress id=p></progress><progress value=0 id=q></progress>
    <fieldset id=fs disabled><legend id=l><input id=u></legend><input id=v></fieldset>
    <textarea id=t></textarea></main>`;
const formQueries = ["doc", "f", "choices"].flatMap(id =>
    [":checked", ":default", ":indeterminate", ":required", ":optional", ":disabled", ":enabled"]
        .map(q => id + "\t" + q));

function prepare(name, html, cases) {
    fs.writeFileSync(path.join(dir, "page.html"), html);
    fs.writeFileSync(path.join(dir, "queries.tsv"), cases.join("\n") + "\n");
    const result = execFileSync("java", ["-cp", lib, "io.heapy.kotag.benchmarks.CompareSelectors", dir], {encoding: "utf8"});
    const answers = result.replace(/\r/g, "").split("\n").slice(0, -1);
    if (answers.length !== cases.length) throw Error("Truncated JVM run");
    return {name, html, cases, answers};
}

async function run() {
    const checks = [prepare("generated", pageHtml(), queries()), prepare("forms", forms, formQueries)];
    await withBrowsers(async (page, engine, version) => {
        for (const {name, html, cases, answers} of checks) {
            await page.setContent(html);
            const browserAnswers = await page.evaluate(rows => rows.map(row => {
                const [root, css] = row.split("\t");
                const container = root === "doc" ? document : document.getElementById(root);
                try {
                    return Array.from(container.querySelectorAll(css), e => e.id).join(",");
                } catch (e) {
                    if (e.name !== "SyntaxError") throw e;
                    return "SYNTAX";
                }
            }), cases);
            const diffs = [];
            cases.forEach((q, i) => {
                if (answers[i] !== browserAnswers[i]) diffs.push({q, kotlin: answers[i], browser: browserAnswers[i]});
            });
            console.log(engine, version, name, (cases.length - diffs.length) + "/" + cases.length);
            fs.writeFileSync(path.join(dir, engine + "-" + name + ".json"), JSON.stringify(diffs, null, 2));
            if (diffs.length) console.log(diffs.slice(0, 5));
        }
    });
}
run().catch(e => { console.error(e); process.exitCode = 1; });
