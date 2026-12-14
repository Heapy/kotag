"""Download the pinned upstream data sets for the optional multiplatform conformance tests."""
from argparse import ArgumentParser
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import re
from fixture_data import fetch, github, literal

ROOT = Path(__file__).resolve().parents[1] / "build" / "conformance"
LOCK = Path(__file__).with_name("conformance.lock")
RELATIONAL = ("has-basic.html", "has-argument-with-explicit-scope.html", "has-relative-argument.html")
LOGICAL = ("is-where-basic.html", "is-where-not.html", "not-complex.html")
POSITIONAL = ("nth-child-large-negative-b-no-overflow.html",)
CLOSEST = "Element-closest.html"
FORMS = ("checked.html", "default.html", "disabled.html", "enabled.html", "indeterminate.html",
         "required-optional.html", "required-optional-hidden.html")
SUITES = {
    "html5lib/html5lib-tests": {"tokenizer": (".test",)},
    "web-platform-tests/wpt": {
        "html/syntax/parsing/resources": (".dat",),
        "dom/nodes": ("selectors.js", "ParentNode-querySelector-All-content.html", CLOSEST),
        "css/selectors": RELATIONAL + LOGICAL + POSITIONAL,
        "html/semantics/selectors/pseudo-classes": FORMS,
    },
}


def update_lock(lock):
    for repo, suite in SUITES.items():
        ref = lock[repo]["revision"]
        files = {}
        for directory, patterns in suite.items():
            items = github(f"repos/{repo}/contents/{directory}?ref={ref}")
            for item in items:
                name = item["name"]
                if any(name.endswith(p) if p.startswith(".") else name == p for p in patterns):
                    files[name] = item["sha"]
        lock[repo]["files"] = dict(sorted(files.items()))
    LOCK.write_text(json.dumps(lock, indent=2) + "\n", encoding="utf-8")


def write_fixtures(files, suite):
    # Embed data only in the opt-in test compilation. This also works on targets
    # without a file system. Keep strings below the JVM constant pool entry limit.
    dest = ROOT / "generated"
    dest.mkdir(exist_ok=True)
    with (dest / f"{suite}Fixtures.kt").open("w", encoding="utf-8") as out:
        print("package io.heapy.kotag\n", file=out)
        print(f"internal fun {suite}Fixtures(): Sequence<Pair<String, String>> = sequence {{", file=out)
        for path in sorted(files):
            raw = path.read_bytes().decode("utf-8")
            print(f"    yield({literal(path.name)} to buildString {{", file=out)
            for i in range(0, len(raw), 9000):
                print(f"        append({literal(raw[i:i + 9000])})", file=out)
            print("    })", file=out)
        print("}", file=out)


