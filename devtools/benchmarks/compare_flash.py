"""Run the same flash benchmark against two compiled cores, alternating JVM order."""

import argparse
import json
import math
import os
from pathlib import Path
from statistics import median
import subprocess
import tempfile

CASES = [
    "pr-co2-rich",
    "pr-rich-gas",
    "srk-dry-gas",
    "srk-rich-gas",
    "srk-trace-water",
    "cpa-three-phase",
    "electrolyte-gas-brine",
    "gerg-bubble",
    "gerg-dew",
    "eoscg-bubble",
]
PACKAGE = "neqsim.thermodynamicoperations.flashops"


def compare(before, after):
    """Reject numerical changes independently of measurements of elapsed time."""
    for state in (before, after):
        if not state["validationPassed"] or not 0 < state["medianMicros"] < math.inf:
            raise ValueError("Unqualified measurement")
    for a, b in zip(before["phases"], after["phases"], strict=True):
        if a["type"] != b["type"] or not abs(a["beta"] - b["beta"]) <= 1e-10:
            raise ValueError("Phase identity or fraction changed")
        for x, y in zip(a["x"], b["x"], strict=True):
            if not abs(x - y) <= 1e-10:
                raise ValueError("Phase composition changed")
    for key in ("densityKgM3", "enthalpyJ", "entropyJPerK", "gibbsEnergyJ"):
        if not math.isclose(before[key], after[key], rel_tol=1e-8, abs_tol=1e-8):
            raise ValueError(f"Check {key} before comparing timings")
    return after["medianMicros"] / before["medianMicros"]


def main():
    """Compile a common harness, then retain raw evidence and flag paired medians."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Baseline classes with resources, or core jar")
    parser.add_argument(
        "candidate", help="Candidate classes with resources, or core jar"
    )
    parser.add_argument(
        "--dependencies", required=True, help="Classpath without NeqSim"
    )
    parser.add_argument("--pairs", type=int, default=5)
    parser.add_argument("--cases", choices=CASES, nargs="+", default=CASES)
    parser.add_argument("--output", type=Path, default=Path("flash-comparison.json"))
    args = parser.parse_args()
    if args.pairs < 1:
        parser.error("Use at least one pair")
    src = (
        Path(__file__).resolve().parents[2]
        / "neqsim-process/src/test/java"
        / PACKAGE.replace(".", "/")
    )
    sources = [
        src / (name + ".java")
        for name in (
            "StabilityOptimizationBenchmark",
            "TPflashIncipientVlePerformanceBenchmark",
            "FlashRegressionBenchmark",
        )
    ]
    records = []
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(
            [
                "javac",
                "--release",
                "17",
                "-proc:none",
                "-d",
                tmp,
                "-cp",
                os.pathsep.join([args.candidate, args.dependencies]),
                *sources,
            ],
            check=True,
        )
        for i in range(args.pairs):
            pair = {}
            for label in ["base", "candidate"] if i % 2 == 0 else ["candidate", "base"]:
                output = Path(tmp) / f"{i}-{label}.json"
                cp = os.pathsep.join([tmp, getattr(args, label), args.dependencies])
                subprocess.run(
                    [
                        "java",
                        "-Xbatch",
                        "-Xms800m",
                        "-Xmx800m",
                        "-XX:ActiveProcessorCount=4",
                        "-cp",
                        cp,
                        PACKAGE + ".FlashRegressionBenchmark",
                        output,
                        *args.cases,
                    ],
                    check=True,
                    timeout=900,
                )
                pair[label] = json.loads(output.read_text())
            records.append(pair)
            args.output.write_text(json.dumps({"pairs": records}, indent=2))
    summary = {}
    for name in args.cases:
        ratios = [compare(r["base"][name], r["candidate"][name]) for r in records]
        ratio = median(ratios)
        summary[name] = {
            "medianRatio": ratio,
            "investigate": ratio > 1.05,
            "slowerPairs": sum(x > 1 for x in ratios),
        }
        print(name, f"{ratio:.4f}x", "INVESTIGATE" if ratio > 1.05 else "")
    args.output.write_text(json.dumps({"summary": summary, "pairs": records}, indent=2))


if __name__ == "__main__":
    main()
