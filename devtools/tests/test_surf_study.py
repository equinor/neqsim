"""Tests of the SURF study toolkit (specification, model generation, design assessment, drawings, report, CLI).

Fast tests run without the JVM. The end-to-end tests start the NeqSim JVM on the workspace classes through
``surf_model.start_jvm`` and skip when the runtime (jpype or a NeqSim with ``FieldNetworkTopology``) is unavailable.
"""

import copy
import json
import math
import os
import shutil
import sys

import pytest
import yaml

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import surf_dataset
import surf_design
import surf_model
import surf_quantities
import surf_run
import surf_spec
import surf_study
import surf_validate

DEMO = surf_study.DEMO_SPEC


def load_demo():
    with open(DEMO, encoding="utf-8") as fh:
        return yaml.safe_load(fh)


@pytest.fixture(scope="module")
def demo():
    spec = load_demo()
    findings, model = surf_spec.check_spec(spec)
    return spec, findings, model


def codes(findings, level="error"):
    return {f["code"] for f in findings if f["level"] == level}


# --- specification ---------------------------------------------------------------------------------
def test_demo_specification_has_no_errors_and_three_concepts(demo):
    spec, findings, model = demo
    assert not codes(findings), findings
    assert set(model["concepts"]) == {"A", "B", "C"}
    assert set(model["cases"]) == {"BASE", "TURNDOWN", "LATE"}


def test_cooldown_warning_uses_active_production_trunk_and_criterion_quantity():
    spec = load_demo()
    criterion = next(
        c for c in spec["acceptance_criteria"] if c["quantity"] == "cooldown_time_h"
    )
    criterion["id"] = "CUSTOM-COOL"
    concept = next(c for c in spec["concepts"] if c["id"] == "C")
    concept["edge_overrides"]["FL-TRUNK"]["kind"] = "flowline"
    findings, _ = surf_spec.check_spec(spec)
    warnings = [f for f in findings if f["code"] == "COOLDOWN-NO-TRUNK"]
    assert [f["where"] for f in warnings] == ["C"]
    assert warnings[0]["level"] == "warning"
    assert "CUSTOM-COOL" in warnings[0]["message"]
    assert "NOT ASSESSED" in warnings[0]["message"]

    spec["acceptance_criteria"].remove(criterion)
    findings, _ = surf_spec.check_spec(spec)
    assert "COOLDOWN-NO-TRUNK" not in codes(findings, "warning")


def test_hydraulic_id_is_od_minus_two_walls_and_route_length_is_the_3d_polyline(demo):
    spec, _f, model = demo
    e = model["edges"]["FL-TRUNK"]
    assert e["id_m"] == pytest.approx((323.9 - 2 * 15.9) / 1000.0)
    pts = e["points"]
    manual = sum(math.dist(a, b) for a, b in zip(pts[:-1], pts[1:]))
    assert e["route_length_m"] == pytest.approx(manual)
    assert e["installed_length_m"] == pytest.approx(
        manual
    )  # no allowance: it must not be added twice


def test_concept_override_changes_dimensions_but_not_identity(demo):
    spec, _f, model = demo
    a = surf_spec.case_for_concept(model, spec, "A")["FL-TRUNK"]
    c = surf_spec.case_for_concept(model, spec, "C")["FL-TRUNK"]
    assert a["id"] == c["id"] == "FL-TRUNK"
    assert c["id_m"] < a["id_m"]
    assert c["id_m"] == pytest.approx((219.1 - 2 * 12.7) / 1000.0)
    assert "FL-T2D" not in surf_spec.case_for_concept(model, spec, "A")
    assert "FL-T2D" in surf_spec.case_for_concept(model, spec, "B")


def test_allowance_is_applied_once_and_needs_a_basis():
    spec = load_demo()
    next(e for e in spec["edges"] if e["id"] == "FL-TRUNK")["allowance_fraction"] = 0.05
    f, _m = surf_spec.check_spec(spec)
    assert "ALLOWANCE" in codes(f)
    next(e for e in spec["edges"] if e["id"] == "FL-TRUNK")["allowance_basis"] = (
        "synthetic as-laid allowance"
    )
    f, m = surf_spec.check_spec(spec)
    assert not codes(f)
    e = m["edges"]["FL-TRUNK"]
    assert e["installed_length_m"] == pytest.approx(e["route_length_m"] * 1.05)


def test_failure_fixture_missing_geometry():
    spec = load_demo()
    del next(n for n in spec["nodes"] if n["id"] == "M1")["z_m"]
    f, m = surf_spec.check_spec(spec)
    assert "GEOMETRY-MISSING" in codes(f) and m is None


def test_failure_fixture_duplicate_port_is_a_disconnected_or_ambiguous_port():
    spec = load_demo()
    next(e for e in spec["edges"] if e["id"] == "J-P2")["to_port"] = "in-P1"
    f, _m = surf_spec.check_spec(spec)
    assert "PORT-DUPLICATE" in codes(f)


def test_failure_fixture_disconnected_node():
    spec = load_demo()
    spec["edges"] = [e for e in spec["edges"] if e["id"] != "J-P4"]
    f, _m = surf_spec.check_spec(spec)
    assert "TOPOLOGY-ORPHAN" in codes(f)
    spec = load_demo()
    spec["edges"] = [e for e in spec["edges"] if e["id"] not in ("FL-TRUNK", "FL-T2D")]
    f, _m = surf_spec.check_spec(spec)
    assert "TOPOLOGY-DISCONNECTED" in codes(f)


def test_failure_fixture_conflicting_dimensions_and_declared_length():
    spec = load_demo()
    e = next(e for e in spec["edges"] if e["id"] == "FL-TRUNK")
    e["id_mm"] = 300.0
    e["declared_length_m"] = 9000.0
    f, _m = surf_spec.check_spec(spec)
    assert {"DIMENSION-CONFLICT", "LENGTH-CONFLICT"} <= codes(f)


def test_gauge_pressure_and_unavailable_values_are_rejected():
    spec = load_demo()
    spec["cases"][0]["host_pressure_barg"] = 10.0
    spec["fluids"]["prod_early"]["source"] = "unavailable - TO BE CONFIRMED"
    f, _m = surf_spec.check_spec(spec)
    assert {"UNIT-GAUGE", "VALUE-UNAVAILABLE"} <= codes(f)


def test_a_single_concept_is_rejected_because_concept_selection_needs_alternatives():
    spec = load_demo()
    spec["concepts"] = spec["concepts"][:1]
    f, _m = surf_spec.check_spec(spec)
    assert "CONCEPTS" in codes(f)


def test_flexible_line_needs_a_supplier_u_value_not_a_derived_one():
    spec = load_demo()
    del next(e for e in spec["edges"] if e["id"] == "RI-1")["thermal"]["u_value_w_m2k"]
    f, _m = surf_spec.check_spec(spec)
    assert "THERMAL-FLEX" in codes(f)


def test_template_is_refused_with_exit_2(tmp_path, capsys):
    out = tmp_path / "tpl"
    assert surf_study.main(["--init", str(out)]) == 0
    assert (out / "study.yaml").is_file() and (
        out / "standards_register.yaml"
    ).is_file()
    assert (
        surf_study.main(
            [str(out / "study.yaml"), "--out", str(tmp_path / "x"), "--quiet"]
        )
        == 2
    )
    assert not (tmp_path / "x" / "dataset").exists()


def test_cli_without_source_is_a_usage_error(capsys):
    assert surf_study.main([]) == 2


# --- generated plan, builder, caching --------------------------------------------------------------
def test_plan_keeps_specification_ids_and_services(demo):
    spec, _f, model = demo
    plan = surf_model.build_plan(spec, model, "A", "BASE", "production")
    ids = {o["id"] for o in plan if o["op"] in ("node", "pipe", "pump")}
    assert {
        "P1",
        "P2",
        "P3",
        "P4",
        "M1",
        "M2",
        "PLEM-1",
        "HOST-IN",
        "FL-T2",
        "FL-TRUNK",
        "RI-1",
        "J-P1",
    } <= ids
    assert "FL-T2D" not in ids and "I1" not in ids
    inj = surf_model.build_plan(spec, model, "A", "BASE", "injection")
    assert {"INJ-SRC", "INJ-PUMP", "IFL-1", "I1", "I2"} <= {
        o["id"] for o in inj if o["op"] in ("node", "pipe", "pump")
    }


def test_diameter_propagates_from_the_concept_to_plan_and_line_design(demo):
    spec, _f, model = demo
    d_a = next(
        o
        for o in surf_model.build_plan(spec, model, "A", "BASE", "production")
        if o.get("id") == "FL-TRUNK"
    )
    d_c = next(
        o
        for o in surf_model.build_plan(spec, model, "C", "BASE", "production")
        if o.get("id") == "FL-TRUNK"
    )
    assert d_a["diameter_m"] == pytest.approx(0.2921) and d_c[
        "diameter_m"
    ] == pytest.approx(0.1937)
    ld_c = next(
        o
        for o in surf_model.build_plan(spec, model, "C", "BASE", "production")
        if o["op"] == "line_design" and o["edge"] == "FL-TRUNK"
    )
    assert ld_c["od_mm"] == pytest.approx(219.1) and ld_c["dnv_st_f101"] is not None


def test_cache_key_changes_with_inputs_and_mesh_but_not_with_descriptions(demo):
    spec, _f, model = demo
    base = surf_run.cache_key(
        surf_model.build_plan(spec, model, "A", "BASE", "production"), "production", 1
    )
    assert base == surf_run.cache_key(
        surf_model.build_plan(spec, model, "A", "BASE", "production"), "production", 1
    )
    assert base != surf_run.cache_key(
        surf_model.build_plan(spec, model, "A", "BASE", "production"), "production", 2
    )
    changed = copy.deepcopy(spec)
    next(n for n in changed["nodes"] if n["id"] == "P1")["well"][
        "productivity_index_msm3d_per_bar2"
    ] = 2.0e-5
    f, m2 = surf_spec.check_spec(changed)
    assert base != surf_run.cache_key(
        surf_model.build_plan(changed, m2, "A", "BASE", "production"), "production", 1
    )
    relabelled = copy.deepcopy(spec)
    relabelled["study"]["objective"] = "different words"
    f, m3 = surf_spec.check_spec(relabelled)
    assert base == surf_run.cache_key(
        surf_model.build_plan(relabelled, m3, "A", "BASE", "production"),
        "production",
        1,
    )


def test_emitted_builder_is_valid_python_with_the_same_plan(demo, tmp_path):
    spec, _f, model = demo
    plan = surf_model.build_plan(spec, model, "A", "BASE", "production")
    p = surf_model.emit_python(plan, spec, "A", "BASE", str(tmp_path / "b.py"))
    src = open(p, encoding="utf-8").read()
    compile(src, p, "exec")
    head = src.split("domain = surf_model.execute_plan")[0].split("PLAN = ", 1)[1]
    assert (
        eval(head, {"__builtins__": {}}) == plan
    )  # the literal plan in the builder equals the generated plan


# --- quantities ------------------------------------------------------------------------------------
def test_mto_steel_mass_matches_the_annulus_formula(demo):
    spec, _f, model = demo
    mto = surf_quantities.mto(spec, model, "A")
    trunk = next(x for x in mto["lines"] if x["id"] == "FL-TRUNK")
    e = model["edges"]["FL-TRUNK"]
    assert trunk["steel_mass_kg"] == pytest.approx(
        7850.0 * math.pi / 4 * (0.3239**2 - 0.2921**2) * e["installed_length_m"]
    )
    assert (
        mto["equipment_counts"]["production_well"] == 4
        and mto["equipment_counts"]["injection_well"] == 2
    )