def extra_selectors():
    # The pinned selector tests use a small set of helper calls with literal arguments.
    # Fail on changes to that grammar instead of silently evaluating fewer cases.
    cases = []
    call = re.compile(r"(test_selector_all|compare_selector_all|test_selector|test_matches|test_closest)"
                      r"\((?:(\w+), )?'([^']+)', (.+)\);?")
    for name in RELATIONAL + LOGICAL:
        for line in (ROOT / name).read_text(encoding="utf-8").splitlines():
            if not line.strip().startswith(("test_", "compare_")):
                continue
            match = call.fullmatch(line.strip())
            if not match:
                raise ValueError(f"Unrecognized WPT instruction {line}")
            operation, root, css, expected = match.groups()
            if name in LOGICAL:
                # The logical fixtures use test_selector for a sorted set of IDs.
                # The :has fixtures use the same name for a single querySelector result.
                if operation != "test_selector" or not expected.startswith("["):
                    raise ValueError(f"Unrecognized logical selector assertion {line}")
                operation = "sorted_ids"
            if expected.startswith("["):
                ids = re.findall(r"\w+", expected)
            else:
                ids = [expected.strip("'")]
            cases.append(dict(file=name, root=root or "main", op=operation, selector=css, expect=ids))
    for name in POSITIONAL:
        for line in (ROOT / name).read_text(encoding="utf-8").splitlines():
            if not line.strip().startswith("assert_"):
                continue
            match = re.fullmatch(r'assert_(true|false)\((\w+)\.matches\("([^"]+)"\)\);', line.strip())
            if match:
                state, root, css = match.groups()
                cases.append(dict(file=name, root=root, op="test_matches", selector=css, expect=[state]))
                continue
            match = re.fullmatch(r'assert_array_equals\((\w+)\.querySelectorAll\("([^"]+)"\), \[(\w+)\]\);',
                                 line.strip())
            if not match:
                raise ValueError(f"Unrecognized positional selector assertion {line}")
            root, css, expected = match.groups()
            cases.append(dict(file=name, root=root, op="test_selector_all", selector=css, expect=[expected]))
    for line in (ROOT / CLOSEST).read_text(encoding="utf-8").splitlines():
        if not line.strip().startswith("do_test("):
            continue
        match = re.fullmatch(r"""do_test\((['"])(.*?)\1\s*,\s*"(\w+)"\s*,\s*"(\w*)"\);""", line.strip())
        if not match:
            raise ValueError(f"Unrecognized closest assertion {line}")
        _, css, root, target = match.groups()
        if css != ":invalid":  # Form constraint validation requires browser state.
            cases.append(dict(file=CLOSEST, root=root, op="test_closest", selector=css, expect=[target]))
    # Use the assertions before each fixture mutates the DOM.
    for name in FORMS:
        page = (ROOT / name).read_text(encoding="utf-8").split("document.", 1)[0]
        for css, ids in re.findall(r'testSelectorIdsMatch\("([^"]+)", (\[[^\]]*\])', page):
            cases.append(dict(file=name, op="test_selector_all", selector=css, expect=json.loads(ids)))
    data = ROOT / "extra-queries.json"
    data.write_text(json.dumps(cases, ensure_ascii=False), encoding="utf-8")
    print(f"{len(cases)} CSS and form-state assertions")
    return [data, ROOT / CLOSEST] + [ROOT / f for f in RELATIONAL + LOGICAL + POSITIONAL + FORMS]


def selector_fixtures():
    # Read the literal arrays from the pinned test suite. Never execute downloaded JS.
    script = (ROOT / "selectors.js").read_text(encoding="utf-8")
    document = ROOT / "ParentNode-querySelector-All-content.html"
    cases = []
    for group in ("invalidSelectors", "validSelectors"):
        part = script.split(f"var {group} = [", 1)[1].split("];", 1)[0]
        for entry in re.findall(r"^\s*\{name:.*?\},?\s*$", part, re.M | re.S):
            def field(key, default=None):
                m = re.search(r"\b" + key + r":\s*", entry)
                if not m:
                    return default
                # JS accepts an escaped underscore in a string, JSON doesn't.
                return json.JSONDecoder().raw_decode(entry[m.end():].replace(r"\_", "_"))[0]

            css = field("selector")
            if group == "invalidSelectors":
                cases.append({"selector": css})
                continue
            excluded = field("exclude", [])
            if "TEST_QSA" not in entry or "html" in excluded:
                continue
            # The browser harness injects non-HTML namespaces using JS and navigates to #target.
            if css.startswith(("#any-namespace ", "#no-namespace ")) or css == "#attr-presence [*|TiTlE]":
                continue
            for context in ("document", "element", "fragment"):
                if context in excluded or (css == ":target" and context != "fragment"):
                    continue
                cases.append({"selector": css, "context": context, "expect": field("expect")})
    data = ROOT / "queries.json"
    data.write_text(json.dumps(cases, ensure_ascii=False), encoding="utf-8")
    write_fixtures([document, data] + extra_selectors(), "selector")
    print(f"{len(cases)} static HTML selector cases")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--update-lock", action="store_true", help="Refresh blob IDs at the locked revisions")
    args = parser.parse_args()
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    if args.update_lock:
        update_lock(lock)
    ROOT.mkdir(parents=True, exist_ok=True)
    paths = []
    with ThreadPoolExecutor(max_workers=4) as pool:
        for repo in SUITES:
            suite = lock[repo]
            jobs = [(repo, name, sha) for name, sha in suite["files"].items()]
            paths.extend(pool.map(lambda job: fetch(job, ROOT), jobs))
            print(f"{repo} @ {suite['revision']}: verified {len(jobs)} files")
    write_fixtures([f for f in paths if f.suffix == ".test"], "tokenizer")
    write_fixtures([f for f in paths if f.suffix == ".dat"], "tree")
    selector_fixtures()
