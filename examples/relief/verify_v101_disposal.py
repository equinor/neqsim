"""Independently check the ten 20-second V-101 receipts and the fixed-boundary control."""

import argparse
import json
import math
import subprocess
import sys
from pathlib import Path

CASES = ("psv", "bdv", "simultaneous", "delayed", "wet")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_network_residuals(rows, policy, profile):
    """Recompute the frozen dry-network residual limits from receipt rows."""
    require(
        policy == {
            "max_iterations": 25,
            "absolute_pressure_tolerance_bara": 1e-7,
            "absolute_flow_tolerance_kg_s": 1e-8,
            "relative_tolerance": 1e-7,
        },
        "Unexpected network iteration policy",
    )
    active = [row for row in rows if row["psv_kg_s"] + row["bdv_kg_s"] > 1e-8]
    require(bool(active), "No active dry-network discharge")
    for row in active:
        psv = row["psv_network_backpressure_bara"]
        bdv = row["bdv_network_backpressure_bara"]
        boundary = row["network_boundary_bara"]
        pressure_scale = max(abs(psv), abs(boundary if bdv is None else bdv))
        flow_scale = max(row["psv_kg_s"], row["bdv_kg_s"])
        require(
            0 <= row["valve_coupling_pressure_residual_bara"]
            <= 1e-7 + 1e-7 * pressure_scale
            and 0 <= row["valve_coupling_flow_residual_kg_s"]
            <= 1e-8 + 1e-7 * flow_scale,
            f"Dry-network residual exceeded at {row['end_s']} s",
        )
    if profile == "reference":
        require(
            any(
                row["psv_network_backpressure_bara"] - row["network_boundary_bara"]
                > 1e-6
                or (
                    row["bdv_network_backpressure_bara"] is not None
                    and row["bdv_network_backpressure_bara"]
                    - row["network_boundary_bara"] > 1e-6
                )
                for row in active
            ),
            "Reference network has no independently observed pressure loss",
        )


