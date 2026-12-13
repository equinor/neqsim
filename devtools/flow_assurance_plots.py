"""Plot runChemistry or runFlowAssurance results locally, with optional PT envelope."""

import argparse
import json
from pathlib import Path


def plot(data, envelope=None):
    """Return a Matplotlib figure without interpolating across absent values."""
    from matplotlib import pyplot as plt

    if "history" in data and "hydrateBasis" in data:
        history = data["history"]
        fig, axes = plt.subplots(4, 1, sharex=True, figsize=(10, 9), layout="constrained")
        times = [row["time_s"] for row in history]
        for ax, field, label in zip(
            axes,
            ("temperature_C", "pressure_bara", "hydrateMargin_C", "waxMargin_C"),
            ("Temperature (°C)", "Pressure (bara)", "Hydrate margin (°C)", "Wax margin (°C)"),
            strict=True,
        ):
            for index in range(len(history[0]["sections"])):
                values = [row["sections"][index][field] for row in history]
                ax.plot(times, values, label=f"Section {index}")
            ax.axvline(data["inputs"]["shutIn_s"], color="grey", linestyle="--")
            if "Margin" in field:
                ax.axhline(0, color="firebrick", linestyle=":")
                crossing = data.get(field.split("Margin")[0] + "Crossing")
                if crossing:
                    ax.axvline(crossing["time_s"], color="firebrick", linestyle=":")
            ax.set_ylabel(label)
            ax.grid(alpha=0.2)
        axes[-1].set_xlabel("Elapsed time (s) · dashed line marks restart")
        if len(history[0]["sections"]) <= 8:
            axes[0].legend(loc="upper left", bbox_to_anchor=(1, 1))
        return fig

    fig, ax = plt.subplots(figsize=(9, 5), layout="constrained")
    if "profile" in data:
        points = data["profile"]
        for key, label in [
            ("temperature_C", "Operating"),
            ("wat_C", "Wax onset"),
            ("hydrate_C", "Hydrate onset"),
        ]:
            if any(p.get(key) is not None for p in points):
                ax.plot(
                    [p.get(key) for p in points],
                    [p["pressure_bara"] for p in points],
                    "o-",
                    label=label,
                )
        for branch, points in (envelope or {}).items():
            ax.plot(
                [p["temperature_C"] for p in points],
                [p["pressure_bara"] for p in points],
                "--",
                label=branch,
            )
        ax.set(xlabel="Temperature (°C)", ylabel="Absolute pressure (bar)")
    else:
        groups = {}
        for row in data["points"]:
            station = json.dumps(row["station"], sort_keys=True)
            groups.setdefault(station, []).append(row)
        for i, rows in enumerate(groups.values(), 1):
            rows.sort(key=lambda row: row["injectionVolumeFraction"])
            names = sorted({name for row in rows for name in row["minerals"]})
            for name in names:
                values = [r["minerals"].get(name, {}).get("initialSI") for r in rows]
                if any(isinstance(v, (int, float)) for v in values):
                    ax.plot(
                        [r["injectionVolumeFraction"] for r in rows],
                        [v if isinstance(v, (int, float)) else None for v in values],
                        ".-",
                        label=f"{name} · station {i}",
                    )
        ax.axhline(0, color="#545454", linestyle="--")
        ax.set(
            xlabel="Injection water volume fraction", ylabel="Initial saturation index"
        )
    ax.grid(alpha=0.2)
    ax.legend(loc="upper left", bbox_to_anchor=(1, 1))
    return fig


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("response", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--envelope", type=Path)
    args = parser.parse_args()
    payload = json.loads(args.response.read_text(encoding="utf-8"))
    curves = (
        json.loads(args.envelope.read_text(encoding="utf-8")) if args.envelope else None
    )
    plot(payload.get("data", payload), curves).savefig(args.output, dpi=180)
