"""Pin the benchmark corpus and generate identical decoded strings for all runtimes."""
from base64 import b64decode
import gzip
from hashlib import sha256
import json
from pathlib import Path
import subprocess

BUILD = Path(__file__).resolve().parent / "build"
PARSE5 = "repos/inikulin/parse5/contents/test/data/location-info/{}/data.html?ref=1f6011aa3dd81f6d960ff4cc6d604a78977fae81"
JSOUP = "repos/jhy/jsoup/contents/src/test/resources/htmltests/{}.html.gz?ref=d90d57521d931db7bf7ee464a4c0a1a9293db088"
SERVO = "repos/servo/html5ever/contents/html5ever/data/bench/servo.org.html?ref=492f52a02fd07c2321e59ccff90038e26b9c90bc"
INPUTS = {
    # SHA-256 covers downloaded bytes, before gzip decompression or newline conversion.
    "cern": (PARSE5.format("cern"), "661f7fd78d69f9d9180837d4a75d89ad88e3e6fea6ee32340dc7fc0c282ed1e2"),
    "servo": (SERVO, "6585f98dedb44d8c7a8df3667eb7adc46664c181446cf8a432864265969b9bb0"),
    "github": (PARSE5.format("github-parse5"), "7e19a6a26f9f563988f5aa7a79369c846e18e41cf67ff46c311d012116f1777f"),
    "xwiki": (JSOUP.format("xwiki-1324"), "a932a56cbf73499fdbe01d1915bb5de495e2da53b1b2d00bcddf7dcf81fe3df1"),
    "yahoo": (JSOUP.format("yahoo-jp"), "3cdaefecdc5595d671b37fb8b59c7e1181e0af2da4c7daa2507f337ff4879991"),
    "wiki": (PARSE5.format("wiki-42"), "cbe27182a5f181b37c1548cf7a686e2dbb1c80f2b205f16c33cdeaa6be379085"),
    "rfc9110": ("https://www.rfc-editor.org/rfc/rfc9110.html",
                "d431760660ea44e130f6e919dab216df2d0b3a490567a98089267523368fe1e5"),
}


def read(name, url, expected):
    compressed = ".gz?" in url
    file = BUILD / "inputs" / (name + (".html.gz" if compressed else ".html"))
    if file.exists():
        data = file.read_bytes()
    elif url.startswith("https://"):
        data = subprocess.check_output(["curl", "-fsSL", url])
    else:
        blob = json.loads(subprocess.check_output(["gh", "api", url]))
        data = b64decode(blob["content"])
    if sha256(data).hexdigest() != expected:
        raise ValueError(f"{file} differs from the pinned input for {name}")
    if not file.exists():
        file.write_bytes(data)
    if compressed:
        data = gzip.decompress(data)
    print(f"{name}: verified {len(data)} HTML bytes")
    return data.decode("utf-8")


def generate():
    (BUILD / "inputs").mkdir(exist_ok=True, parents=True)
    lines = ["package io.heapy.kotag.benchmarks", "", "internal fun recordedPage(name: String): String? = when (name) {"]
    for name, (url, digest) in INPUTS.items():
        html = read(name, url, digest)
        lines.append(f'    "{name}" -> buildString {{')
        # Escape as data, and stay below the JVM constant pool string limit.
        for i in range(0, len(html), 9000):
            piece = html[i:i + 9000]
            text = r"\u000c".join(json.dumps(s)[1:-1] for s in piece.split("\f"))
            text = text.replace("$", r"\$")
            lines.append(f'        append("{text}")')
        lines.append("    }")
    lines.extend(["    else -> null", "}", ""])
    dest = BUILD / "generated" / "pages" / "RecordedPages.kt"
    dest.parent.mkdir(exist_ok=True, parents=True)
    dest.write_text("\n".join(lines), encoding="utf-8")


if __name__ == "__main__":
    generate()
