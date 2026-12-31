"""Equipment class to PFD symbol, shared by the process-report drawings and the draw.io exporter.

The Java class ``DrawioSymbolClassifier`` decides which symbol every NeqSim equipment class gets. Its rules are
stored in ``psr_templates/equipment_symbols.json``, and the Java test ``DrawioSymbolMapExportTest`` fails when that
file and the Java rules differ. A new equipment class therefore needs one new Java rule, and both drawings follow it.

How a symbol is found:

1. Look up the exact class name in the shared map, then each superclass. The first hit is the closest relative, so an
   ``Expander`` is an expander although it extends ``Compressor``.
2. Translate the draw.io symbol to a symbol that ``psr_diagrams`` can draw (:data:`DRAWIO_TO_REPORT`).
3. Only a class without a rule gets its symbol from the coarse equipment category.

The *category* of a unit selects the calculations (energy balance, result tables). The *symbol* is only the drawing.
They are separate because, for example, a safety valve is balanced as a valve but must not look like a plain valve.

New symbols are described as data in :data:`SHAPES`. Coordinates are fractions of half the symbol width and half its
height, with the origin in the centre and y pointing down, so a symbol scales without extra code.
"""

import json
import math
import os
from collections import namedtuple
from functools import lru_cache

SYMBOL_MAP_FILE = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "psr_templates", "equipment_symbols.json"
)

GENERIC = "generic"
PACKAGE = "package"

# draw.io symbol -> symbol of the report drawings. ``None``: the equipment category decides (mixer or splitter, heater
# or cooler), because the draw.io symbol does not tell the two apart.
DRAWIO_TO_REPORT = {
    "vessel_horizontal": "sep2",
    "separator_three_phase": "sep3",
    "scrubber": "scrubber",
    "vessel_vertical": "vessel_vertical",
    "vessel_conical": "vessel_conical",
    "hydrocyclone": "hydrocyclone",
    "flotation_unit": "sep2",
    "filter": "filter",
    "membrane": "membrane",
    "adsorber_bed": "adsorber",
    "column_trays": "column",
    "column_extraction": "column",
    "column_packed": "column_packed",
    "heat_exchanger": "exchanger",
    "multistream_hx": "exchanger",
    "boiler_hrsg": "exchanger",
    "heater_cooler": None,
    "air_cooler": "cooler",
    "fired_heater": "fired_heater",
    "furnace": "fired_heater",
    "reboiler": "reboiler",
    "pump": "pump",
    "pump_positive_displacement": "pump",
    "compressor": "compressor",
    "expander": "expander",
    "turbo_expander_compressor": "turbo_expander",
    "gas_turbine": "gas_turbine",
    "steam_turbine": "steam_turbine",
    "ejector": "ejector",
    "motor": "motor",
    "generator": "generator",
    "electrolyzer": "electrolyzer",
    "valve": "valve",
    "control_valve": "control_valve",
    "actuated_valve": "shutdown_valve",
    "check_valve": "check_valve",
    "safety_valve": "safety_valve",
    "rupture_disk": "rupture_disk",
    "orifice": "orifice",
    "injection_point": "injection_point",
    "junction": None,
    "manifold": "manifold",
    "subsea_manifold": "manifold",
    "reactor_fixed_bed": "reactor",
    "reactor_tubular": "reactor",
    "reactor_stirred": "stirred_reactor",
    "flare": "flare",
    "tank": "tank",
    "tank_cryogenic": "tank",
    "pipeline": "pipe",
    "riser": "pipe",
    "well": "well",
    "reservoir": "reservoir",
    # Packages: a labelled box is the right drawing, so it is not reported as a missing symbol.
    "package_unit": PACKAGE,
    "subsea_package": PACKAGE,
    "subsea_separator": PACKAGE,
}

# draw.io symbols that the report drawings do not have. They are drawn as the generic box, and the check
# EQ-GENERIC-SYMBOL reports them. This is the written list of allowed boxes for equipment that is not a package.
BOXED_SYMBOLS = frozenset(
    {
        "process_block",
        "battery",
        "centrifuge",
        "dryer",
        "evaporator",
        "gearbox",
        "inverter",
        "solar_panel",
        "transformer",
        "wind_turbine",
    }
)

# Classes with a symbol of their own that is more specific than the draw.io symbol.
CLASS_SYMBOLS = {"SimpleAmineRegenerator": "regenerator"}