def verify(
    path,
    case,
    dt,
    fixed,
    revision,
    energy_policy="conservative",
    network_profile="none",
):
    d = json.loads(path.read_text(encoding="utf-8"))
    require(
        d["case"] == case
        and d["dt_s"] == dt
        and d["fixed_boundary"] == fixed
        and d["source_revision"] == revision
        and d["vessel_energy_policy"] == energy_policy
        and d["network_profile"] == network_profile,
        f"Wrong case, build, energy policy, or network profile in {path}",
    )
    rows = d["rows"]
    require(len(rows) == round(20 / dt), f"Incomplete run in {path}")
    previous = d["tip_static_bara"]
    for i, row in enumerate(rows):
        start = i * dt
        require(abs(row["end_s"] - start - dt) < 1e-10, f"Broken clock in {path}")
        flange = d["tip_static_bara"] if fixed else previous
        if network_profile == "none":
            for key in ("valve_flange_bara", "bdv_flange_bara"):
                if key == "bdv_flange_bara" and case == "psv":
                    continue
                require(
                    abs(row[key] - flange) <= 1e-8,
                    f"Broken {key} connection at {start} s",
                )
        else:
            require(
                abs(row["network_boundary_bara"] - previous) <= 1e-8
                and abs(row["common_outlet_bara"] - previous) <= 1e-8,
                f"Broken finite-volume boundary at {start} s",
            )
            require(
                abs(
                    row["valve_flange_bara"]
                    - row["psv_network_backpressure_bara"]
                )
                <= 1e-8
                and row["psv_network_backpressure_bara"] + 1e-10 >= previous,
                f"Broken PSV network feedback at {start} s",
            )
            if case != "psv":
                require(
                    abs(
                        row["bdv_flange_bara"]
                        - row["bdv_network_backpressure_bara"]
                    )
                    <= 1e-8
                    and row["bdv_network_backpressure_bara"] + 1e-10 >= previous,
                    f"Broken BDV network feedback at {start} s",
                )
            require(
                row["network_converged"]
                and row["valve_coupling_converged"]
                and row["valve_coupling_iterations"]
                <= d["network_iteration_policy"]["max_iterations"],
                f"Unconverged dry network at {start} s",
            )
        require(
            0 <= row["lift_fraction"] <= 1 and row["condensate_kg"] >= 0,
            "Invalid equipment state",
        )
        if case == "psv" or start < (5 if case == "delayed" else 1):
            require(row["bdv_kg_s"] == 0, "Flow through a closed BDV")
        if case == "bdv":
            require(row["psv_kg_s"] == 0, "Flow through an immobilized PSV")
        # The independent steady dry-gas terminal boundary at the observed tip load.
        steady_tip = (
            d["tip_static_bara"]
            + d["tip_rated_rise_bar"] * (row["tip_kg_s"] / d["tip_rated_kg_s"]) ** 2
        )
        require(
            abs(max(row["header_bara"], d["tip_static_bara"]) - steady_tip)
            <= 1.00001e-6,
            "Terminal rating mismatch",
        )
        previous = row["header_bara"]
    for key, peak in d["peaks"].items():
        observed = max(rows, key=lambda row: row[key])
        require(
            observed[key] == peak["value"]
            and (
                peak["end_s"] is None
                if observed[key] == 0
                else observed["end_s"] == peak["end_s"]
            ),
            f"Incorrect {key} peak",
        )
    for total, flows in (
        ("admitted_kg", ("psv_kg_s", "bdv_kg_s")),
        ("drained_kg", ("drain_kg_s",)),
        ("discharged_kg", ("tip_kg_s",)),
    ):
        calculated = math.fsum(row[key] * dt for row in rows for key in flows)
        require(abs(calculated - d[total]) <= 1e-8, f"Incorrect integrated {total}")
    require(
        max(abs(row["mass_residual_kg"]) for row in rows) <= 1e-8
        and max(row["max_component_residual_mol"] for row in rows) <= 1e-8
        and max(abs(row["volume_residual_m3"]) for row in rows)
        <= 1e-5 * d["header_volume_m3"]
        and max(row["relative_energy_residual"] for row in rows) <= 1e-5,
        "Header inventory residual",
    )
    require(
        (d["numerical_status"] == "PASS") == all(d["numerical_checks"].values())
        and d["numerical_status"] in {"HOLD", "PASS"},
        "Inconsistent numerical status",
    )
    for tag, ledger in d["vessel_energy_ledger"].items():
        expected = ledger["initial_J"] + ledger["net_boundary_energy_J"]
        require(
            math.isclose(ledger["expected_J"], expected, rel_tol=1e-12, abs_tol=1e-6)
            and math.isclose(
                ledger["published_J"] - expected, ledger["final_debt_J"], abs_tol=1e-5
            )
            and math.isclose(
                ledger["max_abs_debt_J"] / max(abs(ledger["initial_J"]), 1.0),
                d["vessel_relative_energy_residuals"][tag],
                rel_tol=1e-12,
            ),
            f"Inconsistent source vessel energy ledger for {tag}",
        )
    if max(d["vessel_relative_energy_residuals"].values()) > 1e-5:
        require(
            not d["numerical_checks"]["source_vessel_energy"],
            "Unreported vessel energy exceedance",
        )
    require(
        all(
            d["numerical_checks"][k]
            for k in d["numerical_checks"]
            if k != "source_vessel_energy"
        ),
        f"Disposal balance, physical flange, or discharge check failed in {path}",
    )
    if energy_policy == "conservative":
        require(
            all(ledger["complete"] for ledger in d["vessel_energy_ledger"].values())
            and max(d["vessel_relative_energy_residuals"].values()) <= 1e-5,
            f"Conservative source-energy integration exceeded the reference limit in {path}",
        )
    if case == "wet":
        require(
            max(r["relief_liquid_kg_s"] for r in rows) > 0 and d["drained_kg"] > 0,
            "Missing wet release or physical drainage",
        )
        require(
            d["network_applicability"]
            == "HOLD: single-phase dry-gas hydraulics only",
            "Wet network limitation is not explicit",
        )
    if network_profile != "none":
        verify_network_residuals(rows, d["network_iteration_policy"], network_profile)
        require(
            d["numerical_checks"]["network_fixed_point"]
            and d["numerical_checks"]["network_physical_pressure_order"],
            f"Network coupling criteria failed in {path}",
        )
        if network_profile == "reference":
            require(
                d["numerical_checks"]["network_nonzero_loss"],
                f"Reference geometry did not produce a measurable pressure loss in {path}",
            )
    require(d["engineering_qualification"] == "HOLD", "Unsupported qualification")
    return d


