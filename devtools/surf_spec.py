"""SURF study specification (``surf_study.v1``): loading, unit-explicit validation and normalisation.

The specification is one YAML/JSON document. Every physical quantity carries its unit in the key suffix
(``_m``, ``_mm``, ``_bara``, ``_c``, ``_kg_s``, ``_w_m2k``); gauge pressures, free-form units and values that read
"unavailable" are rejected, so no silent unit conversion can occur. :func:`check_spec` returns findings and a normalised
model with derived geometry (route length from the 3D polyline, hydraulic inside diameter from OD and wall, elevation
profile), concept edge sets and resolved cases. Nothing here starts the JVM.
"""

import hashlib
import math
import os
import re

from fa_units import FlowAssuranceError

SCHEMA = "surf_study.v1"
SPEC_BASE_DIR = None  # folder of the loaded study file; relative fluid files (``e300_file``) resolve against it
VLP_MODES = (
    "SIMPLIFIED",
    "BEGGS_BRILL",
    "HAGEDORN_BROWN",
    "GRAY",
    "HASAN_KABIR",
    "DUNS_ROS",
)
ID_RE = re.compile(r"^[A-Za-z0-9_\-]+$")
INPUT_CLASSES = (
    "specified",
    "measured",
    "calculated",
    "estimated",
    "synthetic",
    "unavailable",
)
READINESS = ("NOT_READY", "SCREENING", "REVIEWED")
NODE_KINDS = (
    "production_well",
    "injection_well",
    "manifold",
    "injection_manifold",
    "plem",
    "plet",
    "junction",
    "host",
    "injection_source",
    "riser_base",
    "tie_in",
)
# Required inflow coefficient and common case pressure of each kind of well.
WELL_COEFFICIENT = {
    "production_well": "productivity_index_msm3d_per_bar2",
    "injection_well": "injectivity_kg_s_per_bar",
}
CASE_PRESSURE = {
    "production_well": "production_reservoir_pressure_bara",
    "injection_well": "injection_reservoir_pressure_bara",
}
EDGE_KINDS = (
    "jumper",
    "flowline",
    "trunkline",
    "riser",
    "pipeline",
    "pump",
    "header",
    "tie_in",
)
SERVICES = ("production", "injection")
HYDRAULIC_MODELS = ("beggs_brill", "darcy_weisbach", "two_fluid")
STEEL_DENSITY = 7850.0
SEAWATER_DENSITY = 1025.0
UNAVAILABLE_RE = re.compile(r"unavailable|to be confirmed", re.IGNORECASE)
REQUIRED_TOP = (
    "schema",
    "document",
    "study",
    "sources",
    "fluids",
    "host",
    "nodes",
    "edges",
    "concepts",
    "cases",
    "acceptance_criteria",
    "solver",
    "assumptions",
    "data_gaps",
)
REQUIRED_DOC = (
    "title",
    "document_number",
    "revision",
    "issue_status",
    "readiness",
    "date",
    "company",
    "project",
)


class SpecError(FlowAssuranceError):
    """The study specification cannot be used (structural problem)."""


def finding(level, code, message, where=""):
    """One input finding: ``level`` is ``error`` or ``warning``."""
    return {"level": level, "code": code, "message": message, "where": where}


def _num(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v)


def _walk(obj, path=""):
    """Yield ``(path, key, value)`` for every leaf of a nested structure."""
    if isinstance(obj, dict):
        for k, v in obj.items():
            yield from _walk(v, "%s.%s" % (path, k) if path else str(k))
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            yield from _walk(v, "%s[%d]" % (path, i))
    else:
        yield path, path.rsplit(".", 1)[-1], obj


def scan_values(spec):
    """Findings for gauge pressures, unavailable placeholders and non-finite numbers anywhere in the specification."""
    out = []
    for path, key, val in _walk(spec):
        if key.endswith("_barg") or key.endswith("_psig"):
            out.append(
                finding(
                    "error",
                    "UNIT-GAUGE",
                    "gauge pressure key '%s' is not accepted; give absolute pressure as *_bara"
                    % path,
                    path,
                )
            )
        if (
            isinstance(val, str)
            and UNAVAILABLE_RE.search(val)
            and not key.startswith(("note", "description", "basis", "gap", "label"))
        ):
            out.append(
                finding(
                    "error",
                    "VALUE-UNAVAILABLE",
                    "'%s' is not filled in (%s)" % (path, val[:60]),
                    path,
                )
            )
        if isinstance(val, float) and not math.isfinite(val):
            out.append(
                finding("error", "VALUE-NONFINITE", "'%s' is not finite" % path, path)
            )
    return out


def route_polyline(points):
    """Cumulative 3D path length (m) at each point of an ``[[x, y, z], ...]`` polyline and the total."""
    cum = [0.0]
    for a, b in zip(points[:-1], points[1:]):
        cum.append(cum[-1] + math.sqrt(sum((b[i] - a[i]) ** 2 for i in range(3))))
    return cum


def hydraulic_id_m(edge):
    """Hydraulic inside diameter in metres: ``od - 2 wall`` for rigid pipe, ``id_mm`` for flexible pipe."""
    if edge.get("construction", "rigid") == "flexible":
        return edge["id_mm"] / 1000.0
    return (edge["od_mm"] - 2.0 * edge["wall_mm"]) / 1000.0