# Classes whose name or superclass would give the wrong calculation category in ``psr_extract``.
CLASS_CATEGORIES = {
    # extends Compressor
    "Expander": "expander",
    # extends Expander, but both machines are in one unit and it reports results like a compressor
    "TurboExpanderCompressor": "compressor",
    # "Tank" in the name of the class or of its superclass, but a reactor is not an adiabatic vessel
    "StirredTankReactor": "reactor",
    "Fermenter": "reactor",
    "FermentationReactor": "reactor",
    "AnaerobicDigester": "reactor",
    "EnzymeTreatment": "reactor",
    "SimpleAmineRegenerator": "column",
    # both extend SimpleTray, which extends Mixer
    "Reboiler": "heater",
    "Condenser": "cooler",
    "ReBoiler": "heater",
    # calculation blocks without streams
    "Setter": "logic",
    "SpreadsheetBlock": "logic",
}

Rule = namedtuple("Rule", "class_name role symbol description")


@lru_cache(maxsize=None)
def symbol_rules():
    """Rules of the shared map as ``{class name: Rule}``."""
    with open(SYMBOL_MAP_FILE, encoding="utf-8") as handle:
        classes = json.load(handle)["classes"]
    return {
        name: Rule(name, rule["role"], rule.get("symbol"), rule["description"])
        for name, rule in classes.items()
    }


def find_rule(chain):
    """Rule of the first class in ``chain`` (concrete class first, then superclasses), or None."""
    rules = symbol_rules()
    return next((rules[name] for name in chain if name in rules), None)


def class_category(chain):
    """Corrected category of the closest class in ``chain``, or None when the keywords are right.

    The search stops at the first class that has a drawing rule. A subclass with a rule of its own is thus never
    given the correction of its superclass.
    """
    rules = symbol_rules()
    for name in chain:
        if name in CLASS_CATEGORIES:
            return CLASS_CATEGORIES[name]
        if name in rules:
            return None
    return None


def find_symbol(chain, category):
    """Symbol for a unit.

    Args:
        chain: class names, the concrete class first and then its superclasses.
        category: equipment category from ``psr_extract.classify``.

    Returns:
        A symbol of the report drawings. Categories have the same names as their symbols, except ``separator``
        (``sep2``) and ``other`` (``generic``).
    """
    by_category = {"separator": "sep2", "other": GENERIC}.get(category, category)
    for name in chain:
        if name in CLASS_SYMBOLS:
            return CLASS_SYMBOLS[name]
        if name in symbol_rules():
            break
    rule = find_rule(chain)
    if rule is None or rule.symbol is None or rule.symbol in BOXED_SYMBOLS:
        return by_category
    if rule.symbol == "heater_cooler" and category not in ("heater", "cooler"):
        return "cooler" if "condenser" in rule.description.lower() else "heater"
    # A draw.io symbol without a translation is a gap in this file. It gives the reported generic box, not an error.
    symbol = DRAWIO_TO_REPORT.get(rule.symbol, GENERIC)
    return by_category if symbol is None else symbol


def equipment_type(chain):
    """Equipment type in words, such as ``safety valve``; None for a class without a rule."""
    rule = find_rule(chain)
    if rule is None:
        return None
    text = rule.description
    # Keep abbreviations such as ESD, PSA and LNG in capitals.
    return text if text[1:2].isupper() else text[:1].lower() + text[1:]


def is_generic(unit):
    """True when the equipment record ``unit`` is drawn as the generic box.

    Data files from before the ``symbol`` field have only the class name and the category.
    """
    symbol = unit.get("symbol") or find_symbol(
        [unit.get("java_class") or ""], unit.get("category") or "other"
    )
    return symbol == GENERIC


# ---------------------------------------------------------------------------
# shapes
# ---------------------------------------------------------------------------
# width, height: size in mm at scale 1
# outline: "rect", "circle", "capv", "caph" or "ellipse"; tells where a stream line meets the symbol
# grows: the height follows the number of ports
# parts: drawing elements, in drawing order
# legend: text in the legend
# port_width: width at which stream lines meet the symbol, as a fraction of the width
# side: room in mm for parts that are drawn to the right of the outline
Shape = namedtuple("Shape", "width height outline grows parts legend port_width side")


def _shape(width, height, outline, parts, legend, grows=True, port_width=1.0, side=0.0):
    return Shape(width, height, outline, grows, parts, legend, port_width, side)


def _bow_tie(top=-0.4, bottom=0.4):
    return ("poly", [(-1, top), (1, bottom), (1, top), (-1, bottom)])