def assess(folder, revision):
    control = verify(folder / "fixed-.1.json", "psv", 0.1, True, revision, "reference")
    verify(folder / "fixed-conservative-.1.json", "psv", 0.1, True, revision)
    for key, value, time in (
        ("psv_kg_s", 5.495517794, 3.2),
        ("vessel_bara", 42.36368588, 2.4),
    ):
        peak = control["peaks"][key]
        require(
            abs(peak["value"] - value) < 1e-5 and abs(peak["end_s"] - time) < 1e-8,
            f"Native fixed-boundary regression for {key}",
        )
    summary = {}
    legacy_receipts = {}
    network_receipts = {}
    for case in CASES:
        coarse, fine = [
            verify(folder / f"{case}-{suffix}.json", case, dt, False, revision)
            for suffix, dt in ((".1", 0.1), (".05", 0.05))
        ]
        legacy_receipts[case] = (coarse, fine)
        summary[case] = {
            "minimum_fluid_K": {
                key: [min(row[key] for row in d["rows"]) for d in (coarse, fine)]
                for key in ("10-V-100_K", "20-V-101_K", "header_K")
            },
            "numerical_status": [coarse["numerical_status"], fine["numerical_status"]],
            "maximum_source_energy_residual": [
                max(d["vessel_relative_energy_residuals"].values())
                for d in (coarse, fine)
            ],
            "peak_change": {
                key: fine["peaks"][key]["value"] - peak["value"]
                for key, peak in coarse["peaks"].items()
            },
            "peak_time_change_s": {
                key: fine["peaks"][key]["end_s"] - peak["end_s"]
                for key, peak in coarse["peaks"].items()
                if peak["end_s"] is not None
            },
        }
        if case != "wet":
            network_coarse, network_fine = [
                verify(
                    folder / f"network-{case}-{suffix}.json",
                    case,
                    dt,
                    False,
                    revision,
                    network_profile="reference",
                )
                for suffix, dt in ((".1", 0.1), (".05", 0.05))
            ]
            network_receipts[case] = (network_coarse, network_fine)
            summary[case]["coupled_network"] = {
                "maximum_local_backpressure_bara": [
                    max(
                        max(
                            row["psv_network_backpressure_bara"],
                            (
                                row["network_boundary_bara"]
                                if row["bdv_network_backpressure_bara"] is None
                                else row["bdv_network_backpressure_bara"]
                            ),
                        )
                        for row in receipt["rows"]
                    )
                    for receipt in (network_coarse, network_fine)
                ],
                "maximum_iterations": [
                    max(row["valve_coupling_iterations"] for row in receipt["rows"])
                    for receipt in (network_coarse, network_fine)
                ],
                "peak_change_with_timestep": {
                    key: network_fine["peaks"][key]["value"]
                    - network_coarse["peaks"][key]["value"]
                    for key in ("psv_kg_s", "bdv_kg_s", "vessel_bara", "header_bara")
                },
                "effect_from_direct_boundary": {
                    key: network_coarse["peaks"][key]["value"]
                    - coarse["peaks"][key]["value"]
                    for key in ("psv_kg_s", "bdv_kg_s", "vessel_bara", "header_bara")
                },
            }
    replay = verify(
        folder / "network-replay-simultaneous-.1.json",
        "simultaneous",
        0.1,
        False,
        revision,
        network_profile="reference",
    )
    require(
        replay == network_receipts["simultaneous"][0],
        "Identical coupled-network replay changed the receipt",
    )
    summary["deterministic_replay"] = {
        "case": "simultaneous",
        "dt_s": 0.1,
        "exact_receipt_match": True,
    }
    vanishing = verify(
        folder / "network-control-.1.json",
        "psv",
        0.1,
        False,
        revision,
        network_profile="vanishing-loss",
    )
    direct = legacy_receipts["psv"][0]
    control_deltas = {
        key: vanishing["peaks"][key]["value"] - direct["peaks"][key]["value"]
        for key in ("psv_kg_s", "vessel_bara", "header_bara")
    }
    require(
        abs(control_deltas["psv_kg_s"]) <= 1e-4
        and abs(control_deltas["vessel_bara"]) <= 1e-4
        and abs(control_deltas["header_bara"]) <= 1e-4,
        "Vanishing-loss network did not reproduce the direct finite-volume control",
    )
    summary["vanishing_loss_control"] = control_deltas
    return summary


def simulate(folder, revision):
    """Create replay receipts in a fresh directory. Stop on the first failed process."""
    folder.mkdir(parents=True, exist_ok=False)
    driver = str(Path(__file__).with_name("v101_disposal.py"))
    runs = [
        (case, suffix, case + "-" + suffix, [])
        for case in CASES
        for suffix in (".1", ".05")
    ]
    runs.append(
        ("psv", ".1", "fixed-.1", ["--fixed-boundary", "--vessel-energy", "reference"])
    )
    runs.append(("psv", ".1", "fixed-conservative-.1", ["--fixed-boundary"]))
    for case, step, name, extra in runs:
        subprocess.run(
            [
                sys.executable,
                driver,
                "--case",
                case,
                "--dt",
                step,
                "--revision",
                revision,
                "--output",
                str(folder / (name + ".json")),
                *extra,
            ],
            check=True,
        )
    network_runs = [
        (case, step, f"network-{case}-{step}")
        for case in CASES
        if case != "wet"
        for step in (".1", ".05")
    ]
    network_runs.append(("psv", ".1", "network-control-.1"))
    network_runs.append(
        ("simultaneous", ".1", "network-replay-simultaneous-.1")
    )
    for case, step, name in network_runs:
        profile = "vanishing-loss" if name == "network-control-.1" else "reference"
        subprocess.run(
            [
                sys.executable,
                driver,
                "--case",
                case,
                "--dt",
                step,
                "--network-profile",
                profile,
                "--revision",
                revision,
                "--output",
                str(folder / (name + ".json")),
            ],
            check=True,
        )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--revision", required=True)
    parser.add_argument(
        "--run", action="store_true", help="Run the full matrix in a fresh directory"
    )
    args = parser.parse_args()
    if args.run:
        simulate(args.directory, args.revision)
    print(json.dumps(assess(args.directory, args.revision), indent=2, allow_nan=False))