def resolve_path(path):
    """Absolute path of a file named in the study; a relative name resolves against the study file's folder."""
    if os.path.isabs(path) or not SPEC_BASE_DIR:
        return os.path.abspath(path)
    return os.path.abspath(os.path.join(SPEC_BASE_DIR, path))


def fluid_components(fd):
    """Mole-fraction mapping of a fluid for reports and design checks: library components, pseudo-components (marked) or the E300 file."""
    if fd.get("e300_file"):
        return {"E300 file %s" % os.path.basename(str(fd["e300_file"])): 1.0}
    out = dict(fd.get("components") or {})
    for p in fd.get("pseudo_components") or []:
        out["%s (pseudo)" % p.get("name")] = float(p.get("mole_fraction", 0.0))
    return out


def _check_fluid(fid, fd, src_ids):
    """Findings for one fluid: library components, optional TBP pseudo-components, or an E300 file carrying the composition."""
    f = []
    where = "fluids." + fid
    if not isinstance(fd, dict):
        return [finding("error", "FLUID", "fluid %s must be a mapping" % fid, where)]
    comps = fd.get("components", {})
    if comps is None:
        comps = {}
    if not isinstance(comps, dict):
        return [
            finding(
                "error",
                "FLUID-COMPONENTS",
                "fluid %s components must map component names to mole fractions" % fid,
                where + ".components",
            )
        ]
    pseudo = fd.get("pseudo_components") or []
    e300 = fd.get("e300_file")
    if e300:
        if comps or pseudo:
            f.append(
                finding(
                    "error",
                    "FLUID-E300-MIX",
                    "fluid %s names an e300_file and also components; the E300 file carries the whole composition"
                    % fid,
                    where,
                )
            )
        if not os.path.isfile(resolve_path(str(e300))):
            f.append(
                finding(
                    "error",
                    "FLUID-E300-FILE",
                    "fluid %s e300_file %r not found (relative names resolve against the study file)"
                    % (fid, e300),
                    where,
                )
            )
        if fd.get("eos") not in (None, "E300"):
            f.append(
                finding(
                    "error",
                    "FLUID-E300-EOS",
                    "fluid %s with an e300_file takes its EOS from the file; leave eos out or use E300"
                    % fid,
                    where,
                )
            )
    else:
        # A sum of one can hide a negative fraction offset by another component.
        # Keep zero amounts so the component list can be shared across cases.
        total = 0.0
        for name, amount in comps.items():
            if not _num(amount) or not 0.0 <= amount <= 1.0:
                f.append(
                    finding(
                        "error",
                        "FLUID-FRACTION",
                        "fluid %s component %s needs a numeric mole fraction in [0, 1]"
                        % (fid, name),
                        "%s.components.%s" % (where, name),
                    )
                )
            else:
                total += amount
        names = set(comps)
        for i, p in enumerate(pseudo):
            pw = "%s.pseudo_components[%d]" % (where, i)
            if not p.get("name") or p.get("name") in names:
                f.append(
                    finding(
                        "error",
                        "PSEUDO-NAME",
                        "pseudo-component %d needs a unique name that is not a library component"
                        % i,
                        pw,
                    )
                )
            names.add(p.get("name"))
            if not (_num(p.get("mole_fraction")) and p["mole_fraction"] > 0.0):
                f.append(
                    finding(
                        "error",
                        "PSEUDO-FRACTION",
                        "pseudo-component %s needs a positive mole_fraction"
                        % p.get("name"),
                        pw,
                    )
                )
            else:
                total += float(p["mole_fraction"])
            if not (
                _num(p.get("molar_mass_g_mol"))
                and 30.0 <= p["molar_mass_g_mol"] <= 1500.0
            ):
                f.append(
                    finding(
                        "error",
                        "PSEUDO-MOLAR-MASS",
                        "pseudo-component %s needs molar_mass_g_mol between 30 and 1500"
                        % p.get("name"),
                        pw,
                    )
                )
            if not (_num(p.get("density_g_cm3")) and 0.4 <= p["density_g_cm3"] <= 1.5):
                f.append(
                    finding(
                        "error",
                        "PSEUDO-DENSITY",
                        "pseudo-component %s needs density_g_cm3 (specific gravity) between 0.4 and 1.5"
                        % p.get("name"),
                        pw,
                    )
                )
        if not (comps or pseudo) or abs(total - 1.0) > 1.0e-6:
            f.append(
                finding(
                    "error",
                    "FLUID-SUM",
                    "fluid %s mole fractions sum to %.8f, expected 1" % (fid, total),
                    where,
                )
            )
    if fd.get("source") not in src_ids:
        f.append(
            finding(
                "error",
                "FLUID-SOURCE",
                "fluid %s cites unknown source %r" % (fid, fd.get("source")),
                where,
            )
        )
    return f