def _cross(top, bottom, half=1.0):
    """Packing or adsorbent: a bed between two lines with a cross."""
    return [
        ("line", [(-half, top), (half, top)]),
        ("line", [(-half, bottom), (half, bottom)]),
        ("line", [(-half, top), (half, bottom)]),
        ("line", [(half, top), (-half, bottom)]),
    ]


_COIL = [(-0.6, 0), (-0.38, -0.4), (-0.13, 0.4), (0.13, -0.4), (0.38, 0.4), (0.6, 0)]
_ELLIPSE = [
    (math.cos(math.pi * i / 24.0), math.sin(math.pi * i / 24.0)) for i in range(48)
]
_CONE = [(-1, -1), (1, -1), (1, 0.45), (0.18, 1), (-0.18, 1), (-1, 0.45)]
_TRAYS = [
    ("line", [(-1, y), (0.3, y)] if i % 2 == 0 else [(-0.3, y), (1, y)])
    for i, y in enumerate((-0.6, -0.3, 0.0, 0.3, 0.6))
]

SHAPES = {
    "vessel_vertical": _shape(12, 28, "capv", [("outline",)], "Vertical vessel"),
    "vessel_conical": _shape(
        14, 22, "rect", [("poly", _CONE)], "Vessel with conical bottom"
    ),
    "hydrocyclone": _shape(
        9,
        24,
        "rect",
        [("poly", _CONE), ("line", [(-0.3, -1), (-0.3, -0.5)]), ("line", [(0.3, -1), (0.3, -0.5)])],
        "Hydrocyclone",
    ),
    "filter": _shape(
        14, 12, "rect", [("outline",), ("dashed", [(0, -1), (0, 1)])], "Filter"
    ),
    "membrane": _shape(
        18, 10, "rect", [("outline",), ("dashed", [(-1, 1), (1, -1)])], "Membrane module"
    ),
    "adsorber": _shape(
        12, 28, "capv", [("outline",)] + _cross(-0.4, 0.4), "Fixed-bed adsorber"
    ),
    "column_packed": _shape(
        12,
        36,
        "rect",
        [("outline",)] + _cross(-0.7, -0.1) + _cross(0.1, 0.7),
        "Column with packing",
    ),
    # Tray column with its overhead condenser (above) and reboiler (below), each with the line out and the return.
    "regenerator": _shape(
        12,
        36,
        "rect",
        [("outline",)]
        + _TRAYS
        + [
            ("line", [(1, -0.86), (1.75, -0.86), (1.75, -0.7)]),
            ("line", [(1.75, -0.5), (1.75, -0.42), (1, -0.42)]),
            ("disc", (1.75, -0.58), 0.45),
            ("coil", (1.75, -0.58), 0.45),
            ("line", [(1, 0.86), (1.75, 0.86), (1.75, 0.7)]),
            ("line", [(1.75, 0.5), (1.75, 0.42), (1, 0.42)]),
            ("disc", (1.75, 0.58), 0.45),
            ("coil", (1.75, 0.58), 0.45),
        ],
        "Regenerator (tray column with overhead condenser and reboiler)",
        side=7.5,
    ),
    "reboiler": _shape(22, 10, "caph", [("outline",), ("line", _COIL)], "Kettle reboiler"),
    "fired_heater": _shape(
        16,
        18,
        "rect",
        [
            ("poly", [(-1, 1), (-1, -0.45), (-0.35, -0.75), (-0.35, -1), (0.35, -1), (0.35, -0.75), (1, -0.45), (1, 1)]),
            ("line", _COIL),
        ],
        "Fired heater / furnace",
    ),
    "stirred_reactor": _shape(
        14,
        18,
        "rect",
        [("outline",), ("line", [(0, -1), (0, 0.5)]), ("line", [(-0.5, 0.35), (-0.5, 0.65), (0.5, 0.35), (0.5, 0.65), (-0.5, 0.35)])],
        "Stirred reactor",
    ),
    "steam_turbine": _shape(
        14, 14, "rect", [("poly", [(-1, -0.5), (1, -1), (1, 1), (-1, 0.5)])], "Steam turbine", grows=False
    ),
    "turbo_expander": _shape(
        22,
        14,
        "rect",
        [
            ("line", [(-0.2, 0), (0.2, 0)]),
            ("poly", [(-1, -0.5), (-0.2, -1), (-0.2, 1), (-1, 0.5)]),
            ("poly", [(0.2, -1), (1, -0.5), (1, 0.5), (0.2, 1)]),
        ],
        "Turbo-expander with compressor on one shaft",
    ),
    "motor": _shape(10, 10, "circle", [("outline",), ("text", "M")], "Electric motor", grows=False),
    "generator": _shape(10, 10, "circle", [("outline",), ("text", "G")], "Generator", grows=False),
    "electrolyzer": _shape(
        16,
        12,
        "rect",
        [
            ("outline",),
            ("line", [(0, -1), (0, 1)]),
            ("line", [(-0.7, 0), (-0.3, 0)]),
            ("line", [(0.3, 0), (0.7, 0)]),
            ("line", [(0.5, -0.27), (0.5, 0.27)]),
        ],
        "Electrochemical cell",
    ),
    "control_valve": _shape(
        10,
        15,
        "rect",
        [
            ("line", [(0, 0), (0, -0.65)]),
            ("poly", [(-0.5, -0.65), (-0.42, -0.85), (-0.2, -1), (0.2, -1), (0.42, -0.85), (0.5, -0.65)]),
            _bow_tie(),
        ],
        "Control valve",
    ),
    "shutdown_valve": _shape(
        10,
        15,
        "rect",
        [
            ("line", [(0, 0), (0, -0.6)]),
            ("poly", [(-0.4, -1), (0.4, -1), (0.4, -0.55), (-0.4, -0.55)]),
            _bow_tie(),
        ],
        "Actuated on/off valve (ESD, PSD, HIPPS, blowdown)",
    ),
    "safety_valve": _shape(
        10,
        15,
        "rect",
        [
            ("line", [(0, 0), (0, -0.4), (-0.3, -0.48), (0.3, -0.62), (-0.3, -0.76), (0.3, -0.9), (0, -1)]),
            _bow_tie(),
        ],
        "Safety valve",
    ),
    "check_valve": _shape(
        10,
        7,
        "rect",
        [("line", [(-1, 1), (-1, -1), (1, 1), (1, -1)]), ("dot", (-1, -1), 0.16)],
        "Check valve",
    ),
    "rupture_disk": _shape(
        7,
        9,
        "rect",
        [("outline",), ("line", [(-0.3, -1), (0.15, -0.6), (0.3, 0), (0.15, 0.6), (-0.3, 1)])],
        "Rupture disc",
    ),
    "orifice": _shape(
        8,
        9,
        "rect",
        [
            ("line", [(-1, 0), (1, 0)]),
            ("line", [(-0.15, -1), (-0.15, -0.25)]),
            ("line", [(-0.15, 0.25), (-0.15, 1)]),
            ("line", [(0.15, -1), (0.15, -0.25)]),
            ("line", [(0.15, 0.25), (0.15, 1)]),
        ],
        "Restriction orifice / pressure drop",
        grows=False,
    ),
    "injection_point": _shape(
        8,
        9,
        "rect",
        [("line", [(-1, 0), (1, 0)]), ("line", [(0, -1), (0, -0.4)]), ("solid", [(0, 0), (-0.25, -0.45), (0.25, -0.45)])],
        "Chemical injection",
        grows=False,
    ),
    "manifold": _shape(5, 14, "rect", [("outline",)], "Manifold"),
    "flare": _shape(
        10,
        26,
        "rect",
        [
            ("poly", [(-0.25, -0.35), (0.25, -0.35), (0.25, 1), (-0.25, 1)]),
            ("poly", [(0, -1), (0.45, -0.6), (0.25, -0.35), (-0.25, -0.35), (-0.45, -0.6)]),
        ],
        "Flare",
        port_width=0.25,
    ),
    "tank": _shape(
        18,
        14,
        "rect",
        [("poly", [(-1, 1), (-1, -0.65), (0, -1), (1, -0.65), (1, 1)]), ("line", [(-1, -0.65), (1, -0.65)])],
        "Tank",
    ),
    "well": _shape(
        10,
        10,
        "circle",
        [("outline",), ("line", [(-1, 0), (1, 0)]), ("line", [(0, -1), (0, 1)])],
        "Well / subsea tree",
        grows=False,
    ),
    "reservoir": _shape(
        26, 12, "ellipse", [("poly", _ELLIPSE), ("dashed", [(-0.87, 0.5), (0.87, 0.5)])], "Reservoir"
    ),
    PACKAGE: _shape(
        18,
        12,
        "rect",
        [("outline",), ("dashed", [(-0.88, -0.8), (0.88, -0.8), (0.88, 0.8), (-0.88, 0.8), (-0.88, -0.8)])],
        "Package or system (labelled box)",
    ),
}
