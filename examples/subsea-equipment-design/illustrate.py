"""Draw the subsea development sized by ``design.py`` as a set of 3D illustrations.

The geometry comes from NeqSim: structure dimensions, tree envelope, bores, jumper spans and
diameters, riser and umbilical diameters are read from ``design.json`` and laid out as one
drill centre tied back to an FPSO. Rendering is done by the community skill
``neqsim-subsea-3d-illustration`` (package ``subsea_3d_illustration``), which is NumPy and
Matplotlib only. Run from the repository root::

    python examples/subsea-equipment-design/illustrate.py

The pictures are illustrations with representative equipment shapes, not engineering drawings.
"""

import argparse
import json
import math
import os
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
OUTPUT = REPO / "target" / "subsea-equipment-design"
SKILL_PATH = Path("skills") / "subsea" / "subsea-3d-illustration" / "src"
INSTALL_HINT = (
    "The 3D illustration skill is not installed. Install it from a checkout of "
    "neqsim-community-skills:\n"
    "    pip install -e <neqsim-community-skills>/skills/subsea/subsea-3d-illustration\n"
    "or point NEQSIM_COMMUNITY_SKILLS at that checkout."
)
INCH = 0.0254


def load_skill():
    """Import ``subsea_3d_illustration`` from the environment or a community-skills checkout."""
    try:
        import subsea_3d_illustration

        return subsea_3d_illustration
    except ImportError:
        pass
    candidates = [REPO.parent / "neqsim-community-skills"]
    if os.environ.get("NEQSIM_COMMUNITY_SKILLS"):
        candidates.insert(0, Path(os.environ["NEQSIM_COMMUNITY_SKILLS"]))
    for checkout in candidates:
        if (checkout / SKILL_PATH / "subsea_3d_illustration").is_dir():
            sys.path.insert(0, str(checkout / SKILL_PATH))
            import subsea_3d_illustration

            return subsea_3d_illustration
    raise SystemExit(INSTALL_HINT)


def load_design(path):
    """Read ``design.json``; run the NeqSim design first when it does not exist yet."""
    if not path.exists():
        sys.path.insert(0, str(HERE))
        import design

        design.main()
    return json.loads(path.read_text(encoding="utf-8"))