def _check_well_tubing(nid, n):
    """Findings for the optional tubing of a production well (``well.tubing``)."""
    f = []
    t = (n.get("well") or {}).get("tubing")
    if t is None:
        return f
    where = "%s.well.tubing" % nid
    if n.get("kind") != "production_well":
        f.append(
            finding(
                "error",
                "TUBING-KIND",
                "node %s: tubing is only supported on production wells" % nid,
                where,
            )
        )
    for key in ("length_m", "id_mm", "bottomhole_temperature_c"):
        if not _num(t.get(key)) or (
            key != "bottomhole_temperature_c" and t[key] <= 0.0
        ):
            f.append(
                finding(
                    "error",
                    "TUBING-FIELD",
                    "node %s: tubing.%s must be a positive number" % (nid, key),
                    where,
                )
            )
    if t.get("vlp_mode", "BEGGS_BRILL") not in VLP_MODES:
        f.append(
            finding(
                "error",
                "TUBING-VLP",
                "node %s: tubing.vlp_mode must be one of %s" % (nid, VLP_MODES),
                where,
            )
        )
    inc = t.get("inclination_deg", 90.0)
    if not (_num(inc) and 0.0 < inc <= 90.0):
        f.append(
            finding(
                "error",
                "TUBING-INCLINATION",
                "node %s: tubing.inclination_deg must be in (0, 90] (90 = vertical)"
                % nid,
                where,
            )
        )
    return f


def _positive(value):
    """True for a finite number above zero."""
    return _num(value) and value > 0


def _check_well_inputs(nid, n):
    """Findings for the inflow data of a well node.

    The inflow coefficient is required and must be positive, because a zero or negative value gives a well without
    physical inflow. ``reservoir_pressure_bara`` is optional: without it, the well uses the pressure of each case.
    """
    coefficient = WELL_COEFFICIENT.get(n.get("kind"))
    if coefficient is None:
        return []
    where = "%s.well" % nid
    well = n.get("well")
    if not isinstance(well, dict):
        return [
            finding("error", "WELL-INPUT", "well %s needs a well block" % nid, where)
        ]
    checked = [coefficient]
    if "reservoir_pressure_bara" in well:
        checked.append("reservoir_pressure_bara")
    return [
        finding(
            "error",
            "WELL-INPUT",
            "well %s needs positive %s, got %r" % (nid, key, well.get(key)),
            "%s.%s" % (where, key),
        )
        for key in checked
        if not _positive(well.get(key))
    ]


def reservoir_pressure_bara(case, node):
    """Reservoir pressure (bara) that ``node`` uses in ``case``.

    A value for the well in ``case.well_reservoir_pressure_bara`` comes first, then the common pressure of the case for
    producers or injectors. Model generation, input checks and the report all call this function, so the pressure that
    is printed is the pressure that is solved.
    """
    override = (case.get("well_reservoir_pressure_bara") or {}).get(node["id"])
    return override if override is not None else case[CASE_PRESSURE[node["kind"]]]


def _check_case_wells(nodes, cases):
    """Findings for well pressures that a case would otherwise replace without notice.

    The ``well`` block holds the pressure of the design basis, while each case has one common pressure per service.
    They may differ in one situation only: the blocks of a service all state the common pressure of a design case, and
    a scenario case moves the wells together, as in late-life depletion. Any other difference is ambiguous and needs a
    value for that well in the case.
    """
    f = []
    for cid, case in cases.items():
        overrides = case.get("well_reservoir_pressure_bara")
        if overrides is None:
            overrides = {}
        path = "%s.well_reservoir_pressure_bara" % cid
        if not isinstance(overrides, dict):
            f.append(
                finding("error", "CASE-WELL", path + " must map well ids to bara", path)
            )
            continue
        for nid, value in overrides.items():
            if (nodes.get(nid) or {}).get("kind") not in CASE_PRESSURE:
                f.append(
                    finding(
                        "error", "CASE-WELL", "%s: %r is not a well" % (path, nid), path
                    )
                )
            elif not _positive(value):
                f.append(
                    finding(
                        "error",
                        "CASE-WELL",
                        "%s.%s must be positive, got %r" % (path, nid, value),
                        path,
                    )
                )
        for kind, case_key in CASE_PRESSURE.items():
            stated = {
                nid: n["well"]["reservoir_pressure_bara"]
                for nid, n in nodes.items()
                if n["kind"] == kind and "reservoir_pressure_bara" in n["well"]
            }
            common = case.get(case_key)
            design_pressures = [
                c.get(case_key) for c in cases.values() if c.get("role") == "design"
            ]
            moves_together = (
                case.get("role") != "design"
                and len(set(stated.values())) == 1
                and next(iter(stated.values())) in design_pressures
            )
            if moves_together or not _positive(common):
                continue
            for nid, pressure in stated.items():
                if pressure != common and nid not in overrides:
                    f.append(
                        finding(
                            "error",
                            "WELL-PRESSURE-CONFLICT",
                            "well %s states reservoir pressure %g bara but case %s gives %g bara (%s). "
                            "State which one applies: %s: {%s: <bara>}"
                            % (nid, pressure, cid, common, case_key, path, nid),
                            path,
                        )
                    )
    return f


