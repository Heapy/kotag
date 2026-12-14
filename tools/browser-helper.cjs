// Use temporary headless browser profiles for generated and inert local data.
const fs = require("node:fs");
const path = require("node:path");
const { pathToFileURL } = require("node:url");

const root = path.resolve(__dirname, "..");
const dir = path.join(root, "build", "browser-check");
const lib = path.join(root, "benchmarks", "jmh", "build", "install", "jmh", "lib", "*");
const engines = process.argv.length > 2 ? process.argv.slice(2) : ["chromium", "webkit"];
fs.mkdirSync(dir, { recursive: true });

async function withBrowsers(check, {offline = true} = {}) {
    const resolve = name => require.resolve(name, {paths: [dir, __dirname]});
    for (const engine of engines) {
        if (!["chromium", "webkit", "firefox"].includes(engine)) throw Error("Unknown engine " + engine);
        const executablePath = process.env[engine.toUpperCase() + "_EXECUTABLE_PATH"];
        // A stock Firefox binary supports WebDriver BiDi. Playwright's Firefox build
        // uses its own protocol, so use Puppeteer only when a stock binary is supplied.
        const stockFirefox = engine === "firefox" && executablePath;
        const browser = stockFirefox
            ? await (await import(pathToFileURL(resolve("puppeteer-core")).href)).default.launch({
                browser: "firefox", headless: true, executablePath
            })
            : await require(resolve("playwright"))[engine].launch({headless: true, executablePath});
        try {
            const page = stockFirefox ? await browser.newPage() : await browser.newPage({offline});
            await check(page, engine, await browser.version());
        } finally {
            await browser.close();
        }
    }
}

module.exports = { dir, lib, root, withBrowsers };
