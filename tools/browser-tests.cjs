// Execute the Gradle JS and Wasm/JS test binaries in local browser engines. Serve only
// these generated modules on loopback. The server closes even when a test fails.
const fs = require("node:fs");
const http = require("node:http");
const path = require("node:path");
const { once } = require("node:events");
const { root, withBrowsers } = require("./browser-helper.cjs");

const modules = new Map();
const build = path.join(root, "build");
const suites = [];
for (const project of ["", "kotag-sanitizer"]) {
    for (const target of ["js", "wasm"]) suites.push(prepare(project, target));
}

function prepare(project, target) {
    const name = "kotag" + (project ? "-" + project : "") + "-test";
    const prefix = "/" + target + "/" + name + "/";
    const dir = path.join(build, target, "packages", name, "kotlin");
    const result = path.join(root, project, "build", "test-results", target === "js" ? "jsNodeTest" : "wasmJsNodeTest");
    const count = fs.readdirSync(result).filter(file => /^TEST-.*\.xml$/.test(file))
        .reduce((n, file) => n + (fs.readFileSync(path.join(result, file), "utf8").match(/<testcase /g) || []).length, 0);
    if (!count) throw Error("Run jsNodeTest and wasmJsNodeTest first");
    const scripts = [];
    // Load the compiler's UMD dependencies first, including opt-in test libraries.
    function load(file) {
        if (path.basename(file) !== file) throw Error("Unexpected module path");
        const url = prefix + file;
        if (modules.has(url)) return;
        const data = fs.readFileSync(path.join(dir, file));
        modules.set(url, data);
        if (target === "js") {
            const header = /define\(\[([^\]]*)\], factory\)/.exec(data.toString("utf8"));
            if (!header) throw Error("Missing UMD dependency list in " + file);
            for (const match of header[1].matchAll(/'\.\/([^']+\.js)'/g)) load(match[1]);
            scripts.push(url);
        }
    }
    if (target === "js") load(name + ".js");
    else {
        for (const suffix of [".mjs", ".wasm", ".js-builtins.mjs", ".import-object.mjs"]) load(name + suffix);
        load("custom-formatters.js");
    }
    return {name, target, count, scripts, wasmModule: prefix + name + ".mjs"};
}
const server = http.createServer((request, response) => {
    response.setHeader("Content-Security-Policy", "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; connect-src 'self'; img-src 'self'");
    if (request.url === "/favicon.ico") return response.writeHead(204).end();
    if (request.url === "/") {
        response.setHeader("Content-Type", "text/html");
        return response.end("<!doctype html><meta charset=utf-8><title>Kotag tests</title>");
    }
    const file = modules.get(request.url);
    if (!file) return response.writeHead(404).end();
    response.setHeader("Content-Type", request.url.endsWith(".wasm") ? "application/wasm" : "text/javascript; charset=utf-8");
    response.end(file);
});

async function execute({target, scripts, wasmModule}) {
    const tests = [];
    const scope = [];
    // The Kotlin test framework detects this Jasmine-compatible registration API.
    // Kotlin/Wasm expects the host's test namespace. Use the detected adapter unchanged.
    globalThis.kotlinTest = {adapterTransformer: adapter => adapter};
    globalThis.describe = (name, fn) => {
        scope.push(name);
        try { fn(); } finally { scope.pop(); }
    };
    globalThis.it = (name, fn) => tests.push({name: [...scope, name].join("."), fn});
    globalThis.xit = globalThis.xdescribe = name => { throw Error("Unexpected skipped test " + name); };
    if (target === "js") {
        for (const url of scripts) {
            await new Promise((resolve, reject) => {
                const script = document.createElement("script");
                script.onload = resolve;
                script.onerror = () => reject(Error("Cannot load " + url));
                script.src = url;
                document.head.appendChild(script);
            });
        }
    } else {
        const binary = await import(wasmModule);
        binary.startUnitTests();
    }
    const failures = [];
    for (const {name, fn} of tests) {
        try { await fn(); } catch (e) { failures.push(name + " " + String(e)); }
    }
    return {count: tests.length, failures};
}

async function run() {
    server.listen(0, "127.0.0.1");
    await once(server, "listening");
    try {
        const url = "http://127.0.0.1:" + server.address().port;
        await withBrowsers(async (page, engine, version) => {
            const errors = [];
            page.on("pageerror", e => errors.push(String(e)));
            for (const suite of suites) {
                await page.goto(url);
                const {count, failures} = await page.evaluate(execute, suite);
                console.log(engine, version, suite.name, suite.target, (count - failures.length) + "/" + suite.count);
                if (errors.length || failures.length || count !== suite.count) {
                    throw Error([engine, suite.name, suite.target, "registered " + count + " tests", ...errors, ...failures].join("\n"));
                }
            }
        }, {offline: false});
    } finally {
        server.close();
    }
}
run().catch(e => { console.error(e); process.exitCode = 1; });