def closed_in_exceedance(nodes, lines, cases):
    """Production lines with a design pressure below the closed-in pressure, or None when there are none.

    When the outlet closes, flow and friction stop and every line that is open to the wells rises towards the pressure
    of the strongest well. The highest reservoir pressure of any producer in any case is used as the closed-in
    pressure. The weight of the fluid column in the well is not subtracted, which makes this a safe first estimate.
    ``nodes`` and ``cases`` are iterables of records. ``lines`` holds ``(id, service, design pressure or None)`` of one
    concept, with its overrides applied.
    """
    candidates = [
        (reservoir_pressure_bara(case, node), node["id"], case["id"])
        for case in cases
        for node in nodes
        if node["kind"] == "production_well"
    ]
    if not candidates:
        return None
    pressure, well, case_id = max(candidates, key=lambda row: row[0])
    too_low = {
        line_id: design
        for line_id, service, design in lines
        if service == "production" and _num(design) and design < pressure
    }
    if not too_low:
        return None
    return {
        "pressure_bara": pressure,
        "well": well,
        "case": case_id,
        "lines": too_low,
        "text": "closed-in pressure up to %g bara (reservoir pressure of %s in case %s) is above the design pressure "
        "of %s. Use a higher design pressure or a pressure protection system, or document a lower closed-in "
        "wellhead pressure."
        % (
            pressure,
            well,
            case_id,
            ", ".join("%s (%g bara)" % item for item in too_low.items()),
        ),
    }


def check_spec(spec):
    """Validate ``spec`` and return ``(findings, model)``; ``model`` is None when a structural error prevents normalisation."""
    f = []
    if not isinstance(spec, dict):
        raise SpecError("the study specification must be a mapping")
    if spec.get("schema") != SCHEMA:
        f.append(
            finding(
                "error",
                "SCHEMA",
                "schema must be '%s', got %r" % (SCHEMA, spec.get("schema")),
                "schema",
            )
        )
    for key in REQUIRED_TOP:
        if key not in spec:
            f.append(
                finding(
                    "error", "MISSING-SECTION", "section '%s' is missing" % key, key
                )
            )
    if any(x["code"] == "MISSING-SECTION" for x in f):
        return f, None
    f.extend(scan_values(spec))
    doc = spec["document"]
    for key in REQUIRED_DOC:
        if doc.get(key) in (None, ""):
            f.append(
                finding(
                    "error",
                    "DOC-FIELD",
                    "document.%s is missing" % key,
                    "document." + key,
                )
            )
    if doc.get("readiness") not in READINESS:
        f.append(
            finding(
                "error",
                "DOC-READINESS",
                "document.readiness must be one of %s" % (READINESS,),
                "document.readiness",
            )
        )
    if doc.get("readiness") == "REVIEWED" and not (spec.get("review") or {}).get(
        "record"
    ):
        f.append(
            finding(
                "error",
                "DOC-REVIEWED",
                "readiness REVIEWED needs a recorded human review (review.record)",
                "document.readiness",
            )
        )
    src_ids = set()
    for s in spec["sources"]:
        if s.get("input_class") not in INPUT_CLASSES:
            f.append(
                finding(
                    "error",
                    "SOURCE-CLASS",
                    "source %s input_class must be one of %s"
                    % (s.get("id"), INPUT_CLASSES),
                    "sources",
                )
            )
        src_ids.add(s.get("id"))
    fluids = spec["fluids"]
    for fid, fd in fluids.items():
        f.extend(_check_fluid(fid, fd, src_ids))
    nodes, edges = {}, {}
    for n in spec["nodes"]:
        nid = str(n.get("id"))
        if not ID_RE.match(nid):
            f.append(
                finding(
                    "error",
                    "ID-CHARS",
                    "node id %r contains characters other than letters, digits, '_' and '-'"
                    % nid,
                    nid,
                )
            )
        if nid in nodes:
            f.append(
                finding("error", "ID-DUPLICATE", "duplicate node id %s" % nid, nid)
            )
        if n.get("kind") not in NODE_KINDS:
            f.append(
                finding(
                    "error",
                    "NODE-KIND",
                    "node %s kind must be one of %s" % (nid, NODE_KINDS),
                    nid,
                )
            )
        if n.get("service") not in SERVICES:
            f.append(
                finding(
                    "error",
                    "NODE-SERVICE",
                    "node %s service must be production or injection" % nid,
                    nid,
                )
            )
        for axis in ("x_m", "y_m", "z_m"):
            if not _num(n.get(axis)):
                f.append(
                    finding(
                        "error",
                        "GEOMETRY-MISSING",
                        "node %s has no numeric %s (route geometry is required)"
                        % (nid, axis),
                        nid,
                    )
                )
        if n.get("source") not in src_ids:
            f.append(
                finding(
                    "error",
                    "NODE-SOURCE",
                    "node %s cites unknown source %r" % (nid, n.get("source")),
                    nid,
                )
            )
        nodes[nid] = n
        f.extend(_check_well_tubing(nid, n))
        f.extend(_check_well_inputs(nid, n))
    for e in spec["edges"]:
        eid = str(e.get("id"))
        if not ID_RE.match(eid):
            f.append(
                finding(
                    "error",
                    "ID-CHARS",
                    "edge id %r contains characters other than letters, digits, '_' and '-'"
                    % eid,
                    eid,
                )
            )
        if eid in edges or eid in nodes:
            f.append(
                finding("error", "ID-DUPLICATE", "duplicate identifier %s" % eid, eid)
            )
        if e.get("kind") not in EDGE_KINDS:
            f.append(
                finding(
                    "error",
                    "EDGE-KIND",
                    "edge %s kind must be one of %s" % (eid, EDGE_KINDS),
                    eid,
                )
            )
        for end in ("from", "to"):
            if e.get(end) not in nodes:
                f.append(
                    finding(
                        "error",
                        "EDGE-ENDPOINT",
                        "edge %s %s-node %r does not exist" % (eid, end, e.get(end)),
                        eid,
                    )
                )
        edges[eid] = e
    if any(x["level"] == "error" for x in f):
        return f, None
    model = {
        "nodes": nodes,
        "edges": {},
        "structures": {s["id"]: s for s in spec.get("structures", [])},
    }
    for eid, e in edges.items():
        f.extend(_check_edge(e, nodes, model, src_ids))
    # v1 binds addLiquidInjectionZone and applies water-only hand checks.
    # A fluid identifier alone says nothing about the composition behind it.
    if any(e.get("service") == "injection" for e in edges.values()):
        water = fluids.get("injection_water") or {}
        components = water.get("components") or {}
        if not water.get("e300_file") and not any(
            str(name).lower() in ("water", "h2o") and _num(amount) and amount > 0
            for name, amount in components.items()
        ):
            f.append(
                finding(
                    "error",
                    "INJECTION-WATER",
                    "Injection requires liquid water in fluids.injection_water. Gas injection is unsupported by surf_study.v1.",
                    "fluids.injection_water",
                )
            )
    f.extend(_check_ports(edges))
    concepts = _resolve_concepts(spec, edges, nodes, f)
    model["concepts"] = concepts
    model["cases"] = _resolve_cases(spec, f)
    f.extend(_check_case_wells(nodes, model["cases"]))
    f.extend(_check_umbilical(spec, nodes))
    f.extend(_check_criteria(spec))
    if not any(item["level"] == "error" for item in f):
        for cid, concept in concepts.items():
            exceedance = closed_in_exceedance(
                [nodes[nid] for nid in concept["nodes"]],
                [
                    (eid, e["service"], (e.get("design") or {}).get("pressure_bara"))
                    for eid, e in case_for_concept(model, spec, cid).items()
                ],
                model["cases"].values(),
            )
            if exceedance:
                f.append(
                    finding(
                        "warning",
                        "CLOSED-IN-PRESSURE",
                        "concept %s: %s" % (cid, exceedance["text"]),
                        cid,
                    )
                )
        for criterion in spec["acceptance_criteria"]:
            if criterion["quantity"] != "cooldown_time_h":
                continue
            for cid, concept in concepts.items():
                active = {
                    eid: {**edges[eid], **(concept["overrides"].get(eid) or {})}
                    for eid in concept["edges"]
                }
                if cooldown_trunk(active) is None:
                    f.append(
                        finding(
                            "warning",
                            "COOLDOWN-NO-TRUNK",
                            "%s: no production trunkline in concept %s; cooldown "
                            "will be NOT ASSESSED, preventing cost ranking."
                            % (criterion.get("id", "cooldown_time_h"), cid),
                            cid,
                        )
                    )
    return f, model