def build_spec(design):
    """Translate the NeqSim design summary into a scene specification for the skill."""
    basis = design["basis"]
    items = {record["name"]: record for record in design["equipment"]}
    manifold = next(r for r in design["equipment"] if r["type"] == "manifold")
    plet = next(r for r in design["equipment"] if r["type"] == "plet")
    riser = next(r for r in design["equipment"] if r["type"] == "riser")
    umbilical = next(r for r in design["equipment"] if r["type"] == "umbilical")
    export_jumper = items["Export jumper"]
    trees = [r for r in design["equipment"] if r["type"] == "xmas_tree"]
    process = design["process"]

    # Drill centre 4 km from the host; the manifold's export end points at the host.
    centre = (3700.0, 1500.0)
    heading = math.degrees(math.atan2(-centre[1], -centre[0]))
    cos_h, sin_h = math.cos(math.radians(heading)), math.sin(math.radians(heading))

    def place(local_x, local_y):
        """Manifold-frame coordinates to field coordinates."""
        return (
            round(centre[0] + cos_h * local_x - sin_h * local_y, 2),
            round(centre[1] + sin_h * local_x + cos_h * local_y, 2),
        )

    length, width = manifold["length_m"], manifold["width_m"]
    header_od = manifold["production_header_in"] * INCH * 1.075
    equipment = [
        {"name": "FPSO", "type": "fpso", "x": 0.0, "y": 0.0, "heading_deg": 70.0},
        {
            "name": manifold["name"],
            "type": "manifold",
            "x": centre[0],
            "y": centre[1],
            "heading_deg": heading,
            "group": "Drill centre A",
            "length_m": length,
            "width_m": width,
            "height_m": manifold["height_m"],
            "slots": manifold["slots"],
            "header_diameter_m": header_od,
            "foundation": manifold["foundation"],
            "facts": {
                "Type": manifold["manifold_type"].replace("_", " + ").lower(),
                "Well slots": f"{manifold['slots']} ({manifold['active_wells']} producing)",
                "Structure L x W x H": f"{length:g} x {width:g} x {manifold['height_m']:g} m",
                "Dry weight": f"{manifold['dry_weight_t']:.0f} t",
                "Production header": f"{manifold['production_header_in']:g} in, "
                f"{manifold['production_header_wall_mm']} mm wall",
                "Test header": f"{manifold['test_header_in']:g} in, "
                f"{manifold['test_header_wall_mm']} mm wall",
                "Foundation": manifold["foundation"].lower(),
                "Installed cost": f"{manifold['cost']['total_cost_musd']:.1f} MUSD",
            },
        },
    ]

    # Trees stand one jumper span outside their manifold slot, flowline hub facing the manifold.
    lines = []
    slot_x = (-0.27 * length, -0.27 * length, 0.2 * length, 0.2 * length)
    for index, tree in enumerate(trees):
        jumper = items["Jumper " + tree["name"].split(" ", 1)[1]]
        side = 1.0 if index % 2 == 0 else -1.0
        along = -0.5 if index < 2 else 0.5
        reach = jumper["horizontal_span_m"] + 0.66 * tree["footprint_m"]
        local = (slot_x[index] + along * reach, side * (0.37 * width + 0.866 * reach))
        facing = heading + math.degrees(math.atan2(-side * 0.866, -along))
        x, y = place(*local)
        entry = {
            "name": tree["name"],
            "type": "xmas_tree",
            "x": x,
            "y": y,
            "heading_deg": facing,
            "group": "Drill centre A",
            "height_m": tree["height_m"],
            "footprint_m": tree["footprint_m"],
            "tree_type": tree["tree_type"].lower(),
        }
        if index == 0:
            entry["facts"] = {
                "Type": f"{tree['tree_type'].lower()}, {tree['pressure_rating'][2:]} psi",
                "Production bore": f"{tree['bore_in']} in",
                "Bore wall thickness": f"{tree['bore_wall_thickness_mm']} mm",
                "Hydrostatic test": f"{tree['test_pressure_bar']:.0f} bar",
                "Connector capacity": f"{tree['connector_capacity_kN']:.0f} kN",
                "Envelope H x W": f"{tree['height_m']:g} x {tree['footprint_m']:g} m",
                "Dry weight": f"{tree['dry_weight_t']} t",
                "Installed cost": f"{tree['cost']['total_cost_musd']:.1f} MUSD",
            }
        equipment.append(entry)
        lines.append(
            {
                "type": "jumper",
                "name": jumper["name"],
                "from": f"{tree['name']}.flowline",
                "to": f"{manifold['name']}.slot{index + 1}",
                "outer_diameter_m": jumper["outer_diameter_in"] * INCH,
                "rise_m": jumper["vertical_rise_m"],
                "style": "rigid_m",
            }
        )

    plet_x, plet_y = place(0.4 * length + export_jumper["horizontal_span_m"] + 1.6, 0.8)
    uta_x, uta_y = place(0.35 * length, -(0.5 * width + 20.0))
    equipment += [
        {
            "name": plet["name"],
            "type": "plet",
            "x": plet_x,
            "y": plet_y,
            "heading_deg": heading + 180.0,
            "group": "Drill centre A",
            "length_m": plet["length_m"],
            "width_m": plet["width_m"],
            "height_m": plet["height_m"],
            "hubs": plet["hubs"],
            "pipe_diameter_m": plet["bore_in"] * INCH * 1.075,
            "facts": {
                "Structure": plet["structure_type"].replace("_", " ").lower(),
                "Connection": plet["connection_type"].replace("_", " ").lower(),
                "Bore": f"{plet['bore_in']:g} in",
                "Hub wall thickness": f"{plet['hub_wall_thickness_mm']} mm",
                "Structure L x W x H": f"{plet['length_m']:g} x {plet['width_m']:g} x "
                f"{plet['height_m']:g} m",
                "Mudmat area": f"{plet['required_mudmat_area_m2']} m2",
                "Dry weight": f"{plet['dry_weight_t']} t",
                "Installed cost": f"{plet['cost']['total_cost_musd']:.1f} MUSD",
            },
        },
        {
            "name": "UTA",
            "type": "uta",
            "x": uta_x,
            "y": uta_y,
            "heading_deg": heading + 180.0,
            "group": "Drill centre A",
        },
    ]
    lines += [
        {
            "type": "jumper",
            "name": export_jumper["name"],
            "from": f"{manifold['name']}.export",
            "to": f"{plet['name']}.hub",
            "outer_diameter_m": export_jumper["outer_diameter_in"] * INCH,
            "rise_m": export_jumper["vertical_rise_m"],
            "style": "rigid_m",
        },
        {
            "type": "flowline",
            "name": "Production flowline",
            "service": "production",
            "from": plet["name"],
            "to": "FPSO",
            "via": [[2100.0, 1150.0]],
            "outer_diameter_m": plet["bore_in"] * INCH * 1.075,
            "riser": riser["configuration"].lower(),
            "label": f"{plet['bore_in']:g} in production flowline, "
            f"{basis['flowline_length_m'] / 1000.0:.1f} km",
        },
        {
            "type": "umbilical",
            "name": umbilical["name"],
            "from": "UTA",
            "to": "FPSO",
            "via": [[2150.0, 600.0]],
            "outer_diameter_m": umbilical["overall_diameter_mm"] / 1000.0,
        },
    ]

    well_jumper = items["Jumper " + trees[0]["name"].split(" ", 1)[1]]
    configuration = riser["configuration"].lower().replace("_", " ")
    riser_top = process["riser_top"]
    return {
        "title": "Subsea tie-back sized with NeqSim",
        "water_depth_m": basis["water_depth_m"],
        "equipment": equipment,
        "lines": lines,
        "facts": {
            "Water depth": f"{basis['water_depth_m']:g} m",
            "Wells": f"{len(trees)} x {basis['well_rate_kg_h'] / 1000.0:g} t/h",
            "Wellhead": f"{basis['wellhead_pressure_bara']:g} bara, "
            f"{basis['wellhead_temperature_C']:g} C",
            "Design pressure": f"{basis['shut_in_pressure_bara']:g} bara",
            "Flowline pressure drop": f"{process['flowline_pressure_drop_bar']} bar",
            "Riser top": f"{riser_top['pressure_bara']:.0f} bara, "
            f"{riser_top['temperature_C']:.0f} C",
            "Riser": f"{riser['inner_diameter_in']:g} in {configuration}"
            f", {riser['length_m']:g} m",
            "Umbilical": f"{umbilical['overall_diameter_mm']:g} mm OD, "
            f"{umbilical['length_m'] / 1000.0:g} km",
            "Installed cost": f"{design['total_subsea_cost_musd']:.0f} MUSD",
        },
        "group_facts": {
            "Drill centre A": {
                "Well jumpers": f"{well_jumper['outer_diameter_in']} in OD, "
                f"{well_jumper['length_m']:g} m",
                "  required wall": f"{well_jumper['required_wall_thickness_mm']} mm "
                f"(unity check {well_jumper['unity_check']})",
                "Export jumper": f"{export_jumper['outer_diameter_in']} in OD, "
                f"{export_jumper['length_m']:g} m",
                "  required wall ": f"{export_jumper['required_wall_thickness_mm']} mm "
                f"(unity check {export_jumper['unity_check']})",
                "Manifold outlet": f"{process['manifold_outlet']['pressure_bara']:.0f} bara, "
                f"{process['manifold_outlet']['mass_rate_kg_h'] / 1000.0:.0f} t/h",
            }
        },
    }


def main():
    """Build the scene specification and write the illustration set."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--design", type=Path, default=OUTPUT / "design.json")
    parser.add_argument("--out", type=Path, default=OUTPUT / "figures")
    parser.add_argument(
        "--width", type=int, default=1600, help="picture width in pixels"
    )
    parser.add_argument(
        "--pictures-only", action="store_true", help="skip the HTML and glTF models"
    )
    args = parser.parse_args()

    skill = load_skill()
    spec = build_spec(load_design(args.design))
    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / "scene_spec.json").write_text(
        json.dumps(spec, indent=2), encoding="utf-8"
    )
    manifest = skill.illustration_set(
        spec,
        args.out,
        settings=skill.RenderSettings(width=args.width, height=int(args.width * 0.625)),
        interactive=not args.pictures_only,
        model=not args.pictures_only,
        facts_title="NeqSim design data",
    )
    for figure in manifest["figures"]:
        print(f"{figure['quality']['status']:5s} {figure['file']}")
        for message in figure["quality"]["messages"]:
            print(f"      {message}")
    print(f"Overall: {manifest['status']} - written to {args.out}")
    return 0 if manifest["status"] != "FAIL" else 1


if __name__ == "__main__":
    raise SystemExit(main())