def test_line_register_installed_length_equals_the_model_edge(demo):
    spec, _f, model = demo
    for r in surf_quantities.line_register(spec, model, "B"):
        assert r["installed_length_m"] == pytest.approx(
            model["edges"][r["id"]]["installed_length_m"]
        )


# --- assessment logic (no solver) ------------------------------------------------------------------
def test_criteria_never_pass_a_case_that_did_not_converge_and_missing_values_are_not_pass(
    demo,
):
    spec, _f, _m = demo
    good = {
        "converged": True,
        "problems": [],
        "quantities": {
            c["quantity"]: {
                "value": 0.0 if c["operator"] == "<=" else 1e9,
                "where": "X",
                "unit": "-",
            }
            for c in spec["acceptance_criteria"]
        },
    }
    bad = {
        "converged": False,
        "problems": [
            "hydraulic fallback or failure on FL-TRUNK (BEGGS_BRILL_FALLBACK_DARCY)"
        ],
        "quantities": good["quantities"],
    }
    unknown = {"converged": True, "problems": [], "quantities": {}}
    out = surf_design.evaluate_criteria(
        spec, {"BASE": good, "LATE": bad, "TURNDOWN": unknown}
    )
    assert all(
        c["by_case"]["LATE"]["status"] == "FAIL"
        and "fallback" in c["by_case"]["LATE"]["reason"]
        for c in out
    )
    assert all(c["by_case"]["TURNDOWN"]["status"] == "NOT ASSESSED" for c in out)
    assert all(c["by_case"]["BASE"]["status"] == "PASS" for c in out)


def test_concept_comparison_ranks_only_feasible_concepts(demo):
    spec, _f, _m = demo
    crit = {
        "A": [{"id": "X", "by_case": {"BASE": {"status": "PASS"}}}],
        "B": [{"id": "X", "by_case": {"BASE": {"status": "FAIL"}}}],
        "C": [{"id": "X", "by_case": {"BASE": {"status": "NOT ASSESSED"}}}],
    }
    cost = {
        "A": {"total_usd": 3.0e8},
        "B": {"total_usd": 1.0e8},
        "C": {"total_usd": 2.0e8},
    }
    cmp = surf_design.concept_comparison(spec, ["A", "B", "C"], crit, cost)
    assert cmp["selected"] == "A"
    assert {r["concept"]: r["feasibility"] for r in cmp["rows"]} == {
        "A": "feasible",
        "B": "infeasible",
        "C": "not_assessed",
    }
    crit["A"][0]["by_case"]["BASE"]["status"] = "FAIL"
    assert (
        surf_design.concept_comparison(spec, ["A", "B", "C"], crit, cost)["selected"]
        is None
    )


def test_swamee_jain_matches_the_laminar_and_a_known_turbulent_value():
    assert surf_design.swamee_jain(1000.0, 1e-4) == pytest.approx(0.064)
    assert surf_design.swamee_jain(1.0e5, 1.0e-4) == pytest.approx(0.0185, abs=0.0015)


def test_hydrate_interpolation_is_unavailable_outside_the_curve():
    curve = {"p_bara": [20.0, 40.0, 70.0], "t_c": [5.0, 12.0, 17.0]}
    assert (
        surf_design.t_hyd(curve, 10.0) is None
        and surf_design.t_hyd(curve, 100.0) is None
    )
    assert 5.0 < surf_design.t_hyd(curve, 30.0) < 12.0


def test_readiness_is_never_reviewed_and_failed_checks_make_it_not_ready():
    ds = {"meta": {"synthetic": True}, "handoffs": [1], "data_gaps": [1]}
    assert (
        surf_validate.compute_readiness(ds, [{"id": "a", "status": "PASS"}])["label"]
        == "SCREENING"
    )
    assert (
        surf_validate.compute_readiness(ds, [{"id": "a", "status": "FAIL"}])["label"]
        == "NOT_READY"
    )


def test_standards_register_makes_no_conformity_claim():
    reg = surf_study.load_standards()
    assert len(reg) >= 20
    assert all(not s["text_available"] for s in reg)
    assert not any(surf_validate.CONFORMITY.search(str(s["status"])) for s in reg)
    ids = {s["id"] for s in reg}
    assert {
        "ISO-13628-1",
        "DNV-ST-F101",
        "DNV-ST-F201",
        "API-17J",
        "ISO-10628-1",
        "ISO-7200",
    } <= ids


def test_resolver_rejects_unknown_reference_and_unit_mismatch():
    ds = {"facts": {"n": 3}, "results": {"a": {"p_bara": 10.0, "t_c": 5.0}}}
    rs = surf_dataset.SurfResolver(ds)
    assert rs.text("fact:n") == "3"
    assert rs.text("ds:results.a.p_bara", ".1f", "unit=bara") == "10.0"
    assert rs.text("ds:results.a.p_bara", ".1f", "unit=C") == "n/a" and rs.unit_errors
    assert rs.text("ds:results.nope.x") == "n/a" and "ds:results.nope.x" in rs.errors