def cooldown_trunk(edges):
    """Return the first active production trunkline ID, or None."""
    return next(
        (
            eid
            for eid, e in edges.items()
            if e["kind"] == "trunkline" and e["service"] == "production"
        ),
        None,
    )


def _check_edge(e, nodes, model, src_ids):
    f, eid = [], e["id"]
    a, b = nodes[e["from"]], nodes[e["to"]]
    pts = (
        [[a["x_m"], a["y_m"], a["z_m"]]]
        + [list(map(float, p)) for p in (e.get("route_points") or [])]
        + [[b["x_m"], b["y_m"], b["z_m"]]]
    )
    if any(len(p) != 3 or not all(_num(v) for v in p) for p in pts):
        f.append(
            finding(
                "error",
                "GEOMETRY-MISSING",
                "edge %s route_points must be [x, y, z] triples" % eid,
                eid,
            )
        )
        return f
    cum = route_polyline(pts)
    route_len = cum[-1]
    allowance = float(e.get("allowance_fraction", 0.0))
    if allowance < 0.0 or (allowance > 0.0 and not e.get("allowance_basis")):
        f.append(
            finding(
                "error",
                "ALLOWANCE",
                "edge %s: a length allowance needs allowance_basis and must be >= 0 (no double counting)"
                % eid,
                eid,
            )
        )
    installed = route_len * (1.0 + allowance)
    declared = e.get("declared_length_m")
    if declared is not None and abs(declared - route_len) > fa_units_len_tol(route_len):
        f.append(
            finding(
                "error",
                "LENGTH-CONFLICT",
                "edge %s declared_length_m %.1f disagrees with the route polyline %.1f m (1%% tolerance)"
                % (eid, declared, route_len),
                eid,
            )
        )
    if a["service"] != b["service"] or e.get("service") != a["service"]:
        f.append(
            finding(
                "error",
                "SERVICE-MISMATCH",
                "edge %s service %r does not match its end nodes (%s, %s)"
                % (eid, e.get("service"), a["service"], b["service"]),
                eid,
            )
        )
    if e["kind"] == "pump":
        rec = {
            "id": eid,
            "points": pts,
            "chainage_m": cum,
            "route_length_m": 0.0,
            "installed_length_m": 0.0,
            "id_m": None,
            "od_m": None,
        }
        pump = e.get("pump") or {}
        if not _num(pump.get("discharge_pressure_bara")) or not (
            0 < pump.get("efficiency", 0) <= 1
        ):
            f.append(
                finding(
                    "error",
                    "PUMP-INPUT",
                    "pump edge %s needs pump.discharge_pressure_bara and 0 < efficiency <= 1"
                    % eid,
                    eid,
                )
            )
        model["edges"][eid] = dict(e, **rec)
        return f
    if route_len <= 0.0:
        f.append(
            finding(
                "error", "GEOMETRY-ZERO", "edge %s has zero route length" % eid, eid
            )
        )
    construction = e.get("construction", "rigid")
    if construction not in ("rigid", "flexible"):
        f.append(
            finding(
                "error",
                "CONSTRUCTION",
                "edge %s construction must be rigid or flexible" % eid,
                eid,
            )
        )
    od_m = id_m = None
    try:
        if construction == "rigid":
            od, wt = float(e["od_mm"]), float(e["wall_mm"])
            if not (od > 0 and 0 < wt < od / 2.0):
                raise KeyError("wall")
            id_calc = (od - 2.0 * wt) / 1000.0
            if (
                e.get("id_mm") is not None
                and abs(e["id_mm"] / 1000.0 - id_calc) > 0.0005
            ):
                f.append(
                    finding(
                        "error",
                        "DIMENSION-CONFLICT",
                        "edge %s id_mm %.1f conflicts with OD %.1f - 2 x wall %.1f = %.1f mm"
                        % (eid, e["id_mm"], od, wt, id_calc * 1000),
                        eid,
                    )
                )
            od_m, id_m = od / 1000.0, id_calc
        else:
            id_m = float(e["id_mm"]) / 1000.0
            od_m = float(e["od_mm"]) / 1000.0 if e.get("od_mm") else None
    except (KeyError, TypeError, ValueError):
        f.append(
            finding(
                "error",
                "DIMENSION-MISSING",
                "edge %s needs od_mm and wall_mm (rigid) or id_mm (flexible) with 0 < wall < OD/2"
                % eid,
                eid,
            )
        )
    h = e.get("hydraulic") or {}
    if h.get("model") not in HYDRAULIC_MODELS:
        f.append(
            finding(
                "error",
                "HYDRAULIC-MODEL",
                "edge %s hydraulic.model must be one of %s" % (eid, HYDRAULIC_MODELS),
                eid,
            )
        )
    if not isinstance(h.get("segments"), int) or h["segments"] < 1:
        f.append(
            finding(
                "error",
                "HYDRAULIC-SEGMENTS",
                "edge %s hydraulic.segments must be an integer >= 1" % eid,
                eid,
            )
        )
    th = e.get("thermal") or {}
    if not _num(th.get("ambient_c")):
        f.append(
            finding(
                "error", "THERMAL-MISSING", "edge %s needs thermal.ambient_c" % eid, eid
            )
        )
    if construction == "flexible" and not _num(th.get("u_value_w_m2k")):
        f.append(
            finding(
                "error",
                "THERMAL-FLEX",
                "flexible edge %s needs a supplier u_value_w_m2k (not derived from the steel layer stack)"
                % eid,
                eid,
            )
        )
    if (
        construction == "rigid"
        and not (e.get("insulation") or {}).get("material")
        and not _num(th.get("u_value_w_m2k"))
    ):
        f.append(
            finding(
                "error",
                "THERMAL-RIGID",
                "rigid edge %s needs insulation.material or an explicit u_value_w_m2k"
                % eid,
                eid,
            )
        )
    dsg = e.get("design") or {}
    if not (_num(dsg.get("pressure_bara")) and _num(dsg.get("temperature_c"))):
        f.append(
            finding(
                "warning",
                "DESIGN-LIMITS",
                "edge %s has no design.pressure_bara/temperature_c; the rating check is not assessed"
                % eid,
                eid,
            )
        )
    if e.get("source") not in src_ids:
        f.append(
            finding(
                "error",
                "EDGE-SOURCE",
                "edge %s cites unknown source %r" % (eid, e.get("source")),
                eid,
            )
        )
    model["edges"][eid] = dict(
        e,
        points=pts,
        chainage_m=cum,
        route_length_m=route_len,
        installed_length_m=installed,
        id_m=id_m,
        od_m=od_m,
    )
    return f


