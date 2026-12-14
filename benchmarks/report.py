"""Turn JMH JSON and/or release benchmark logs into small CSV files with all timed samples."""
from argparse import ArgumentParser
import csv
import json
from math import isfinite
from pathlib import Path
from statistics import median


def write_jvm(source, dest):
    rows = json.loads(source.read_text(encoding="utf-8"))
    if not rows:
        raise ValueError(f"No JMH results in {source}")
    results = []
    seen = set()
    for row in rows:
        metric = row["primaryMetric"]
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        if metric["scoreUnit"] != "us/op" or alloc["scoreUnit"] != "B/op":
            raise ValueError(f"Unexpected units for {row['benchmark']}")
        suite, method = row["benchmark"].split(".")[-2:]
        page = row.get("params", {}).get("page", "articles")
        identity = suite, page, method
        if identity in seen:
            raise ValueError(f"Duplicated measurement for {identity}")
        seen.add(identity)
        series = []
        for values in (metric, alloc):
            samples = values["rawData"]
            if not samples or not all(fork and all(isfinite(n) and n >= 0 for n in fork) for fork in samples):
                raise ValueError(f"Invalid samples for {identity}")
            series.append(" | ".join(" ".join(f"{n:.6f}" for n in fork) for fork in samples))
        results.append([suite, page, method, f"{metric['score']:.6f}", f"{metric['scoreError']:.6f}",
                        f"{alloc['score']:.2f}", f"{alloc['scoreError']:.2f}", *series])
    with (dest / "jvm.csv").open("w", newline="", encoding="utf-8") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["suite", "page", "method", "mean_us", "error_us", "bytes_per_op",
                         "error_bytes_per_op", "samples_us_by_fork", "samples_bytes_by_fork"])
        writer.writerows(sorted(results))
    print(f"Wrote {len(results)} JMH scores")


def read_kmp_run(node, macos):
    expected = {"small", "articles", "table", "text", "entities", "recovery", "mixed",
                "cern", "servo", "github", "xwiki", "yahoo", "wiki", "rfc9110"}
    results = {}
    for path in (node, macos):
        runtime = "macosArm64" if path == macos else None
        for line in path.read_text(encoding="utf-8").splitlines():
            if line.startswith("> Task :benchmarks:jsNodeProductionRun"):
                runtime = "js"
            if line.startswith("> Task :benchmarks:wasmJsNodeProductionRun"):
                runtime = "wasmJs"
            fields = line.split(",")
            if len(fields) != 6 or fields[0] not in expected:
                continue
            page, size, engine, score, samples, fingerprint = fields
            values = [float(n) for n in samples.split()]
            key = runtime, page, engine
            if key in results:
                raise ValueError(f"Duplicated measurement for {key}")
            failed = score == "ERROR" and not samples and fingerprint.startswith("ERROR ")
            if not failed and (len(values) != 8 or not all(isfinite(n) and n > 0 for n in values)
                               or not isfinite(float(score)) or abs(median(values) - float(score)) > 1e-6):
                raise ValueError(f"Inconsistent benchmark data for {key}")
            results[key] = int(size), values, fingerprint
    for runtime in ["js", "wasmJs", "macosArm64"]:
        for page in expected:
            for engine in ("kotag", "ksoup"):
                if (runtime, page, engine) not in results:
                    raise ValueError(f"Missing score for {runtime} {page} {engine}")
    if len(results) != len(expected) * 3 * 2:
        raise ValueError("Unexpected engine or runtime")
    return results


def write_kmp(nodes, macos, dest):
    runs = [read_kmp_run(node, mac) for node, mac in zip(nodes, macos)]
    sizes = {}
    jvm = {}
    if (dest / "equivalence.csv").exists():
        with (dest / "equivalence.csv").open(newline="", encoding="utf-8") as file:
            jvm = {row["page"]: row for row in csv.DictReader(file)}
    with (dest / "kmp.csv").open("w", newline="", encoding="utf-8") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["runtime", "page", "utf16_units", "engine", "median_us", "samples_us_by_process",
                         "serialization", "preflight_error"])
        for key in sorted(runs[0]):
            runtime, page, engine = key
            groups = []
            if len({run[key][2] for run in runs}) != 1:
                raise ValueError(f"Different serializations across processes for {key}")
            for run in runs:
                size, samples, fingerprint = run[key]
                if sizes.setdefault(page, size) != size:
                    raise ValueError(f"Inconsistent input sizes for {page}")
                groups.append(samples)
            if fingerprint.startswith("ERROR "):
                print(f"No timing for {key}: {fingerprint}")
                writer.writerow([runtime, page, sizes[page], engine, "", "", "", fingerprint[6:]])
                continue
            center = median(value for group in groups for value in group)
            text = " | ".join(" ".join(f"{v:.6f}" for v in group) for group in groups)
            if jvm and fingerprint != jvm[page][engine + "_serialization"]:
                print(f"Serialization differs from JVM for {key}")
            writer.writerow([runtime, page, sizes[page], engine, f"{center:.6f}", text, fingerprint, ""])
    failed = sum(not samples for _, samples, _ in runs[0].values())
    print(f"Wrote {len(runs[0]) - failed} scores and {failed} preflight failures. Runs per platform = {len(runs)}")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--jmh", type=Path, help="JMH -prof gc -rf json output")
    parser.add_argument("--node", type=Path, action="append", default=[],
                        help="Gradle --console=plain log containing both Node runs. Repeat for fresh processes.")
    parser.add_argument("--macos", type=Path, action="append", default=[],
                        help="CSV written by the macOS ARM64 executable. Supply one per --node.")
    parser.add_argument("--out", type=Path, default=Path("benchmarks/build/results"))
    args = parser.parse_args()
    if len(args.node) != len(args.macos) or not (args.node or args.jmh):
        parser.error("Pass --jmh, the pair --node and --macos, or all three")
    args.out.mkdir(exist_ok=True, parents=True)
    if args.jmh:
        write_jvm(args.jmh, args.out)
    if args.node:
        write_kmp(args.node, args.macos, args.out)