# --- end to end (JVM) ------------------------------------------------------------------------------
def mini_spec():
    spec = load_demo()
    spec["cases"] = [c for c in spec["cases"] if c["id"] == "BASE"]
    spec["concepts"] = [c for c in spec["concepts"] if c["id"] in ("A", "B")]
    for e in spec["edges"]:
        if e["kind"] != "pump" and e["hydraulic"]["model"] == "beggs_brill":
            e["hydraulic"]["segments"] = max(1, e["hydraulic"]["segments"] // 3)
        if e.get("concepts") == ["A", "C"]:
            e["concepts"] = ["A"]
    spec["solver"]["hydrate_grid_bara"] = [20.0, 70.0, 160.0]
    del spec["solver"]["mesh_sensitivity"]
    spec["document"]["document_number"] = "SURF-TEST-001"
    return spec


@pytest.fixture(scope="module")
def mini_run(tmp_path_factory):
    pytest.importorskip("jpype")
    try:
        surf_model.start_jvm()
    except surf_model.ModelError as exc:
        pytest.skip(str(exc))
    root = tmp_path_factory.mktemp("surf")
    spec_path = root / "mini.yaml"
    spec_path.write_text(yaml.safe_dump(mini_spec(), sort_keys=False), encoding="utf-8")
    out = root / "out"
    code, summary = surf_study.run_pipeline(
        str(spec_path), str(out), "all", strict=False, quiet=True, use_word=False
    )
    with open(out / "dataset" / "surf_study.json", encoding="utf-8") as fh:
        ds = json.load(fh)
    return {
        "root": root,
        "spec_path": spec_path,
        "out": out,
        "code": code,
        "summary": summary,
        "ds": ds,
    }


@pytest.mark.parametrize(
    "field",
    [
        "required_margin_bar",
        "chemical_supply_pressure_bara",
        "terminations",
        "services",
    ],
)
def test_umbilical_report_inputs_checked_before_solving(field):
    spec = mini_spec()
    del spec["umbilical"][field]
    findings, _ = surf_spec.check_spec(spec)
    assert "UMBILICAL-FIELD" in codes(findings)


def test_e2e_no_umbilical(tmp_path, mini_run):
    spec = mini_spec()
    del spec["umbilical"]
    spec["acceptance_criteria"] = [
        c for c in spec["acceptance_criteria"] if c["id"] != "CR-UMB"
    ]
    source = tmp_path / "no_umbilical.yaml"
    source.write_text(yaml.safe_dump(spec, sort_keys=False), encoding="utf-8")
    # Reuse only the independent hydraulic solves, never the generated package.
    out = tmp_path / "out"
    shutil.copytree(mini_run["out"] / "cache", out / "cache")
    _, summary = surf_study.run_pipeline(
        str(source), str(out), "all", quiet=True, use_word=False
    )
    ds = json.loads((out / "dataset" / "surf_study.json").read_text(encoding="utf-8"))
    assert ds["facts"]["umbilical_length_km"] is None
    assert not ds["umbilical"]["results"] and not ds["umbilical"]["services"]
    for cost in ds["cost"].values():
        assert "umbilicals" not in cost["capital_usd"]
        assert cost["total_usd"] == pytest.approx(sum(cost["capital_usd"].values()))
        assert not any(
            "Umbilical" in item["item"] for item in cost["material_take_off"]
        )
    assert summary["n_sheets"] == 14
    assert summary["validation_checks"]["V-DWG-ASSETS"] == "PASS"
    assert summary["validation_checks"]["V-DOC-SECTIONS"] == "PASS"
    assert summary["validation_checks"]["V-DOC-BADTOKENS"] == "PASS"
    text, _ = surf_validate._docx_text(summary["docx"])
    assert "No umbilical specified" in text
    assert "DWG-10" not in text


def test_e2e_ring_parallel_drawings_and_optional_spare(tmp_path):
    """The public synthetic reproducer from EvenSol/NeqSim-Colab#527."""
    import fa_draw
    import surf_sheets_a
    from docx import Document

    pytest.importorskip("jpype")
    try:
        surf_model.start_jvm()
    except surf_model.ModelError as exc:
        pytest.skip(str(exc))
    with open(
        os.path.join(os.path.dirname(__file__), "surf_ring_parallel.yaml"),
        encoding="utf-8",
    ) as fh:
        spec = yaml.safe_load(fh)
    del spec["umbilical"]["spare"]
    spec["solver"].pop("mesh_sensitivity")
    source = tmp_path / "ring.yaml"
    source.write_text(yaml.safe_dump(spec, sort_keys=False), encoding="utf-8")
    out = tmp_path / "out"
    _, summary = surf_study.run_pipeline(
        str(source), str(out), "all", quiet=True, use_word=False
    )
    assert any(
        "Umbilical service register and allocation (not specified)" in p.text
        for p in Document(summary["docx"]).paragraphs
    )
    layout = json.loads(
        (out / "drawings" / "layout_spec.json").read_text(encoding="utf-8")
    )
    assert len(layout["sheets"]) == 13
    for sheet in layout["sheets"]:
        assert sheet["qa"]["status"] == "PASS", (sheet["code"], sheet["qa"])
        if sheet["code"] in ("DWG-02", "DWG-03"):
            labels = {a.get("text") for a in sheet["annotations"]}
            assert {"FL-201 (LW1)", "FL-202 (LW2)", "TIE-M"} <= labels
    # Cost ranking can select the alternative without F2. Exercise the ring
    # explicitly even when the report shows the simpler concept.
    ds = json.loads((out / "dataset" / "surf_study.json").read_text(encoding="utf-8"))
    ds["reference_concept"] = "A"
    for number, draw in [
        (2, surf_sheets_a.network_schematic),
        (3, surf_sheets_a.production_process),
    ]:
        drawing = fa_draw.Sheet(
            f"DWG-{number:02d}",
            number,
            13,
            "Network",
            spec["document"],
            "",
            "",
            min_text=2.2,
        )
        draw(drawing, ds, surf_dataset.SurfResolver(ds), {})
        assert drawing.qa()["status"] == "PASS", drawing.qa()
        assert "FL-102 (F2)" in {a.get("text") for a in drawing.annotations}


def test_e2e_generates_and_solves_the_network_with_closed_balances(mini_run):
    ds = mini_run["ds"]
    for cid in ds["concepts"]:
        rec = ds["results"][cid]["BASE"]
        assert rec["derived"]["converged"], rec["derived"]["problems"]
        wells = sum(w["applied_rate_kg_s"] for w in rec["production"]["wells"])
        assert rec["production"]["host"]["mass_rate_kg_s"] == pytest.approx(
            wells, rel=1e-4
        )
        assert rec["production"]["coupling"]["mass_balance_residual_kg_s"] < 1e-6
        assert all(
            h["status"] == "PASS"
            for h in ds["hand_checks"][cid]
            if h["id"].startswith(("HC-MASS", "HC-NODE", "HC-HYDRO", "HC-THERMAL"))
        )


def test_e2e_producers_are_solved_not_prescribed_and_pressures_are_ordered(mini_run):
    rec = mini_run["ds"]["results"]["A"]["BASE"]["production"]
    p = {n: v["pressure_bara"] for n, v in rec["nodes"].items()}
    assert (
        p["HOST-IN"] == pytest.approx(40.0)
        and p["P1"] > p["M1"] > p["PLEM-1"] > p["HOST-IN"]
    )
    assert p["M2"] > p["M1"]  # the daisy-chained template sees the extra line loss
    assert all(w["status"] == "FLOWING" for w in rec["wells"])


def test_e2e_generated_builder_reproduces_the_topology_definition(mini_run):
    out = mini_run["out"] / "model"
    ns = {"__name__": "generated_builder"}
    exec(
        compile(
            open(out / "builders" / "build_A_production.py", encoding="utf-8").read(),
            "build_A_production.py",
            "exec",
        ),
        ns,
    )
    replay = json.loads(str(ns["topology"].toJson()))
    stored = json.loads(
        open(out / "topology_A_production.json", encoding="utf-8").read()
    )
    assert replay == stored
    nodes = {n["id"] for n in replay["nodes"]}
    manifest = json.load(open(out / "mapping_manifest.json", encoding="utf-8"))["A"]
    mapped = {
        m["id"] for m in manifest if m["domain"] == "production" and m["type"] == "node"
    }
    assert mapped == nodes


def test_e2e_cost_basis_and_register_reconcile(mini_run):
    ds = mini_run["ds"]
    for cid in ds["concepts"]:
        assert all(
            r["status"] == "PASS" for r in ds["registers"][cid]["reconciliation"]
        )
        assert ds["cost"][cid]["total_usd"] > 0 and ds["cost"][cid]["currency"] == "USD"
    assert (
        ds["cost"]["B"]["total_usd"] > ds["cost"]["A"]["total_usd"]
    )  # one more 13 km line


def test_e2e_drawing_set_report_and_validation(mini_run):
    out, s = mini_run["out"], mini_run["summary"]
    assert (
        s["n_sheets"] == 15
        and os.path.isfile(s["drawings_pdf"])
        and os.path.isfile(s["docx"])
    )
    layout = json.load(open(out / "drawings" / "layout_spec.json", encoding="utf-8"))
    assert all(sh["qa"]["status"] == "PASS" for sh in layout["sheets"]), [
        (sh["code"], sh["qa"]["status"])
        for sh in layout["sheets"]
        if sh["qa"]["status"] != "PASS"
    ]
    checks = s["validation_checks"]
    assert (
        checks["V-DWG-ASSETS"] == "PASS"
        and checks["V-DWG-ARRANGEMENTS"] == "PASS"
        and checks["V-DOC-TOKENS"] == "PASS"
        and checks["V-DOC-SECTIONS"] == "PASS"
        and checks["V-RECONCILE"] == "PASS"
    )
    assert (
        s["readiness"]["label"] in ("SCREENING", "NOT_READY")
        and s["readiness"]["label"] != "REVIEWED"
    )
    assert (
        json.load(open(out / "handoff" / "HO-01.json", encoding="utf-8"))["status"]
        == "open"
    )
    for sheet in os.listdir(out / "drawings" / "svg"):
        assert sheet.endswith(".svg")


def test_e2e_report_stage_refuses_a_stale_dataset(mini_run, tmp_path):
    spec = mini_spec()
    spec["cases"][0]["host_pressure_bara"] = 45.0
    p = tmp_path / "changed.yaml"
    p.write_text(yaml.safe_dump(spec, sort_keys=False), encoding="utf-8")
    shutil_out = mini_run["out"]
    with pytest.raises(surf_spec.SpecError, match="stale dataset"):
        surf_study.run_pipeline(
            str(p), str(shutil_out), "report", quiet=True, use_word=False
        )


def test_e2e_strict_mode_exits_nonzero_when_a_gate_fails(mini_run, tmp_path):
    spec = mini_spec()
    spec["acceptance_criteria"][4]["value"] = (
        5.0  # host inlet limit far below the solved rate: both concepts infeasible
    )
    p = tmp_path / "strict.yaml"
    p.write_text(yaml.safe_dump(spec, sort_keys=False), encoding="utf-8")
    out = tmp_path / "out"
    code = surf_study.main(
        [str(p), "--out", str(out), "--strict", "--no-word", "--quiet"]
    )
    ds = json.load(open(out / "dataset" / "surf_study.json", encoding="utf-8"))
    assert ds["selected_concept"] is None
    assert {r["feasibility"] for r in ds["comparison"]["rows"]} == {"infeasible"}
    assert (
        code
        in (
            0,
            1,
        )
    )  # an infeasible concept set is a result, not a gate failure; strict fails only on validation FAIL
    assert ds["validation"]["status"] in ("PASS", "FAIL")


# --- tuned fluids (pseudo-components, E300) and tubing wells ----------------------------------------
def _spec_with_pseudo():
    spec = load_demo()
    for fid in ("prod_early", "prod_late"):
        comps = spec["fluids"][fid]["components"]
        heavy = comps.pop("n-heptane") + comps.pop("nC10")
        spec["fluids"][fid]["pseudo_components"] = [
            {
                "name": "C7p",
                "mole_fraction": round(heavy, 10),
                "molar_mass_g_mol": 150.0,
                "density_g_cm3": 0.80,
            }
        ]
    return spec


def test_pseudo_component_fluid_is_accepted_and_counts_towards_the_mole_fraction_sum():
    spec = _spec_with_pseudo()
    findings, _model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    spec["fluids"]["prod_early"]["pseudo_components"][0]["mole_fraction"] += 0.05
    assert "FLUID-SUM" in codes(surf_spec.check_spec(spec)[0])


@pytest.mark.parametrize(
    "field,value,code",
    [
        ("molar_mass_g_mol", 5.0, "PSEUDO-MOLAR-MASS"),
        ("density_g_cm3", 3.0, "PSEUDO-DENSITY"),
        ("name", "methane", "PSEUDO-NAME"),
        ("mole_fraction", -0.1, "PSEUDO-FRACTION"),
    ],
)
def test_invalid_pseudo_components_are_rejected(field, value, code):
    spec = _spec_with_pseudo()
    spec["fluids"]["prod_early"]["pseudo_components"][0][field] = value
    assert code in codes(surf_spec.check_spec(spec)[0])


def test_e300_fluid_needs_an_existing_file_and_no_other_composition(tmp_path):
    spec = load_demo()
    spec["fluids"]["prod_early"] = {
        "role": "production",
        "e300_file": "missing.e300",
        "source": spec["fluids"]["prod_early"]["source"],
        "input_class": "specified",
    }
    assert "FLUID-E300-FILE" in codes(surf_spec.check_spec(spec)[0])
    (tmp_path / "fluid.e300").write_text("-- test\nEOS\nSRK /\n", encoding="utf-8")
    surf_spec.SPEC_BASE_DIR = str(tmp_path)
    try:
        assert not (
            {"FLUID-E300-FILE", "FLUID-SUM"}
            & codes(
                surf_spec.check_spec(
                    dict(
                        spec,
                        fluids=dict(
                            spec["fluids"],
                            prod_early=dict(
                                spec["fluids"]["prod_early"], e300_file="fluid.e300"
                            ),
                        ),
                    )
                )[0]
            )
        )
        mixed = dict(
            spec["fluids"]["prod_early"],
            e300_file="fluid.e300",
            components={"methane": 1.0},
        )
        assert "FLUID-E300-MIX" in codes(
            surf_spec.check_spec(
                dict(spec, fluids=dict(spec["fluids"], prod_early=mixed))
            )[0]
        )
        first = surf_spec.spec_hash(
            dict(
                spec,
                fluids=dict(
                    spec["fluids"],
                    prod_early=dict(
                        spec["fluids"]["prod_early"], e300_file="fluid.e300"
                    ),
                ),
            )
        )
        (tmp_path / "fluid.e300").write_text("-- test\nEOS\nPR /\n", encoding="utf-8")
        second = surf_spec.spec_hash(
            dict(
                spec,
                fluids=dict(
                    spec["fluids"],
                    prod_early=dict(
                        spec["fluids"]["prod_early"], e300_file="fluid.e300"
                    ),
                ),
            )
        )
        assert first != second
    finally:
        surf_spec.SPEC_BASE_DIR = None


def test_fluid_components_helper_marks_pseudo_components_and_e300_files():
    assert surf_spec.fluid_components({"components": {"methane": 1.0}}) == {
        "methane": 1.0
    }
    assert surf_spec.fluid_components(
        {
            "components": {"methane": 0.9},
            "pseudo_components": [{"name": "C7p", "mole_fraction": 0.1}],
        }
    ) == {"methane": 0.9, "C7p (pseudo)": 0.1}
    assert list(surf_spec.fluid_components({"e300_file": "a/b/fluid.e300"})) == [
        "E300 file fluid.e300"
    ]


def _tubing(**kw):
    t = {
        "length_m": 2500.0,
        "id_mm": 100.0,
        "bottomhole_temperature_c": 100.0,
        "vlp_mode": "BEGGS_BRILL",
        "inclination_deg": 90.0,
    }
    t.update(kw)
    return t


def test_tubing_block_is_validated_and_carried_into_the_plan():
    spec = load_demo()
    node = next(n for n in spec["nodes"] if n["id"] == "P1")
    node["well"]["tubing"] = _tubing()
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    plan = surf_model.build_plan(spec, model, "A", "BASE", "production")
    wells = {o["node"]: o for o in plan if o["op"] == "well_production"}
    assert wells["P1"]["tubing"]["id_mm"] == 100.0 and wells["P2"]["tubing"] is None
    for bad, code in (
        (_tubing(id_mm=-1.0), "TUBING-FIELD"),
        (_tubing(vlp_mode="MAGIC"), "TUBING-VLP"),
        (_tubing(inclination_deg=120.0), "TUBING-INCLINATION"),
    ):
        node["well"]["tubing"] = bad
        assert code in codes(surf_spec.check_spec(spec)[0])


def test_plan_carries_pseudo_components_into_the_fluid_definition():
    spec = _spec_with_pseudo()
    _f, model = surf_spec.check_spec(spec)
    plan = surf_model.build_plan(spec, model, "A", "BASE", "production")
    assert plan[0]["fluid"]["pseudo_components"][0]["name"] == "C7p"


def _production_run(spec):
    import surf_run

    _f, model = surf_spec.check_spec(spec)
    return surf_run.run_domain_case(spec, model, "A", "BASE", "production")


def test_e2e_pseudo_component_fluid_and_tubing_well_solve():
    pytest.importorskip("jpype")
    try:
        surf_model.start_jvm()
    except surf_model.ModelError as exc:
        pytest.skip(str(exc))
    tuned = mini_spec()
    for fid in ("prod_early", "prod_late"):
        comps = tuned["fluids"][fid]["components"]
        heavy = comps.pop("n-heptane") + comps.pop("nC10")
        tuned["fluids"][fid]["pseudo_components"] = [
            {
                "name": "C7p",
                "mole_fraction": heavy,
                "molar_mass_g_mol": 150.0,
                "density_g_cm3": 0.80,
            }
        ]
    with_tubing = copy.deepcopy(tuned)
    for n in with_tubing["nodes"]:
        if n["kind"] == "production_well":
            n["well"]["tubing"] = _tubing(vlp_mode="SIMPLIFIED")
    base = _production_run(tuned)
    rec = _production_run(with_tubing)
    assert base["coupling"]["converged"] and rec["coupling"]["converged"], rec[
        "coupling"
    ]
    assert all(w["status"] == "FLOWING" for w in rec["wells"])
    rate = sum(w["applied_rate_kg_s"] for w in rec["wells"])
    rate_ref = sum(w["applied_rate_kg_s"] for w in base["wells"])
    assert 0.0 < rate < rate_ref, (
        "the tubing pressure drop must reduce the rate (%s against %s)"
        % (
            rate,
            rate_ref,
        )
    )
    assert rec["nodes"]["P1"]["pressure_bara"] < base["nodes"]["P1"]["pressure_bara"]


def test_e2e_e300_fluid_is_read_and_cloned(tmp_path):
    pytest.importorskip("jpype")
    try:
        jp = surf_model.start_jvm()
    except surf_model.ModelError as exc:
        pytest.skip(str(exc))
    C = surf_model.Classes(jp)
    fluid = C("neqsim.thermo.system.SystemSrkEos")(273.15 + 100.0, 200.0)
    for name, x in {
        "methane": 0.74,
        "ethane": 0.07,
        "propane": 0.04,
        "n-butane": 0.02,
        "n-pentane": 0.01,
        "n-heptane": 0.03,
        "nC10": 0.09,
    }.items():
        fluid.addComponent(name, x)
    fluid.setMixingRule("classic")
    path = str(tmp_path / "fluid.e300")
    fluid.init(0)
    C("neqsim.thermo.util.readwrite.EclipseFluidReadWrite").write(fluid, path)
    fdef = {
        "id": "prod_early",
        "eos": "E300",
        "mixing_rule": "classic",
        "components": {},
        "multiphase_check": True,
        "e300_file": path,
    }
    a = surf_model.make_fluid(C, fdef, 80.0, 100.0)
    b = surf_model.make_fluid(C, fdef, 60.0, 50.0)
    assert int(a.getNumberOfComponents()) >= 7
    assert (
        abs(float(a.getTemperature()) - 353.15) < 1e-6
        and abs(float(b.getTemperature()) - 333.15) < 1e-6
    )
    assert (
        abs(float(a.getPressure()) - 100.0) < 1e-9
        and abs(float(b.getPressure()) - 50.0) < 1e-9
    )

    # read(path, True) adds a water component with zero moles. This is a
    # valid production deck, but it cannot supply liquid injection wells.
    spec = mini_spec()
    spec["fluids"]["injection_water"].pop("components")
    spec["fluids"]["injection_water"].update(e300_file=path, eos="E300")
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    plan = surf_model.build_plan(spec, model, "A", "BASE", "injection")
    with pytest.raises(surf_model.ModelError, match="contains no water"):
        surf_model.execute_plan(plan, jp)

    # Replace the file in place. Neither the solved case nor the Java fluid
    # cached from the previous contents may be reused.
    fluid.addComponent("water", 1.0)
    fluid.setMixingRule("classic")
    fluid.init(0)
    C("neqsim.thermo.util.readwrite.EclipseFluidReadWrite").write(fluid, path)
    updated = surf_model.build_plan(spec, model, "A", "BASE", "injection")
    assert surf_run.cache_key(plan, "injection", 1) != surf_run.cache_key(
        updated, "injection", 1
    )
    with pytest.raises(surf_model.ModelError, match="changed since model generation"):
        surf_model.execute_plan(plan, jp)
    wet = surf_model.make_fluid(C, updated[0]["fluid"], 30.0, 100.0)
    assert wet.getComponent("water").getNumberOfmoles() > 0


def test_dry_gas_injection_fails_preflight():
    spec = mini_spec()
    spec["fluids"]["injection_water"]["components"] = {
        "methane": 0.86,
        "ethane": 0.07,
        "propane": 0.03,
        "CO2": 0.02,
        "nitrogen": 0.02,
    }
    findings, _ = surf_spec.check_spec(spec)
    assert "INJECTION-WATER" in codes(findings)


def test_production_only_satellite_plan_preserves_drawing_numbers():
    import surf_diagrams

    spec = mini_spec()
    spec["structures"] = []
    for key in ("nodes", "edges"):
        spec[key] = [x for x in spec[key] if x["service"] != "injection"]
    for node in spec["nodes"]:
        node.pop("structure", None)
    del spec["fluids"]["injection_water"]
    for case in spec["cases"]:
        del (
            case["injection_reservoir_pressure_bara"],
            case["injection_pump_discharge_bara"],
        )
    spec["acceptance_criteria"] = [
        x for x in spec["acceptance_criteria"] if x["id"] != "CR-FRAC"
    ]
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    assert surf_model.build_plan(spec, model, "A", "BASE", "injection") == []
    ds = {
        "reference_concept": "A",
        "structures": [],
        "umbilical": {"spec": spec["umbilical"]},
        "registers": {
            "A": {
                "equipment": spec["nodes"],
                "lines": surf_quantities.line_register(spec, model, "A"),
            }
        },
    }
    assert [row[0] for row in surf_diagrams.sheet_plan(ds)] == [
        f"DWG-{i:02d}" for i in range(1, 16) if i not in (4, 6, 8)
    ]


@pytest.mark.parametrize("flow", [None, 0.0, -1.0])
def test_stopped_injector_skips_forward_flow_checks_but_keeps_source_balance(flow):
    spec = yaml.safe_load(
        yaml.safe_dump(mini_spec())
        .replace("INJ-SRC", "WI-SRC")
        .replace("INJ-PUMP", "WI-PUMP")
        .replace("RI-INJ", "WI-RISER")
    )
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    prod = {"wells": [], "host": {"mass_rate_kg_s": 0.0}, "node_balance": {}}
    inj = {
        "wells": [{"applied_rate_kg_s": 1.0}],
        "edges": {
            "WI-PUMP": {"flow_kg_s": 2.0},
            "WI-RISER": {"flow_kg_s": flow, "outlet_fluid": {"density_kg_m3": 1000.0}},
        },
    }
    checks = surf_design.hand_checks(spec, model, "A", "BASE", prod, inj, {})
    assert {c["id"]: c["status"] for c in checks} == {
        "HC-MASS-INJ": "FAIL",
        "HC-MASS-PROD": "PASS",
    }


def test_study_version_uses_loaded_jar(tmp_path, monkeypatch):
    import neqsim_dev_setup

    jar = tmp_path / "neqsim-3.31.0.jar"
    jar.touch()
    monkeypatch.setattr(neqsim_dev_setup, "loaded_neqsim_source", lambda probe: jar)
    assert surf_model.neqsim_version() == jar.name


@pytest.mark.parametrize("eid", ["FL-TRUNK", "INJ-PUMP"])
def test_missing_edge_service_is_an_input_error(eid):
    spec = mini_spec()
    del next(e for e in spec["edges"] if e["id"] == eid)["service"]
    assert "SERVICE-MISMATCH" in codes(surf_spec.check_spec(spec)[0])


@pytest.mark.parametrize("amount", [-0.1, None, "NaN", True, float("inf")])
def test_invalid_component_fraction_is_an_input_error(amount):
    spec = mini_spec()
    spec["fluids"]["injection_water"]["components"] = {
        "water": 1.1 if amount == -0.1 else 1.0,
        "methane": amount,
    }
    assert "FLUID-FRACTION" in codes(surf_spec.check_spec(spec)[0])


def test_injection_accepts_water_alias_and_zero_methane():
    spec = mini_spec()
    spec["fluids"]["injection_water"]["components"] = {"H2O": 1.0, "methane": 0.0}
    assert not codes(surf_spec.check_spec(spec)[0])


@pytest.mark.parametrize(
    "source, demand", [(None, 1.0), (float("nan"), 1.0), (1.0, None)]
)
def test_missing_rate_cannot_pass_or_remove_injection_mass_check(demo, source, demand):
    spec, _, model = demo
    prod = {"wells": [], "host": {"mass_rate_kg_s": 0.0}, "node_balance": {}}
    inj = {
        "wells": [{"applied_rate_kg_s": demand}],
        "edges": {"INJ-PUMP": {"flow_kg_s": source}},
    }
    checks = surf_design.hand_checks(spec, model, "A", "BASE", prod, inj, {})
    mass = next(c for c in checks if c["id"] == "HC-MASS-INJ")
    assert mass["status"] == "FAIL"
    assert mass["model"] is None or mass["hand"] is None


def test_flowline_uses_concept_roughness_and_reports_incomplete_thermal_result():
    spec = mini_spec()
    spec["concepts"][0]["edge_overrides"] = {"IFL-1": {"roughness_mm": 0.5}}
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    prod = {"wells": [], "host": {"mass_rate_kg_s": 0.0}, "node_balance": {}}
    # Darcy-Weisbach with Swamee-Jain friction at 100 kg/s and 1 mPa s.
    # The demo IFL-1 has D = 0.2445 m. Using 0.05 mm instead gives 10.117 bar.
    line = {
        "flow_kg_s": 100.0,
        "inlet_pressure_bara": 220.0,
        "outlet_pressure_bara": 220.0 - 17.991668,
        "outlet_fluid": {"density_kg_m3": 1000.0, "cp_j_kgk": None},
        "profile": {"temperature_c": [30.0, 30.0]},
        "outlet_temperature_c": 30.0,
        "u_value_w_m2k": 0.0,
    }
    inj = {
        "wells": [{"applied_rate_kg_s": 100.0}],
        "edges": {"INJ-PUMP": {"flow_kg_s": 100.0}, "IFL-1": line},
    }
    checks = surf_design.hand_checks(spec, model, "A", "BASE", prod, inj, {})
    by_id = {c["id"]: c for c in checks}
    assert by_id["HC-HYDRO-IFL-1"]["hand"] == pytest.approx(17.991668)
    assert by_id["HC-THERMAL-IFL-1"]["status"] == "FAIL"
    assert by_id["HC-THERMAL-IFL-1"]["hand"] is None
    cp = next(c for c in surf_design.water_property_check(inj) if c["unit"] == "J/kgK")
    assert cp["status"] == "WARN" and cp["deviation"] is None
    line["outlet_fluid"]["cp_j_kgk"] = 4189.0
    line["outlet_temperature_c"] = None
    checks = surf_design.hand_checks(spec, model, "A", "BASE", prod, inj, {})
    assert next(c for c in checks if c["id"] == "HC-THERMAL-IFL-1")["status"] == "FAIL"


def test_ring_profile_preserves_parallel_legs_and_handles_reversed_outlet():
    import fa_draw
    import surf_diagrams
    import surf_sheets_a as sheets

    kinds = {"W": "production_well", "H": "host"}
    nodes = [
        {"id": n, "tag": n, "kind": kinds.get(n, "junction"), "service": "production"}
        for n in "HCBAW"
    ]
    lines = [
        {
            "id": leg,
            "tag": leg,
            "kind": "flowline",
            "service": "production",
            "from": leg[0],
            "to": leg[1],
            "installed_length_m": 500.0,
            "id_mm": 200.0,
        }
        for leg in ("WA", "AB", "BC", "CA", "CH")
    ]
    ds = {
        "reference_concept": "A",
        "registers": {"A": {"equipment": nodes, "lines": lines}},
        "cases": [{"id": "BASE", "role": "design"}],
        "results": {"A": {"BASE": {"production": {}}}},
        "structures": [],
        "umbilical": {"spec": {}},
    }
    sheet = fa_draw.Sheet(
        "DWG-02", 2, 15, "Network", {"document_number": "S"}, "", "", min_text=2.2
    )
    lines.append(dict(lines[1], id="AB2", tag="AB2", installed_length_m=700.0))
    sheets.network_schematic(sheet, ds, None, {})
    assert sheet.qa()["status"] == "PASS"
    labels = {a["text"] for a in sheet.annotations if a["type"] == "text"}
    assert {"AB (AB)", "AB2 (AB2)", "CA (CA)"} <= labels
    assert {s[0] for s in surf_diagrams.sheet_plan(ds)} == {
        f"DWG-{i:02d}" for i in (1, 2, 3, 5, 11, 12, 13, 14, 15)
    }

    assert sheets._paths(ds, "A", "production", ("production_well",), "host") == [
        (2200.0, ["WA", "AB2", "BC", "CH"]),
        (2000.0, ["WA", "AB", "BC", "CH"]),
    ]
    lines[4].update({"from": "H", "to": "C"})
    pos, _, _ = sheets.graph_layout(ds, "A", "production", (30, 385), (50, 120))
    assert pos["W"][0] < pos["C"][0] < pos["H"][0]
    path, label = sheets.profile_route(ds, "A", "production")
    assert path == ["AB2"]
    assert "no directed end-to-end route" in label


def test_mixed_template_and_satellite_detail_on_a_translated_grid():
    import fa_draw
    import surf_sheets_a as sheets

    spec = mini_spec()
    spec["structures"] = spec["structures"][:1]
    for node in spec["nodes"] + spec["structures"]:
        if node.get("structure") == "T2":
            del node["structure"]
        node["x_m"] += 600000
    for edge in spec["edges"]:
        for point in edge.get("route_points", []):
            point[0] += 600000
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    register = {
        "equipment": surf_quantities.equipment_register(spec, model, "A"),
        "lines": surf_quantities.line_register(spec, model, "A"),
    }
    ds = {
        "reference_concept": "A",
        "registers": {"A": register},
        "geometry": {"A": surf_spec.case_for_concept(model, spec, "A")},
        "concepts": model["concepts"],
        "structures": spec["structures"],
        "umbilical": {"spec": spec["umbilical"]},
    }
    sheet = fa_draw.Sheet(
        "DWG-01", 1, 15, "Plan", spec["document"], "", "", min_text=2.2
    )
    sheets.field_plan(sheet, ds, None, {})
    assert sheet.qa()["status"] == "PASS"
    wells = {a["id"]: a["bbox"] for a in sheet.annotations if a["type"] == "well"}
    assert set(wells) == {"P1", "P2", "P3", "P4", "I1", "I2"}
    labels = {a["text"] for a in sheet.annotations if a["type"] == "text"}
    assert {"P3", "P4", "I2"} <= labels
    for x0, y0, x1, y1 in wells.values():
        assert 22 <= x0 < x1 <= 400
        assert 132 <= y0 < y1 <= 206

    # Removing only one template changes the ordering of the well branches.
    # Long jumper labels must clear the intermediate manifold in the schematic.
    register["pumps"] = [
        dict(
            edge,
            discharge_pressure_bara=spec["cases"][0]["injection_pump_discharge_bara"],
        )
        for edge in spec["edges"]
        if edge["kind"] == "pump"
    ]
    ds.update(
        cases=spec["cases"],
        results={"A": {"BASE": {"production": {}, "injection": {}}}},
    )
    network = fa_draw.Sheet(
        "DWG-02", 2, 15, "Network", spec["document"], "", "", min_text=2.2
    )
    sheets.network_schematic(network, ds, None, {})
    assert network.qa()["status"] == "PASS"


@pytest.mark.parametrize("index_order", [(0, 1, 2, 3), (2, 3, 0, 1), (0,), ()])
def test_field_plan_umbilical_connects_each_node_to_the_host(index_order, monkeypatch):
    import fa_draw
    import surf_sheets_a as sheets

    spec = mini_spec()
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    equipment = surf_quantities.equipment_register(spec, model, "A")
    terminations = [
        {"id": "UTA-1", "node": "M1"},
        {"id": "UTA-3", "node": "IM-1"},
        {"id": "UTA-2", "node": "M2"},
        {"id": "UTA-4", "node": "M1"},
    ]
    selected = [terminations[i] for i in index_order]
    geom = surf_spec.case_for_concept(model, spec, "A")
    dataset = {
        "reference_concept": "A",
        "registers": {
            "A": {
                "equipment": equipment,
                "lines": surf_quantities.line_register(spec, model, "A"),
            }
        },
        "geometry": {"A": geom},
        "concepts": model["concepts"],
        "structures": spec["structures"],
        "umbilical": {"spec": {"terminations": selected}},
    }
    strokes = []
    draw = sheets.D.polyline

    def capture(sheet, points, color, width, pattern=None):
        if color == sheets.D.COLORS["umbilical"]:
            assert pattern == "dot"
            strokes.append(points)
        draw(sheet, points, color, width, pattern)

    monkeypatch.setattr(sheets.D, "polyline", capture)
    sheet = fa_draw.Sheet(
        "DWG-01", 1, 15, "Plan", spec["document"], "", "", min_text=2.2
    )
    sheets.field_plan(sheet, dataset, None, {})
    assert sheet.qa()["status"] == "PASS"

    coords = {n["id"]: (n["x_m"], n["y_m"]) for n in equipment}
    plan_points = list(coords.values()) + [
        point[:2] for edge in geom.values() for point in edge["points"]
    ]
    plan = sheets.D.PlanMap(sheets.D.bbox_of(plan_points, 150.0), (22, 52, 400, 104))
    host = next(n["id"] for n in equipment if n["kind"] == "host")
    hx, hy = plan.pt(*coords[host])
    destinations = sorted({t["node"] for t in selected})
    assert [line[0] for line in strokes] == [(hx, hy)] * len(destinations)
    assert [line[-1] for line in strokes] == [
        plan.pt(*coords[node_id]) for node_id in destinations
    ]


def test_report_uses_service_kinds_instead_of_list_positions():
    from surf_report import _control_requirements

    services = [
        {"kind": "signal", "channels": 2},
        {"kind": "power", "demand_kw": 12.5},
        {"kind": "chemical"},
        {"kind": "signal", "channels": 3},
        {"kind": "power", "demand_kw": 1.5},
    ]
    assert _control_requirements(services) == "14 kW demand, 5 channels"
    assert _control_requirements(services[:1]) == "2 channels"
    assert "no power" in _control_requirements([])


def test_e2e_unconverged_injection_report_preserves_missing_evidence(
    mini_run, tmp_path
):
    from docx import Document

    # Replay the retained data as a failed solve. No second network run is needed.
    ds = copy.deepcopy(mini_run["ds"])
    spec = mini_spec()
    for criterion in spec["acceptance_criteria"]:
        criterion["id"] = criterion["id"].replace("CR-", "PROJECT-")
    ds["criteria_spec"] = spec["acceptance_criteria"]
    ds["umbilical"]["services"].reverse()
    for cid, cases in ds["results"].items():
        rec = cases["BASE"]
        rec["injection"]["coupling"]["converged"] = False
        rec["injection"]["pump_power_kw"] = None
        rec["derived"].update(converged=False, problems=["injection did not converge"])
        ds["criteria"][cid] = surf_design.evaluate_criteria(
            spec, {"BASE": rec["derived"]}
        )
        mass = next(h for h in ds["hand_checks"][cid] if h["id"] == "HC-MASS-INJ")
        mass.update(model=None, status="FAIL")
    ds["fluid_checks"] = surf_design.water_property_check({"edges": {"pipe": {}}})
    ds["comparison"] = surf_design.concept_comparison(
        spec, list(ds["concepts"]), ds["criteria"], ds["cost"]
    )
    ds["selected_concept"] = ds["comparison"]["selected"]
    ds["facts"] = surf_dataset.compute_facts(ds)
    summary = surf_study.report_stage(
        ds, spec, str(tmp_path), lambda _: None, use_word=False, strict=True
    )
    assert summary["strict_failure"]
    checks = summary["validation_checks"]
    assert checks["V-CONVERGE"] == checks["V-HAND"] == "FAIL"
    assert checks["V-FLUID"] == "WARN"
    assert checks["V-DOC-TOKENS"] == "PASS"
    document = Document(summary["docx"])
    assert any(
        cell.text == "Pump power unavailable"
        for table in document.tables
        for row in table.rows
        for cell in row.cells
    )
    text = "\n".join(p.text for p in document.paragraphs)
    assert "PROJECT-UMB FAIL" in text and "PROJECT-HYD FAIL" in text
    assert "HC-MASS-INJ" in text and "unconfirmed" in text
    assert "Mass closes below" not in text

@pytest.mark.parametrize("reverse", [False, True])
def test_single_well_structures_share_detail_labels(reverse):
    """One footprint per well must retain both IDs without colliding at field scale."""
    import fa_draw
    import surf_sheets_a as sheets

    spec = mini_spec()
    template = spec["structures"][0]
    spec["structures"] = []
    labels = set()
    for node in spec["nodes"]:
        node.pop("structure", None)
        if not node["kind"].endswith("_well"):
            continue
        structure = "S-" + node["id"]
        node["structure"] = structure
        labels.add(f"{node['id']} / {structure}")
        spec["structures"].append(
            dict(template, id=structure, name=structure,
                 x_m=node["x_m"], y_m=node["y_m"], z_m=node["z_m"],
                 length_m=10.0, width_m=10.0, slots=1)
        )
    if reverse:
        spec["nodes"].reverse()
        spec["structures"].reverse()
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    register = {
        "equipment": surf_quantities.equipment_register(spec, model, "A"),
        "lines": surf_quantities.line_register(spec, model, "A"),
    }
    ds = {
        "reference_concept": "A",
        "registers": {"A": register},
        "geometry": {"A": surf_spec.case_for_concept(model, spec, "A")},
        "concepts": model["concepts"],
        "structures": spec["structures"],
        "umbilical": {"spec": spec["umbilical"]},
    }
    sheet = fa_draw.Sheet(
        "DWG-01", 1, 15, "Plan", spec["document"], "", "", min_text=2.2
    )
    sheets.field_plan(sheet, ds, None, {})
    assert sheet.qa()["status"] == "PASS"
    texts = {a["text"] for a in sheet.annotations if a["type"] == "text"}
    assert len(labels) == 6
    assert labels <= texts
    assets = {item["id"]: item["members"] for item in sheet.items if item.get("kind") == "template"}
    assert assets == {s["id"]: [s["id"][2:]] for s in spec["structures"]}


# --- well pressures and closed-in pressure ----------------------------------------------------------
def _case(spec, case_id):
    return next(c for c in spec["cases"] if c["id"] == case_id)


def _well(spec, node_id):
    return next(n for n in spec["nodes"] if n["id"] == node_id)["well"]


def _plan_pressures(spec, case_id, service="production"):
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    plan = surf_model.build_plan(spec, model, "A", case_id, service)
    return {
        o["node"]: o["reservoir_p_bara"]
        for o in plan
        if o["op"] == "well_" + service
    }


def test_example_keeps_the_case_pressure_for_every_well_and_has_no_closed_in_warning():
    spec = load_demo()
    for case in spec["cases"]:
        produced = _plan_pressures(spec, case["id"])
        injected = _plan_pressures(spec, case["id"], "injection")
        assert set(produced.values()) == {case["production_reservoir_pressure_bara"]}
        assert set(injected.values()) == {case["injection_reservoir_pressure_bara"]}
    findings, _model = surf_spec.check_spec(spec)
    assert "CLOSED-IN-PRESSURE" not in codes(findings, "warning")


def test_well_pressure_that_the_case_would_replace_is_an_input_error():
    """Before the check, P1 was solved at 300 bara while the report printed 150."""
    spec = load_demo()
    _well(spec, "P1")["reservoir_pressure_bara"] = 150.0
    findings, _model = surf_spec.check_spec(spec)
    conflicts = [f for f in findings if f["code"] == "WELL-PRESSURE-CONFLICT"]
    # LATE is a depletion case, but wells with different pressures do not deplete as one reservoir.
    assert {f["where"].split(".")[0] for f in conflicts if "well P1 " in f["message"]} == {
        "BASE",
        "TURNDOWN",
        "LATE",
    }
    assert "well_reservoir_pressure_bara: {P1: <bara>}" in conflicts[0]["message"]


def test_case_pressure_per_well_reaches_the_plan_and_the_report():
    from surf_report import _pressure_by_case

    spec = load_demo()
    _case(spec, "BASE")["well_reservoir_pressure_bara"] = {"P1": 150.0, "I1": 170.0}
    produced = _plan_pressures(spec, "BASE")
    assert produced == {"P1": 150.0, "P2": 300.0, "P3": 300.0, "P4": 300.0}
    assert _plan_pressures(spec, "BASE", "injection") == {"I1": 170.0, "I2": 160.0}
    assert _plan_pressures(spec, "TURNDOWN")["P1"] == 300.0

    _findings, model = surf_spec.check_spec(spec)
    plan = surf_model.build_plan(spec, model, "A", "BASE", "production")
    start = {o["id"]: o["initial_p_bara"] for o in plan if o.get("type") == "live_well"}
    assert start["P1"] == 75.0 and start["P2"] == 150.0
    rows = {
        r["id"]: r for r in surf_quantities.equipment_register(spec, model, "A")
    }
    cases = list(model["cases"].values())
    assert _pressure_by_case(cases, rows["P1"]) == "BASE 150, TURNDOWN 300, LATE 190"
    assert _pressure_by_case(cases[:2], rows["P2"]) == "300"


def test_single_stated_pressure_is_not_replaced_in_a_scenario_case():
    """Only P1 states a pressure and only the design case resolves it: the other cases must not replace it silently."""
    spec = load_demo()
    for node_id in ("P2", "P3", "P4"):
        del _well(spec, node_id)["reservoir_pressure_bara"]
    _well(spec, "P1")["reservoir_pressure_bara"] = 150.0
    _case(spec, "BASE")["well_reservoir_pressure_bara"] = {"P1": 150.0}
    findings, _model = surf_spec.check_spec(spec)
    where = {
        f["where"].split(".")[0]
        for f in findings
        if f["code"] == "WELL-PRESSURE-CONFLICT"
    }
    assert where == {"TURNDOWN", "LATE"}


def test_well_block_pressure_is_optional():
    spec = load_demo()
    del _well(spec, "P1")["reservoir_pressure_bara"]
    assert _plan_pressures(spec, "LATE")["P1"] == 190.0


@pytest.mark.parametrize("value", [0.0, -300.0, None, "300", float("nan"), True])
@pytest.mark.parametrize(
    "node_id, key",
    [
        ("P1", "reservoir_pressure_bara"),
        ("P1", "productivity_index_msm3d_per_bar2"),
        ("I1", "reservoir_pressure_bara"),
        ("I1", "injectivity_kg_s_per_bar"),
    ],
)
def test_well_inputs_must_be_positive_numbers(node_id, key, value):
    spec = load_demo()
    _well(spec, node_id)[key] = value
    findings, _model = surf_spec.check_spec(spec)
    assert any(
        f["code"] == "WELL-INPUT" and f["where"] == "%s.well.%s" % (node_id, key)
        for f in findings
    )


def test_well_without_inflow_data_is_an_input_error():
    spec = load_demo()
    del _well(spec, "P1")["productivity_index_msm3d_per_bar2"]
    next(n for n in spec["nodes"] if n["id"] == "I1").pop("well")
    findings, _model = surf_spec.check_spec(spec)
    where = {f["where"] for f in findings if f["code"] == "WELL-INPUT"}
    assert where == {"P1.well.productivity_index_msm3d_per_bar2", "I1.well"}


@pytest.mark.parametrize(
    "override", [{"P1": 0.0}, {"P1": -5.0}, {"P9": 200.0}, {"M1": 200.0}, [200.0]]
)
def test_invalid_case_pressure_per_well_is_an_input_error(override):
    spec = load_demo()
    _case(spec, "BASE")["well_reservoir_pressure_bara"] = override
    findings, _model = surf_spec.check_spec(spec)
    assert "CASE-WELL" in codes(findings)


def test_design_pressure_below_the_closed_in_pressure_gives_a_warning():
    spec = load_demo()
    next(e for e in spec["edges"] if e["id"] == "FL-T2")["design"][
        "pressure_bara"
    ] = 100.0
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    warnings = [f for f in findings if f["code"] == "CLOSED-IN-PRESSURE"]
    with_line = {c for c, v in model["concepts"].items() if "FL-T2" in v["edges"]}
    assert with_line and {f["where"] for f in warnings} == with_line
    assert all(
        "300 bara" in f["message"] and "FL-T2 (100 bara)" in f["message"]
        for f in warnings
    )


def test_closed_in_check_uses_concept_overrides_and_the_strongest_well():
    spec = load_demo()
    concept = next(c for c in spec["concepts"] if c["id"] == "C")
    concept["edge_overrides"]["FL-TRUNK"]["design"] = {"pressure_bara": 250.0}
    findings, _model = surf_spec.check_spec(spec)
    assert [f["where"] for f in findings if f["code"] == "CLOSED-IN-PRESSURE"] == ["C"]

    # A higher pressure of one well in one case governs every line that is open to it.
    spec = load_demo()
    _case(spec, "TURNDOWN")["well_reservoir_pressure_bara"] = {"P3": 400.0}
    findings, model = surf_spec.check_spec(spec)
    found = surf_spec.closed_in_exceedance(
        list(model["nodes"].values()),
        [
            (r["id"], r["service"], r["design_pressure_bara"])
            for r in surf_quantities.line_register(spec, model, "A")
        ],
        model["cases"].values(),
    )
    assert (found["pressure_bara"], found["well"], found["case"]) == (
        400.0,
        "P3",
        "TURNDOWN",
    )
    assert "FL-TRUNK" in found["lines"] and "IFL-1" not in found["lines"]


@pytest.mark.parametrize("design, status", [(345.0, "PASS"), (100.0, "WARN")])
def test_closed_in_pressure_is_reported_and_validated(design, status):
    from types import SimpleNamespace

    from surf_report import SurfReportBuilder

    spec = load_demo()
    next(e for e in spec["edges"] if e["id"] == "FL-T2")["design"][
        "pressure_bara"
    ] = design
    _findings, model = surf_spec.check_spec(spec)
    ds = {
        "cases": list(model["cases"].values()),
        "registers": {
            cid: {
                "equipment": surf_quantities.equipment_register(spec, model, cid),
                "lines": surf_quantities.line_register(spec, model, cid),
            }
            for cid in model["concepts"]
        },
    }
    check = surf_validate.closed_in_check(ds)
    text = SurfReportBuilder.closed_in_statement(SimpleNamespace(ds=ds))
    assert (check["id"], check["status"]) == ("V-CLOSED-IN", status)
    assert ("FL-T2 (100 bara)" in check["detail"]) == (status == "WARN")
    assert ("FL-T2 (100 bara)" in text) == (status == "WARN")


def test_report_chapter_four_prints_the_pressures_of_the_plan():
    from unittest.mock import MagicMock

    from surf_report import SurfReportBuilder

    spec = load_demo()
    _case(spec, "BASE")["well_reservoir_pressure_bara"] = {"P1": 150.0}
    used = {c["id"]: _plan_pressures(spec, c["id"])["P1"] for c in spec["cases"]}
    _findings, model = surf_spec.check_spec(spec)
    builder = MagicMock()
    # MagicMock reads a keyword named spec as its own setting, so the attributes are set afterwards.
    builder.ref, builder.spec, builder.cases = "A", spec, list(model["cases"])
    builder.ds = {
        "cases": list(model["cases"].values()),
        "registers": {
            "A": {"equipment": surf_quantities.equipment_register(spec, model, "A")}
        },
    }
    SurfReportBuilder.interfaces(builder)
    header, rows = next(
        call.args for call in builder.table.call_args_list if call.args[0][0] == "Well"
    )
    column = header.index("Reservoir p used, by case (bara)")
    p1 = next(row for row in rows if row[0] == "P1")
    assert p1[column] == ", ".join("%s %g" % item for item in used.items())


def _three_riser_dataset(n_lines=0):
    """Minimal dataset with two production risers and one injection riser (all values synthetic)."""
    nodes, lines, geometry, edges = [], [], {}, {"production": {}, "injection": {}}
    for i, service in enumerate(("production", "production", "injection")):
        base, top = "B%d" % i, "H%d" % i
        nodes += [
            {"id": base, "tag": "PLEM-%d" % i, "kind": "plem" if service == "production" else "plet", "service": service},
            {"id": top, "tag": "HOST-%d" % i, "kind": "host" if service == "production" else "junction", "service": service},
        ]
        start, end = (base, top) if service == "production" else (top, base)
        rid = "RI-%d" % i
        lines.append(
            {
                "id": rid,
                "tag": "RI-10%d" % i,
                "kind": "riser",
                "service": service,
                "construction": "flexible" if service == "production" else "rigid",
                "from": start,
                "to": end,
                "installed_length_m": 588.0,
                "route_length_m": 588.0,
                "id_mm": 304.8,
                "od_mm": 450.0,
                "wall_mm": None,
                "insulation": "none (explicit U-value)",
                "design_pressure_bara": 345.0,
                "design_temperature_c": 120.0,
            }
        )
        points = [[420.0, 0.0, -350.0], [290.0, 0.0, -260.0], [60.0, 0.0, -25.0], [0.0, 0.0, 25.0]]
        geometry[rid] = {"points": points if service == "production" else points[::-1]}
        edges[service][rid] = {
            "inlet_pressure_bara": 49.4,
            "outlet_pressure_bara": 40.0,
            "outlet_temperature_c": 69.3,
            "flow_kg_s": 78.0,
        }
    for j in range(n_lines):
        lines.append(dict(lines[0], id="FL-%02d" % j, tag="FL-2%02d" % j, kind="flowline", wall_mm=14.3, od_mm=273.1))
    return {
        "reference_concept": "A",
        "registers": {
            "A": {
                "equipment": nodes,
                "lines": lines,
                "mto": {
                    "equipment_counts": {"host": 1, "plem": 2, "plet": 1},
                    "structure_count": 4,
                    "total_steel_kg": 5.0e6,
                    "total_insulation_m3": 1500.0,
                    "umbilical_length_m": 15200.0,
                },
            }
        },
        "geometry": {"A": geometry},
        "cases": [{"id": "BASE", "role": "design"}],
        "results": {"A": {"BASE": {s: {"edges": e} for s, e in edges.items()}}},
        "structures": [],
        "umbilical": {"spec": {}},
        "drawings_plan": [{"code": "DWG-%02d" % i, "title": "Sheet %d" % i} for i in range(1, 16)],
        "reconciliation_summary": {"n": 30, "n_pass": 30},
    }


def test_three_risers_and_a_long_line_register_stay_on_the_sheet():
    """A field with two production risers and an injection riser drew the third riser off the sheet."""
    import fa_draw
    import surf_sheets_b as sheets

    ds = _three_riser_dataset(n_lines=22)
    riser = fa_draw.Sheet("DWG-07", 7, 15, "Risers", {"document_number": "S"}, "", "", min_text=2.2)
    sheets.riser_sheet(riser, ds, None, {})
    qa = riser.qa()
    assert qa["status"] == "PASS", qa
    drawn = {item["id"] for item in riser.items if item["type"] == "line"}
    assert drawn == {"RI-0", "RI-1", "RI-2"}

    quantities = fa_draw.Sheet("DWG-15", 15, 15, "Quantities", {"document_number": "S"}, "", "", min_text=2.2)
    sheets.quantities_sheet(quantities, ds, None, {})
    qa = quantities.qa()
    assert qa["status"] == "PASS", qa


def test_labels_avoid_text_already_on_the_sheet_and_lists_stay_readable():
    import fa_draw
    import surf_draw

    sheet = fa_draw.Sheet("DWG-01", 1, 15, "Plan", {"document_number": "S"}, "", "", min_text=2.2)
    sheet.text(100.0, 100.0, "PLEM-101 (PLEM-N)", 2.5, bold=True)
    surf_draw.place_clear(sheet, 100.0, 100.0, "PLEM-102 (PLEM-S)", 2.5, bold=True)
    assert surf_draw.place_clear(sheet, 100.0, 100.0, "KP 2", 2.3, tries=0, skip=True) is None
    ids = ["LINE-%02d" % i for i in range(40)]
    surf_draw.fit_list(sheet, 25.0, 150.0, "Assets: ", ids, 124.0, 2.3)
    assert sheet.qa()["status"] == "PASS", sheet.qa()
    text = [a for a in sheet.annotations if a["type"] == "text"][-1]
    assert text["size"] >= 2.2 and "more)" in text["text"]


def _extraction_network(monkeypatch, *, solved=True, mixing_converged=True):
    """Native-result shaped fixture with a stale 15 C node input and distinct solved states."""
    from types import SimpleNamespace
    from unittest.mock import MagicMock

    net = MagicMock()
    net.isConverged.return_value = solved
    net.getNodeNames.return_value = ["W", "M", "P", "I", "OFF", "MULTI", "S"]
    net.getNodePressure.return_value = 60.0
    net.getNode.return_value.getTemperature.return_value = 288.15
    net.getAssignedNodeFluidNames.return_value = {"W"}
    net.getNodeFluid.return_value.getTemperature.return_value = 353.15
    report = net.getCompositionConvergenceReport.return_value
    report.isConverged.return_value = mixing_converged
    report.getNodeResults.return_value = {
        "M": SimpleNamespace(getTemperatureK=lambda: 349.15)
    }

    # The unowned template fluid returns 80 C for any unknown node. It is not evidence.
    def pipe(rate, forward, temperature):
        p = MagicMock()
        p.getFlowRate.return_value = rate
        p.isThermodynamicStateForward.return_value = forward
        p.getOutletFluid.return_value = (
            None
            if temperature is None
            else SimpleNamespace(getTemperature=lambda: temperature)
        )
        return p

    pipes = {
        "R": pipe(-2.0, False, 342.15),  # physical outlet P (declared from P)
        "F": pipe(3.0, True, 311.15),  # physical outlet I
        "Z": pipe(0.0, True, 333.15),  # stagnant, no evidence for OFF
        "A": pipe(1.0, True, 310.15),
        "B": pipe(1.0, True, 320.15),
    }
    net.getPipe.side_effect = pipes.__getitem__
    unit = MagicMock()
    unit.solved.return_value = solved
    unit.getLastCouplingResult.return_value.isConverged.return_value = solved
    unit.getLastCouplingResult.return_value.getWellResults.return_value = []
    edges = {
        "R": {"from": "P", "to": "M"},
        "F": {"from": "P", "to": "I"},
        "Z": {"from": "I", "to": "OFF"},
        "A": {"from": "I", "to": "MULTI"},
        "B": {"from": "S", "to": "MULTI"},
    }
    plan = [{"op": "network"}]
    plan += [
        {"op": "node", "id": n, "type": "junction"}
        for n in net.getNodeNames()
        if n != "S"
    ]
    plan += [{"op": "node", "id": "S", "type": "source", "temperature_c": 30.0}]
    plan += [{"op": "pipe", "id": eid} for eid in edges]
    domain = SimpleNamespace(
        topology=SimpleNamespace(getHydraulicNetwork=lambda: net), unit=unit, plan=plan
    )
    monkeypatch.setattr(surf_run, "extract_edge", lambda *args: {})
    monkeypatch.setattr(surf_run, "node_balance", lambda *args: {})
    return domain, edges, net


def test_extract_domain_uses_native_node_temperature_not_the_15c_network_input(
    monkeypatch,
):
    domain, edges, net = _extraction_network(monkeypatch)
    nodes = surf_run.extract_domain(None, domain, edges, None)["nodes"]
    assert nodes["M"]["temperature_c"] == pytest.approx(76.0)
    assert nodes["M"]["temperature_source"] == "mixed_node"
    assert nodes["W"]["temperature_c"] == pytest.approx(80.0)
    assert nodes["W"]["temperature_source"] == "assigned_node_fluid"
    assert nodes["P"]["temperature_c"] == pytest.approx(69.0)
    assert nodes["P"]["temperature_source"] == "single_incoming_pipe"
    assert nodes["I"]["temperature_c"] == pytest.approx(38.0)
    assert nodes["S"]["temperature_c"] == pytest.approx(30.0)
    assert nodes["S"]["temperature_source"] == "specified_source"
    assert nodes["MULTI"]["temperature_c"] is None
    assert nodes["OFF"]["temperature_c"] is None
    assert nodes["OFF"]["temperature_source"] == "unavailable"
    net.getNodeFluid.assert_called_once_with("W")


@pytest.mark.parametrize("solved,mixing_converged", [(False, True), (True, False)])
def test_unqualified_mix_never_reports_a_solved_junction_temperature(
    monkeypatch, solved, mixing_converged
):
    domain, edges, _ = _extraction_network(
        monkeypatch, solved=solved, mixing_converged=mixing_converged
    )
    nodes = surf_run.extract_domain(None, domain, edges, None)["nodes"]
    assert nodes["M"]["temperature_c"] is None
    assert nodes["M"]["temperature_source"] == "unavailable"


def test_stale_reversed_or_missing_pipe_state_is_not_a_node_temperature(monkeypatch):
    domain, edges, net = _extraction_network(monkeypatch)
    net.getPipe("R").isThermodynamicStateForward.return_value = True
    net.getPipe("F").getOutletFluid.return_value = None
    nodes = surf_run.extract_domain(None, domain, edges, None)["nodes"]
    assert nodes["P"]["temperature_c"] is None
    assert nodes["I"]["temperature_c"] is None


def test_e2e_node_temperature_matches_native_enthalpy_mixing():
    """Two hot methane feeders, one reversed declaration, and a cold default node input."""
    pytest.importorskip("jpype")
    try:
        jp = surf_model.start_jvm()
    except surf_model.ModelError as exc:
        pytest.skip(str(exc))
    C = surf_model.Classes(jp)
    net = C("LoopedPipeNetwork")("node temperature extraction")
    net.setSolverType(C.enum("LoopedPipeNetwork", "SolverType", "NEWTON_RAPHSON"))
    net.setThermalHydraulicsEnabled(True)

    def feed(temp_c):
        fluid = jp.JClass("neqsim.thermo.system.SystemSrkEos")(temp_c + 273.15, 80.0)
        fluid.addComponent("methane", 1.0)
        fluid.setMixingRule(2)
        fluid.setTotalFlowRate(2.0, "kg/sec")
        jp.JClass("neqsim.thermodynamicoperations.ThermodynamicOperations")(
            fluid
        ).TPflash()
        fluid.initProperties()
        return fluid

    cold, hot = feed(65.0), feed(80.0)
    net.setFluidTemplate(cold)
    net.addSourceNode("cold", 80.0, 7200.0)
    net.addSourceNode("hot", 80.0, 7200.0)
    net.addJunctionNode("manifold", 0.0)
    net.addSinkNode("host", 14400.0, 0.0)
    net.setNodeFluid("cold", cold)
    net.setNodeFluid("hot", hot)
    edges = {
        "cold-jumper": {"from": "cold", "to": "manifold"},
        "hot-jumper": {"from": "manifold", "to": "hot"},
        "export": {"from": "manifold", "to": "host"},
    }
    for name, edge in edges.items():
        pipe = net.addPipe(edge["from"], edge["to"], name, 20.0, 0.075)
        pipe.setOverallHeatTransferCoeff(0.0)
        pipe.setHydraulicModelType(
            C.enum("LoopedPipeNetwork", "PipeModelType", "DARCY_WEISBACH")
        )
    plan = [{"op": "pipe", "id": name} for name in edges]
    net.run(jp.JClass("java.util.UUID").randomUUID())
    assert net.isConverged()
    assert net.getPipe("hot-jumper").getFlowRate() < 0.0
    assert net.getNode("manifold").getTemperature() == pytest.approx(288.15)
    node = surf_run._node_records(net, plan, edges, solved=True)["manifold"]
    assert node["temperature_source"] == "mixed_node"
    actual = net.getNodeFluid("manifold").getTemperature() - 273.15
    assert node["temperature_c"] == pytest.approx(actual, abs=0.0005)
    assert 65.0 < actual < 80.0


@pytest.mark.parametrize(
    "domain,kind", [("production", "manifold"), ("injection", "injection_manifold")]
)
def test_functional_sheet_rejects_legacy_node_guess(monkeypatch, domain, kind):
    import fa_draw
    import surf_sheets_a as sheets

    monkeypatch.setattr(sheets, "draw_graph", lambda *args: {})
    ds = {
        "reference_concept": "A",
        "cases": [{"id": "BASE", "role": "design", "label": "Base"}],
        "registers": {
            "A": {
                "equipment": [
                    {"id": "M", "tag": "M", "kind": kind, "service": domain},
                    {"id": "OLD", "tag": "OLD", "kind": kind, "service": domain},
                ]
            }
        },
        "results": {
            "A": {
                "BASE": {
                    domain: {
                        "nodes": {
                            "M": {
                                "pressure_bara": 60.0,
                                "temperature_c": 76.0,
                                "temperature_source": "mixed_node",
                            },
                            "OLD": {"pressure_bara": 60.0, "temperature_c": 15.0},
                        }
                    }
                }
            }
        },
        "umbilical": {"spec": {}},
    }
    sh = fa_draw.Sheet(
        "DWG-03" if domain == "production" else "DWG-04",
        3,
        15,
        "Functional",
        {"document_number": "S"},
        "",
        "",
        min_text=2.2,
    )
    sheets.process_sheet(sh, ds, None, {}, domain)
    texts = [a["text"] for a in sh.annotations if a["type"] == "text"]
    assert "76.0" in texts
    assert "n/a" in texts
    assert "15.0" not in texts
    assert sh.qa()["status"] == "PASS", sh.qa()


@pytest.mark.parametrize("count", [1, 2, 3, 4, 5, 8])
def test_arrangement_pages_cover_all_structures_at_original_panel_size(count, tmp_path):
    """No template plan is dropped beyond the first page; continuation IDs stay stable."""
    import fa_draw
    import surf_diagrams

    spec = mini_spec()
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    equipment = surf_quantities.equipment_register(spec, model, "A")
    lines = surf_quantities.line_register(spec, model, "A")
    structures, all_equipment, all_lines = [], [], []
    for i in range(count):
        # Clone a real demo template and its connected internal lines on an
        # independent translated datum. The panels use world coordinates.
        original = spec["structures"][i % len(spec["structures"])]
        st = dict(original, id=f"T-{i + 1}", name=f"Template {i + 1}",
                  x_m=original["x_m"] + i * 2000)
        structures.append(st)
        members = {}
        for n in equipment:
            if n.get("structure") == original["id"]:
                new = dict(n, id=f"{n['id']}-{i + 1}", tag=f"{n['tag']}-{i + 1}",
                           structure=st["id"], x_m=n["x_m"] + i * 2000)
                members[n["id"]] = new["id"]
                all_equipment.append(new)
        for line in lines:
            if line["from"] in members and line["to"] in members:
                all_lines.append(dict(line, id=f"{line['id']}-{i + 1}",
                                      tag=f"{line['tag']}-{i + 1}",
                                      **{"from": members[line["from"]], "to": members[line["to"]]}))
    ds = {
        "reference_concept": "A",
        "registers": {"A": {"equipment": all_equipment, "lines": all_lines}},
        "structures": structures,
        "umbilical": {"spec": {}},
        "document": spec["document"],
        "results": {"A": {}},
    }
    plan = surf_diagrams.sheet_plan(ds)
    pages = [entry for entry in plan if entry[0].startswith("DWG-08")]
    expected = ["DWG-08", *[f"DWG-08.{i}" for i in range(2, (count + 1) // 2 + 1)]]
    assert [page[0] for page in pages] == expected
    all_codes = [code for code, _, _ in plan]
    assert len(all_codes) == len(set(all_codes))
    assert all_codes.index("DWG-08") < all_codes.index("DWG-09")
    ds["drawings_plan"] = [{"code": code, "title": title} for code, title, _ in plan]
    drawn, sheets = [], []
    for code, title, builder in pages:
        sheet = fa_draw.Sheet(code, all_codes.index(code) + 1, len(plan), title,
                             spec["document"], "", "", min_text=2.2)
        builder(sheet, ds, None, {})
        qa = sheet.qa()
        assert qa["status"] == "PASS", qa
        structure_items = [it["id"] for it in sheet.items if it.get("view") == "plan"]
        assert 1 <= len(structure_items) <= 2
        for stid in structure_items:
            assert any(a.get("text") == f"{stid}: plan" for a in sheet.annotations)
        drawn.extend(structure_items)
        sheets.append({"code": code, "drawing_number": sheet.drawing_number,
                       "items": sheet.items, "qa": qa["status"],
                       "png": str(tmp_path / f"{code}.png"), "svg": str(tmp_path / f"{code}.svg")})
    assert drawn == [st["id"] for st in structures]
    manifest = {"sheets": sheets, "pdf": str(tmp_path / "drawings.pdf")}
    def gate():
        return next(check for check in surf_validate.check_drawings(ds, manifest)
                    if check["id"] == "V-DWG-ARRANGEMENTS")
    assert gate()["status"] == "PASS"
    # Simulate a loss or duplicate of a plan item; overall field symbols
    # cannot satisfy the detailed arrangement gate.
    last = sheets[-1]
    item = next(it for it in last["items"] if it.get("view") == "plan")
    last["items"].remove(item)
    assert gate()["status"] == "FAIL" and item["id"] in gate()["detail"]
    last["items"].extend([item, item])
    assert gate()["status"] == "FAIL" and item["id"] in gate()["detail"]


@pytest.mark.parametrize("count", [4, 8, 12])
def test_arrangement_continuations_fit_long_drawing_register(count):
    import fa_draw
    import surf_sheets_b

    ds = _three_riser_dataset(n_lines=20)
    continuation = [
        {"code": f"DWG-08.{i}", "title": f"Template arrangement (continued {i})"}
        for i in range(2, (count + 1) // 2 + 1)
    ]
    ds["drawings_plan"][8:8] = continuation
    sheet = fa_draw.Sheet("DWG-15", len(ds["drawings_plan"]), len(ds["drawings_plan"]),
                         "Quantities", {"document_number": "S"}, "", "", min_text=2.2)
    surf_sheets_b.quantities_sheet(sheet, ds, None, {})
    assert sheet.qa()["status"] == "PASS"
    assert {row["code"] for row in continuation} <= {a["text"] for a in sheet.annotations}


@pytest.mark.parametrize("overlay", [False, True])
def test_surf_svg_exposes_drawn_nodes_lines_and_arrows(tmp_path, overlay):
    import xml.etree.ElementTree as ET

    import fa_draw
    import surf_sheets_a as sheets
    from pfd_layout_check import check_spec
    from pfd_layout_svg import load_svg

    line_id = 'line & "1"'
    services = ("production", "injection")
    ds = {
        "reference_concept": "A",
        "registers": {"A": {
            "equipment": [
                {"id": node, "tag": node, "kind": kind, "service": domain}
                for domain, pair in (
                    ("production", (("P", "production_well"), ("H", "host"))),
                    ("injection", (("S", "injection_source"), ("I", "injection_well"))),
                )
                for node, kind in pair
            ],
            "lines": [
                {
                    "id": line, "tag": line, "service": domain, "kind": "flowline",
                    "from": source, "to": target, "installed_length_m": 500.0, "id_mm": 200.0,
                }
                for domain, source, target, line in (
                    ("production", "P", "H", line_id),
                    ("injection", "S", "I", "inj"),
                )
            ],
        }},
        "cases": [{"id": "BASE", "role": "design"}],
        "results": {"A": {"BASE": {
            domain: {
                "nodes": {},
                "edges": {line_id if domain == "production" else "inj": {"flow_kg_s": 2.0}},
            }
            for domain in services
        }}},
    }
    sh = fa_draw.Sheet("DWG-02", 2, 15, "Network", {"document_number": "S"}, "", "")
    for idx, domain in enumerate(services):
        sheets.draw_graph(
            sh, ds, surf_dataset.SurfResolver(ds), {}, domain,
            (50 + 100 * idx, 120 + 100 * idx), overlay,
        )
    path = tmp_path / "network.svg"
    path.write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" width="420mm" height="297mm" viewBox="0 0 420 297">'
        + "".join(sh.els) + "</svg>",
        encoding="utf-8",
    )

    spec = load_svg(path, kind="flow")
    assert {node["tag"] for node in spec["nodes"]} == {"p:P", "p:H", "i:S", "i:I"}
    assert {edge["id"] for edge in spec["edges"]} == {"p-1", "i-1"}
    assert all(edge["arrow_end"] and len(edge["points"]) == 2 for edge in spec["edges"])
    report = check_spec(spec)
    assert not {"NO_STRUCTURE", "NO_ARROWHEAD", "NO_DIRECTION"} & {
        f["code"] for f in report.findings
    }

    tree = ET.parse(path)
    edge = next(g for g in tree.findall(".//{*}g") if g.get("data-edge") == "p-1")
    assert edge.get("data-model-id") == line_id
    edge.remove(edge.find("{*}polygon"))
    tree.write(path, encoding="utf-8")
    findings = check_spec(load_svg(path, kind="flow")).findings
    assert any(
        f["code"] in ("NO_ARROWHEAD", "NO_DIRECTION") and "p-1" in f["message"]
        for f in findings
    )


@pytest.mark.parametrize("overlay", [False, True])
@pytest.mark.parametrize("parallel_chain", [False, True])
def test_surf_branch_lanes_do_not_overlap(tmp_path, overlay, parallel_chain):
    import fa_draw
    import surf_sheets_a as sheets
    from pfd_layout_check import check_spec
    from pfd_layout_svg import load_svg

    spec = mini_spec()
    findings, model = surf_spec.check_spec(spec)
    assert not codes(findings), findings
    equipment = surf_quantities.equipment_register(spec, model, "A")
    lines = surf_quantities.line_register(spec, model, "A")
    if parallel_chain:
        def mirror(node_id):
            return node_id if node_id == "HOST-IN" else f"S-{node_id}"

        equipment += [
            dict(node, id=mirror(node["id"]), tag=f"S-{node['tag']}")
            for node in equipment
            if node["service"] == "production" and node["id"] != "HOST-IN"
        ]
        lines += [
            dict(line, id=f"S-{line['id']}", tag=f"S-{line['tag']}",
                 **{"from": mirror(line["from"]), "to": mirror(line["to"])})
            for line in lines if line["service"] == "production"
        ]
    pumps = [
        dict(edge, id=edge_id, discharge_pressure_bara=220.0)
        for edge_id, edge in surf_spec.case_for_concept(model, spec, "A").items()
        if edge["kind"] == "pump"
    ]
    domains = ("production", "injection")
    ds = {
        "reference_concept": "A",
        "registers": {"A": {"equipment": equipment, "lines": lines, "pumps": pumps}},
        "cases": [{"id": "BASE", "role": "design"}],
        "results": {"A": {"BASE": {
            domain: {
                "nodes": {},
                "edges": {line["id"]: {"flow_kg_s": 2.0} for line in lines},
            }
            for domain in domains
        }}},
    }
    sheet = fa_draw.Sheet("DWG-02", 2, 15, "Network", {"document_number": "S"}, "", "")
    for domain, band in zip(domains, ((50.0, 120.0), (150.0, 205.0))):
        sheets.draw_graph(sheet, ds, surf_dataset.SurfResolver(ds), {}, domain, band, overlay)
    path = tmp_path / "branches.svg"
    path.write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" width="420mm" height="297mm" viewBox="0 0 420 297">'
        + "".join(sheet.els) + "</svg>",
        encoding="utf-8",
    )
    layout = load_svg(path, kind="flow")
    assert len(layout["edges"]) == len(lines) + len(pumps)
    assert all(edge["arrow_end"] for edge in layout["edges"])
    report = check_spec(layout)
    assert report.counts["ERROR"] == 0, [r for r in report.findings if r["severity"] == "ERROR"]
    codes_found = {finding["code"] for finding in report.findings}
    assert "LINE_OVERLAP" not in codes_found
    if not parallel_chain:
        assert "PORT_CROWDED" not in codes_found