def fa_units_len_tol(length):
    """Length agreement tolerance for a declared length: 1 % of the length."""
    return 0.01 * max(length, 1.0)


def _check_ports(edges):
    f, seen = [], {}
    for e in edges.values():
        for end, port in (("from", e.get("from_port")), ("to", e.get("to_port"))):
            if not port:
                f.append(
                    finding(
                        "error",
                        "PORT-MISSING",
                        "edge %s has no %s_port" % (e["id"], end),
                        e["id"],
                    )
                )
                continue
            key = (e[end], port)
            if key in seen and seen[key] != e["id"]:
                f.append(
                    finding(
                        "error",
                        "PORT-DUPLICATE",
                        "port '%s' on node %s is used by both %s and %s"
                        % (port, e[end], seen[key], e["id"]),
                        e["id"],
                    )
                )
            seen[key] = e["id"]
    return f


def _resolve_concepts(spec, edges, nodes, f):
    out = {}
    connected_any = {e["from"] for e in edges.values()} | {
        e["to"] for e in edges.values()
    }
    for n in nodes:
        if n not in connected_any:
            f.append(
                finding(
                    "error",
                    "TOPOLOGY-ORPHAN",
                    "node %s is not connected to any edge (disconnected port or missing line)"
                    % n,
                    n,
                )
            )
    for c in spec["concepts"]:
        cid = c.get("id")
        if not cid or not ID_RE.match(str(cid)):
            f.append(
                finding(
                    "error", "CONCEPT-ID", "concept id %r is invalid" % cid, "concepts"
                )
            )
            continue
        active = [
            eid
            for eid, e in edges.items()
            if not e.get("concepts") or cid in e["concepts"]
        ]
        overrides = c.get("edge_overrides") or {}
        for eid in overrides:
            if eid not in edges:
                f.append(
                    finding(
                        "error",
                        "CONCEPT-OVERRIDE",
                        "concept %s overrides unknown edge %s" % (cid, eid),
                        cid,
                    )
                )
        used = {edges[eid]["from"] for eid in active} | {
            edges[eid]["to"] for eid in active
        }
        f.extend(_connectivity(cid, edges, nodes, active, used))
        out[cid] = {
            "id": cid,
            "label": c.get("label", cid),
            "description": c.get("description", ""),
            "edges": active,
            "nodes": sorted(used),
            "overrides": overrides,
            "feasibility": c.get("feasibility_note", ""),
        }
    if len(out) < 2:
        f.append(
            finding(
                "error",
                "CONCEPTS",
                "at least two design alternatives (concepts) are required for concept selection",
                "concepts",
            )
        )
    return out


