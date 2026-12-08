"""Independent feasibility, material and energy checks for the synthetic TEG/Stahl reference case."""


def check(case, result):
    """Validate the qualified case and return the derived quantities used in the PDF."""
    r = result["report"]

    def num(d, k):
        return float(d[k]["value"])

    def cond(s, k):
        return num(s["conditions"]["overall"], k)

    def mass(s):
        return cond(s, "mass flow")

    def mol(s, k):
        return cond(s, "molar flow") * float(
            s["composition"]["overall"].get(k, {"value": 0})["value"]
        )

    def energy(s):
        return mass(s) * num(s["properties"]["overall"], "enthalpy") / 3600

    def assay(s):
        return mol(s, "TEG") * 0.150175 / mass(s) * 100

    feeds = [r[n] for n in ("Gas feed", "Oil feed", "Water feed", "TEG makeup")]
    outputs = [
        r[n]
        for n in (
            "Sales gas",
            "Oil product",
            "HP produced water",
            "MP produced water",
            "LP produced water",
            "Still overhead",
        )
    ]
    outputs.append(r["Rich TEG flash drum"]["gas"])
    if "liquid" in r["Export separator"]:
        outputs.append(r["Export separator"]["liquid"])
    feed_mass = sum(map(mass, feeds))
    resid = feed_mass - sum(map(mass, outputs))
    assert abs(resid) < 0.1, resid
    species = {
        k: sum(mol(s, k) for s in feeds) - sum(mol(s, k) for s in outputs)
        for k in r["Sales gas"]["composition"]["overall"]
    }
    for k, x in species.items():
        assert abs(x) < max(0.0002, 1.0e-5 * sum(mol(s, k) for s in feeds)), (k, x)
    lean = r["Stripped lean TEG"]
    stripgas = r["Dry stripping gas"]
    wet = r["Wet stripping gas"]
    kettle = r["Reboiled TEG"]
    assert assay(lean) >= 99.50 and assay(lean) > assay(kettle)
    assert (
        abs(assay(lean) - num(lean["composition"]["aqueous_wt"], "TEG") * 100) < 0.003
    )
    stripmass = mass(kettle) + mass(stripgas) - mass(lean) - mass(wet)
    assert abs(stripmass) < 0.05, stripmass
    water_transferred = (mol(wet, "water") - mol(stripgas, "water")) * 0.018015
    water_removed = (mol(kettle, "water") - mol(lean, "water")) * 0.018015
    assert water_transferred > 0 and abs(water_transferred - water_removed) < 0.015, (
        water_transferred,
        water_removed,
    )
    max_recycle = {}
    for u in case["process"]:
        if u["type"] == "Recycle":
            diag = r[u["name"]]["data"]
            errs = [abs(num(diag, k)) for k in diag if k.startswith("error ")]
            assert errs
            max_recycle[u["name"]] = max(errs)
            assert max(errs) < 0.0001, (u["name"], errs)

    def column_info(name):
        a = r[name]
        return {
            "temperature_bottom_to_top_C": a["trayTemperature"],
            "pressure_bottom_to_top_bara": a["trayPressure"],
            "tray_mass_residuals_reported": a["trayMassBalance"],
        }

    comp_in = mol(r["CPA inlet scrubber"]["gas"], "water")
    comp_out = mol(r["Export separator"]["gas"], "water")
    info = {
        "lean_TEG_wt_pct_before_makeup": assay(lean),
        "lean_TEG_wt_pct_at_contactor": assay(r["Glycol to contact 3"]),
        "from_reboiler_TEG_wt_pct": assay(kettle),
        "rich_TEG_wt_pct": assay(r["Contact 1"]["liquid"]),
        "stripping_gas_kg_h": mass(stripgas),
        "stripping_gas_Sm3_h": num(stripgas["properties"]["gas"], "standard flow rate"),
        "lean_TEG_solution_kg_h": mass(lean),
        "stripping_gas_inlet_C": cond(stripgas, "temperature"),
        "stripper_water_transfer_kg_h": water_transferred,
        "still_overhead_water_kg_h": mol(r["Still overhead"], "water") * 0.018015,
        "dry_export_water_mol_ppm": num(
            r["Sales gas"]["composition"]["overall"], "water"
        )
        * 1.0e6,
        "net_water_removed_from_main_gas_kg_h": (comp_in - comp_out) * 0.018015,
        "net_sales_gas_kg_h": mass(r["Sales gas"]),
        "makeup_TEG_kg_h": mass(r["TEG makeup"]),
        "plant_mass_residual_kg_h": resid,
        "plant_water_residual_kg_h": species["water"] * 0.018015,
        "plant_component_residual_mol_h": species,
        "stripper_mass_residual_kg_h": stripmass,
        "stripper_enthalpy_residual_W": energy(wet)
        + energy(lean)
        - energy(kettle)
        - energy(stripgas),
        "recycle_max_errors": max_recycle,
        "regenerator": column_info("TEG still"),
        "stripper": column_info("Stahl stripper"),
        "server_run_time_s": result["provenance"]["computationTimeMs"] / 1000,
        "MCP_warnings": result.get("warnings", []),
    }
    return info
