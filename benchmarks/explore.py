"""Build a self-contained, offline comparison of the checked-in benchmark results."""
from argparse import ArgumentParser
import csv
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent


def render(results, output):
    data = {}
    names = ["jvm", "kmp", "equivalence"]
    if (results / "footprints.csv").is_file():
        names.append("footprints")
    for name in names:
        with (results / (name + ".csv")).open(encoding="utf-8", newline="") as source:
            data[name] = list(csv.DictReader(source))
        if not data[name]:
            raise ValueError(f"No data in {source.name}")
    template = (HERE / "explore.html").read_text(encoding="utf-8")
    # Keep CSV strings inert even if the input contains an HTML end tag.
    payload = json.dumps(data, separators=(",", ":")).replace("<", "\\u003c")
    output.parent.mkdir(exist_ok=True, parents=True)
    output.write_text(template.replace("/* results */null", payload), encoding="utf-8")
    print(output)


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--results", type=Path, default=HERE / "results")
    parser.add_argument("--out", type=Path, default=HERE.parent / "build" / "reports" / "benchmarks.html")
    args = parser.parse_args()
    render(args.results, args.out)