def _connectivity(cid, edges, nodes, active, used):
    """Every used node must reach a host or sit on a path from an injection source (undirected connectivity per service)."""
    f = []
    adj = {n: set() for n in used}
    for eid in active:
        a, b = edges[eid]["from"], edges[eid]["to"]
        adj[a].add(b)
        adj[b].add(a)
    for service, anchor_kind in (
        ("production", "host"),
        ("injection", "injection_source"),
    ):
        group = [n for n in used if nodes[n]["service"] == service]
        anchors = [n for n in group if nodes[n]["kind"] == anchor_kind]
        if not group:
            continue
        if not anchors:
            f.append(
                finding(
                    "error",
                    "TOPOLOGY-ANCHOR",
                    "concept %s has no %s node in the %s service"
                    % (cid, anchor_kind, service),
                    cid,
                )
            )
            continue
        seen, stack = set(anchors[:1]), list(anchors[:1])
        while stack:
            for m in adj[stack.pop()]:
                if m not in seen:
                    seen.add(m)
                    stack.append(m)
        for n in group:
            if n not in seen:
                f.append(
                    finding(
                        "error",
                        "TOPOLOGY-DISCONNECTED",
                        "concept %s: node %s is not connected to the %s anchor"
                        % (cid, n, service),
                        cid,
                    )
                )
    return f


def _resolve_cases(spec, f):
    out, seen = {}, set()
    for c in spec["cases"]:
        cid = c.get("id")
        if not cid or not ID_RE.match(str(cid)) or cid in seen:
            f.append(
                finding(
                    "error",
                    "CASE-ID",
                    "case id %r is invalid or duplicated" % cid,
                    "cases",
                )
            )
            continue
        seen.add(cid)
        if c.get("production_fluid") not in spec["fluids"]:
            f.append(
                finding(
                    "error",
                    "CASE-FLUID",
                    "case %s production_fluid %r is not a defined fluid"
                    % (cid, c.get("production_fluid")),
                    cid,
                )
            )
        pressures = ["host_pressure_bara", "production_reservoir_pressure_bara"]
        if any(edge.get("service") == "injection" for edge in spec["edges"]):
            pressures.extend(
                ("injection_pump_discharge_bara", "injection_reservoir_pressure_bara")
            )
        for key in pressures:
            if not _num(c.get(key)) or c[key] <= 0:
                f.append(
                    finding(
                        "error",
                        "CASE-INPUT",
                        "case %s needs positive %s" % (cid, key),
                        cid,
                    )
                )
        out[cid] = dict(c, productivity_scale=float(c.get("productivity_scale", 1.0)))
    if not any(c.get("role") == "design" for c in out.values()):
        f.append(
            finding("error", "CASE-ROLE", "one case must have role 'design'", "cases")
        )
    return out


