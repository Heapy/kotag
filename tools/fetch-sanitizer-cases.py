"""Extract only input strings from pinned test files for opt-in sanitization checks."""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import re
from fixture_data import fetch, literal

ROOT = Path(__file__).resolve().parents[1] / "build"
DEST = ROOT / "sanitizer-cases"
LOCK = Path(__file__).with_name("sanitizer.lock")


def dat_inputs(data):
    cases = re.findall(r"^#data\n(.*?)\n(?=#(?:errors?|document|config|method)\b)", data, re.M | re.S)
    if len(cases) != data.count("#data\n"):
        raise ValueError("Unrecognized WPT fixture")
    return cases


def reference_html(data):
    # Exercise the HTML side of each example without depending on a Markdown renderer.
    fence = chr(96) * 32
    pattern = rf"^{fence} example[^\n]*\n.*?^\.\n(.*?)^{fence}$"
    return [s.replace("→", "\t") for s in re.findall(pattern, data, re.M | re.S)]


def purify_inputs(data):
    # The locked revision contains a JSON array with a JS export and one trailing
    # comma. Parse it as data, never import, evaluate or run the file.
    match = re.fullmatch(r"export default (\[.*),\s*\];\s*", data, re.S)
    if not match:
        raise ValueError("Unrecognized DOMPurify fixture")
    return [case["payload"] for case in json.loads(match[1] + "]")]


def write(groups):
    dest = DEST / "sanitizer"
    dest.mkdir(parents=True, exist_ok=True)
    with (dest / "SanitizerInputs.kt").open("w", encoding="utf-8") as out:
        print("// Test inputs only. See docs/sanitizer.md for provenance and licenses.\n"
              "package io.heapy.kotag.sanitizer\n", file=out)
        for name, (strings, expected) in groups.items():
            if len(strings) != expected or not all(isinstance(s, str) for s in strings):
                raise ValueError(f"{name}: expected {expected} inputs, got {len(strings)}")
            print(f"internal fun {name}(): List<String> = listOf(", file=out)
            for s in strings:
                print(f"    {literal(s)},", file=out)
            print(")\n", file=out)
            print(f"{name}: {len(strings)} cases")


def main():
    raw = DEST / "raw"
    raw.mkdir(parents=True, exist_ok=True)
    (ROOT / "conformance").mkdir(exist_ok=True)
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    jobs = [(repo, name, sha) for repo, config in lock.items() for name, sha in config["files"].items()]
    with ThreadPoolExecutor(max_workers=4) as pool:
        files = {path.name: path.read_bytes().decode() for path in pool.map(lambda job: fetch(job, raw), jobs)}
    wpt = "web-platform-tests/wpt"
    trees = json.loads(LOCK.with_name("conformance.lock").read_text(encoding="utf-8"))[wpt]
    if trees["revision"] != lock[wpt]["revision"]:
        raise ValueError("Update both WPT revisions together")
    tree_inputs = []
    for name, sha in trees["files"].items():
        if name.endswith(".dat") and not name.startswith("scripted_"):
            path = fetch((wpt, name, sha), ROOT / "conformance")
            tree_inputs.extend(dat_inputs(path.read_bytes().decode()))
    write({
        "purifyInputs": (purify_inputs(files["expect.mjs"]), 223),
        "sanitizerInputs": ([case for name in lock[wpt]["files"] for case in dat_inputs(files[name])], 227),
        "treeInputs": (tree_inputs, 1967),
        "commonMarkHtml": (reference_html(files["commonmark-spec.txt"]), 655),
        "commonMarkJavaHtml": (reference_html(files["commonmark-java.txt"]), 652),
        "gfmHtml": (reference_html(files["gfm-spec.txt"]), 672),
    })


if __name__ == "__main__":
    main()