def _check_umbilical(spec, nodes):
    f, umb = [], spec.get("umbilical")
    if not umb:
        f.append(
            finding(
                "warning",
                "UMBILICAL",
                "no umbilical specified: chemical distribution is not assessed",
                "umbilical",
            )
        )
        return f
    if not _num(umb.get("length_m")) or umb["length_m"] <= 0:
        f.append(
            finding(
                "error",
                "UMBILICAL-LENGTH",
                "umbilical.length_m must be positive",
                "umbilical",
            )
        )

    def require(record, path, text=(), numbers=()):
        for key in text + numbers:
            value = record.get(key)
            if not (_num(value) if key in numbers else value):
                field = "%s.%s" % (path, key)
                f.append(
                    finding(
                        "error",
                        "UMBILICAL-FIELD",
                        field + " is missing or invalid",
                        field,
                    )
                )

    require(
        umb,
        "umbilical",
        ("id", "tag"),
        ("chemical_supply_pressure_bara", "required_margin_bar"),
    )
    for key in ("terminations", "services"):
        if not isinstance(umb.get(key), list) or not all(
            isinstance(row, dict) for row in umb[key]
        ):
            path = "umbilical." + key
            f.append(
                finding(
                    "error",
                    "UMBILICAL-FIELD",
                    path + " must be a list of records",
                    path,
                )
            )
            return f
    for i, t in enumerate(umb["terminations"]):
        path = "umbilical.terminations[%d]" % i
        require(t, path, ("id",), ("route_length_m",))
        if t.get("node") not in nodes:
            f.append(
                finding(
                    "error", "UMBILICAL-TERMINATION", path + " needs a known node", path
                )
            )
    numeric_fields = {
        "chemical": ("tube_id_mm", "rate_kg_s"),
        "hydraulic": ("tube_id_mm",),
        "power": ("demand_kw",),
        "signal": ("channels",),
    }
    for i, s in enumerate(umb["services"]):
        require(
            s,
            "umbilical.services[%d]" % i,
            ("id", "purpose"),
            numeric_fields.get(s.get("kind"), ()),
        )
        if s.get("kind") not in ("chemical", "hydraulic", "power", "signal"):
            f.append(
                finding(
                    "error",
                    "UMBILICAL-KIND",
                    "umbilical service %s has an unknown kind" % s.get("id"),
                    "umbilical",
                )
            )
        if s.get("consumer") not in nodes and s.get("kind") in (
            "chemical",
            "hydraulic",
        ):
            f.append(
                finding(
                    "error",
                    "UMBILICAL-CONSUMER",
                    "umbilical service %s consumer %r is not a node"
                    % (s.get("id"), s.get("consumer")),
                    "umbilical",
                )
            )
        if s.get("kind") == "chemical" and s.get("fluid") not in spec["fluids"]:
            f.append(
                finding(
                    "error",
                    "UMBILICAL-FLUID",
                    "chemical service %s fluid %r is not defined"
                    % (s.get("id"), s.get("fluid")),
                    "umbilical",
                )
            )
    return f


def _check_criteria(spec):
    f = []
    for c in spec["acceptance_criteria"]:
        if (
            c.get("operator") not in (">=", "<=", ">", "<")
            or not _num(c.get("value"))
            or not c.get("quantity")
            or not c.get("source")
        ):
            f.append(
                finding(
                    "error",
                    "CRITERION",
                    "criterion %s needs quantity, operator, numeric value and source"
                    % c.get("id"),
                    "acceptance_criteria",
                )
            )
    return f


def load_spec(path):
    """Load a study file (YAML or JSON) and return ``(spec, findings, model)``; raises :class:`SpecError` when unreadable."""
    import psr_basis

    try:
        spec = psr_basis.load_structured(path)
    except Exception as exc:  # noqa: BLE001
        raise SpecError("cannot read %s: %s" % (path, exc))
    global SPEC_BASE_DIR
    SPEC_BASE_DIR = os.path.dirname(os.path.abspath(path))
    findings, model = check_spec(spec)
    return spec, findings, model


def spec_hash(spec, n=16):
    """Stable short hash of the specification content, including the content of any E300 fluid file."""
    import json

    digest = hashlib.sha256(
        json.dumps(spec, sort_keys=True, default=str).encode("utf-8")
    )
    for fid in sorted(spec.get("fluids") or {}):
        e300 = spec["fluids"][fid].get("e300_file")
        if e300 and os.path.isfile(resolve_path(str(e300))):
            with open(resolve_path(str(e300)), "rb") as handle:
                digest.update(handle.read())
    return digest.hexdigest()[:n]


def case_for_concept(model, spec, concept_id):
    """Edges of one concept with the concept overrides merged (a new dict per edge; the specification is not mutated)."""
    cdef = model["concepts"][concept_id]
    out = {}
    for eid in cdef["edges"]:
        e = dict(model["edges"][eid])
        for k, v in (cdef["overrides"].get(eid) or {}).items():
            if isinstance(v, dict) and isinstance(e.get(k), dict):
                e[k] = dict(e[k], **v)
            else:
                e[k] = v
        if e["kind"] != "pump":
            e["id_m"] = hydraulic_id_m(e)
            e["od_m"] = e["od_mm"] / 1000.0 if e.get("od_mm") else None
        out[eid] = e
    return out
