"""Write editable diagrams.net XML from a NeqSim PFD layout spec."""

import argparse
import base64
import json
import re
import zlib
from pathlib import Path
from urllib.parse import quote
from xml.etree import ElementTree as ET

SCALE = 12
INK = "#000000"
LIBRARY = (
    Path(__file__).resolve().parents[4]
    / "neqsim-process"
    / "src"
    / "main"
    / "resources"
    / "neqsim"
    / "process"
    / "processmodel"
    / "diagram"
    / "neqsim-iso10628-pfd-symbols.xml"
)
# Layout node kinds of devtools/pfd_diagram.py mapped to the ISO 10628-style stencil library shared with the Java
# DrawioPfdExporter. A node may name a library symbol directly with "symbol".
KIND_TO_SYMBOL = {
    "vessel": "vessel_horizontal",
    "column": "column_trays",
    "hx": "heater_cooler",
    "pump": "pump",
    "compressor": "compressor",
    "valve": "valve",
    "tank": "tank",
    "junction": "junction",
    "boundary": "terminal",
    "block": "process_block",
}
SHAPES = {
    "vessel": "rounded=1;arcSize=50;",
    "column": "rounded=1;arcSize=35;",
    "tank": "shape=cylinder;",
    "boundary": "rounded=1;dashed=1;",
    "junction": "ellipse;fillColor=#18374b;",
    "note": "text;strokeColor=none;",
}


NON_EQUIPMENT = {"boundary", "junction", "note"}
ILLUSTRATIVE_GEOMETRY = {
    "hx": '<ellipse x="0" y="0" w="100" h="100"/><fillstroke/>'
    '<path><move x="18" y="66"/><line x="34" y="31"/><line x="57" y="66"/>'
    '<line x="78" y="31"/></path><stroke/>',
    "pump": '<ellipse x="0" y="0" w="100" h="100"/><fillstroke/>'
    '<path><move x="28" y="24"/><line x="78" y="50"/><line x="28" y="76"/>'
    "<close/></path><stroke/>",
    "compressor": '<path><move x="0" y="0"/><line x="100" y="23"/>'
    '<line x="100" y="77"/><line x="0" y="100"/><close/></path><fillstroke/>',
    "valve": '<path><move x="0" y="0"/><line x="100" y="100"/>'
    '<line x="100" y="0"/><line x="0" y="100"/><close/></path><fillstroke/>',
}


def load_library(path=LIBRARY):
    """Return {symbol key: stencil XML} from the NeqSim ISO 10628-style library, or {} when it is not available."""
    if not Path(path).exists():
        return {}
    root = ET.parse(path).getroot()
    library = {}
    for shape in root.findall("shape"):
        for el in shape.iter():
            el.tail = None
            if el.text is not None and not el.text.strip():
                el.text = None
        library[shape.get("name")] = ET.tostring(shape, encoding="unicode")
    return library


def library_symbol(node, library):
    """Choose the library symbol of a layout node from its kind, orientation and text."""
    key = node.get("symbol")
    if key:
        if key not in library:
            raise ValueError(f"Unknown library symbol {key} for {node['id']}")
        return key
    kind = node["kind"]
    text = " ".join(t.get("text", "") for t in node.get("texts", [])).lower()
    _x, _y, w, h = node["bbox"]
    if kind == "vessel":
        if "scrubber" in text or "knock" in text:
            return "scrubber"
        if "three" in text or "3-phase" in text:
            return "separator_three_phase"
        return "vessel_vertical" if h > w else "vessel_horizontal"
    if kind == "hx" and (
        "exchanger" in text and "cooler" not in text and "heater" not in text
    ):
        return "heat_exchanger"
    return KIND_TO_SYMBOL.get(kind)


def stencil_style(xml):
    """Encode the draw.io custom shape without dependencies or remote resources."""
    shape = ET.fromstring(xml)
    if shape.tag != "shape" or shape.find("foreground") is None:
        raise ValueError("Expected a draw.io shape stencil with a foreground")
    if any(item.tag in {"image", "include-shape"} for item in shape.iter()):
        raise ValueError("Stencil must be self-contained vector geometry")
    compressor = zlib.compressobj(wbits=-15)
    encoded = quote(xml, safe="~!*'()").encode("ascii")
    blob = base64.b64encode(compressor.compress(encoded) + compressor.flush()).decode(
        "ascii"
    )
    return f"shape=stencil({blob});"


def equipment_symbol(node, require_reviewed_symbols, catalog=None, library=None):
    """Resolve a per-equipment reviewed stencil, the NeqSim ISO-style library symbol, or an illustrative default."""
    kind = node["kind"]
    supplied = node.get("drawio_symbol")
    if isinstance(supplied, str):
        try:
            supplied = (catalog or {})[supplied]
        except KeyError as exc:
            raise ValueError(
                f"Unknown symbol catalogue key {supplied} for {node['id']}"
            ) from exc
        if not isinstance(supplied, dict):
            # Malformed layout input: callers handle one ValueError for all of it.
            raise ValueError(  # noqa: TRY004
                f"Invalid catalogue entry for {node['id']}"
            )
    if kind not in NON_EQUIPMENT and (require_reviewed_symbols or supplied is not None):
        required = ("standard", "edition", "reference", "source", "reviewed_by")
        if not isinstance(supplied, dict):
            raise ValueError(f"Missing reviewed symbol for {node['id']}")
        missing = [
            key
            for key in required
            if not isinstance(supplied.get(key), str) or not supplied[key].strip()
        ]
        if missing:
            raise ValueError(f"Symbol for {node['id']} lacks {', '.join(missing)}")
        native_shape = supplied.get("native_shape")
        stencil = supplied.get("stencil")
        if (native_shape is None) == (stencil is None):
            raise ValueError(
                f"Provide exactly one native_shape or stencil for {node['id']}"
            )
        if native_shape is not None:
            if not isinstance(native_shape, str) or not re.fullmatch(
                r"mxgraph\.pid2?[a-z]*(?:\.[a-zA-Z0-9_(),-]+)+", native_shape
            ):
                raise ValueError(
                    f"Invalid draw.io Process Engineering shape for {node['id']}"
                )
            style = f"shape={native_shape};"
        else:
            if not isinstance(stencil, str) or not stencil.strip():
                raise ValueError(f"Invalid custom stencil for {node['id']}")
            style = stencil_style(stencil)
        reference = " | ".join(supplied[key] for key in required)
        return style, reference
    key = library_symbol(node, library or {}) if library else None
    if key and key in library and kind not in ("note",):
        return stencil_style(library[key]), None
    if kind in SHAPES:
        return SHAPES[kind], None
    if kind in ILLUSTRATIVE_GEOMETRY:
        return (
            stencil_style(
                '<shape w="100" h="100" aspect="variable" strokewidth="inherit">'
                f"<foreground>{ILLUSTRATIVE_GEOMETRY[kind]}</foreground></shape>"
            ),
            None,
        )
    raise ValueError(f"Unmapped draw.io symbol: {kind} for {node['id']}")


def export_drawio(
    spec, destination, *, require_reviewed_symbols=False, color=False, library=None
):
    """Export a reviewed, y-down neqsim.pfd_layout.v1 layout."""
    if (
        spec.get("schema") != "neqsim.pfd_layout.v1"
        or spec.get("y_axis", "down") != "down"
    ):
        raise ValueError("Expected a y-down neqsim.pfd_layout.v1 layout")
    file = ET.Element("mxfile", host="app.diagrams.net")
    page = ET.SubElement(file, "diagram", id="pfd", name="PFD")
    graph = ET.SubElement(page, "mxGraphModel", background="#ffffff")
    root = ET.SubElement(graph, "root")
    ET.SubElement(root, "mxCell", id="0")
    ET.SubElement(root, "mxCell", id="1", parent="0")

    def vertex(identifier, value, bbox, style):
        cell = ET.SubElement(
            root,
            "mxCell",
            id=identifier,
            value=value,
            vertex="1",
            parent="1",
            style=style,
        )
        ET.SubElement(
            cell,
            "mxGeometry",
            {
                **dict(
                    zip(("x", "y", "width", "height"), (str(v * SCALE) for v in bbox))
                ),
                "as": "geometry",
            },
        )
        return cell

    def text(identifier, label):
        if min(label["bbox"][:2]) < 0:
            return
        size = max(9, round(label.get("font_size", 1) * SCALE))
        vertex(
            identifier,
            label["text"],
            label["bbox"],
            f"text;strokeColor=none;fillColor=none;html=0;align=center;fontSize={size};fontColor={INK};",
        )

    def port(point, node, prefix):
        x, y, w, h = node["bbox"]
        if w <= 0 or h <= 0:
            raise ValueError(f"Invalid bounds for {node['id']}")
        return f"{prefix}X={(point[0] - x) / w};{prefix}Y={(point[1] - y) / h};{prefix}Perimeter=0;"

    library = load_library() if library is None else library
    color_lines = color
    nodes = {node["id"]: node for node in spec["nodes"]}
    if len(nodes) != len(spec["nodes"]):
        raise ValueError("Duplicate layout node ID")
    catalog = spec.get("drawio_symbol_catalog", {})
    if not isinstance(catalog, dict):
        raise ValueError(  # noqa: TRY004 - malformed layout input, as above
            "drawio_symbol_catalog must be an object"
        )
    for identifier, node in nodes.items():
        symbol, reference = equipment_symbol(
            node, require_reviewed_symbols, catalog, library
        )
        style = f"strokeColor={INK};fillColor=#ffffff;strokeWidth=1.2;html=0;" + symbol
        cell = vertex("node-" + identifier, "", node["bbox"], style)
        if reference:
            node_id = cell.attrib.pop("id")
            index = list(root).index(cell)
            root.remove(cell)
            wrapper = ET.Element(
                "object", id=node_id, label="", symbolReference=reference
            )
            wrapper.append(cell)
            root.insert(index, wrapper)
        for i, label in enumerate(node.get("texts", [])):
            text(f"node-text-{identifier}-{i}", label)
        if node.get("tag") and not any(
            node["tag"] in label["text"] for label in node.get("texts", [])
        ):
            x, y, w, _h = node["bbox"]
            text(f"tag-{identifier}", {"text": node["tag"], "bbox": [x, y - 2, w, 2]})

    for edge in spec["edges"]:
        source, target = edge["from"], edge["to"]
        points = edge["points"]
        if len(points) < 2:
            raise ValueError(f"Missing route for {edge['id']}")
        color = (edge.get("style", {}).get("color") or INK) if color_lines else INK
        start = "block" if edge.get("arrow_start") else "none"
        end = "block" if edge.get("arrow_end", True) else "none"
        style = f"noEdgeStyle=1;rounded=0;strokeWidth=2;strokeColor={color};startArrow={start};endArrow={end};"
        style += port(points[0], nodes[source], "exit") + port(
            points[-1], nodes[target], "entry"
        )
        if edge.get("style", {}).get("dash"):
            style += "dashed=1;"
        identifier = edge["id"]
        cell = ET.SubElement(
            root,
            "mxCell",
            id="edge-" + identifier,
            edge="1",
            parent="1",
            source="node-" + source,
            target="node-" + target,
            style=style,
        )
        geometry = ET.SubElement(
            cell, "mxGeometry", relative="1", attrib={"as": "geometry"}
        )
        if len(points) > 2:
            waypoints = ET.SubElement(geometry, "Array", {"as": "points"})
            for x, y in points[1:-1]:
                ET.SubElement(waypoints, "mxPoint", x=str(x * SCALE), y=str(y * SCALE))
        if edge.get("label"):
            text("edge-label-" + identifier, edge["label"])

    for i, label in enumerate(spec.get("labels", [])):
        text(f"label-{i}", label)

    y = spec["canvas"]["height"] + 3
    for i, table in enumerate(spec.get("tables", [])):
        columns = table["columns"]
        rows = [columns, *table["rows"]]
        if not columns or any(len(row) != len(columns) for row in rows):
            raise ValueError(f"Invalid table dimensions: {table['title']}")
        widths = [
            max(
                7,
                max(len(str(row[c]) if row[c] is not None else "") for row in rows)
                * 0.62
                + 2,
            )
            for c in range(len(columns))
        ]
        text(
            f"table-title-{i}", {"text": table["title"], "bbox": [2, y, sum(widths), 2]}
        )
        y += 3
        for r, row in enumerate(rows):
            x = 2
            for c, (value, width) in enumerate(zip(row, widths)):
                fill = "#f2f2f2" if r == 0 else "#ffffff"
                vertex(
                    f"table-{i}-{r}-{c}",
                    "" if value is None else str(value),
                    [x, y, width, 2.4],
                    f"strokeColor={INK};fillColor={fill};fontColor={INK};html=0;fontSize=12;",
                )
                x += width
            y += 2.4
        y += 3

    ids = [cell.get("id") for cell in root]
    if len(ids) != len(set(ids)):
        raise ValueError("Duplicate draw.io cell ID")
    ET.indent(file)
    ET.ElementTree(file).write(destination, encoding="utf-8", xml_declaration=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("layout", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument(
        "--require-reviewed-symbols",
        action="store_true",
        help="Require a sourced and reviewed symbol for each equipment node",
    )
    parser.add_argument(
        "--color",
        action="store_true",
        help="Keep the fluid colours of the layout lines (default: black and white)",
    )
    args = parser.parse_args()
    export_drawio(
        json.loads(args.layout.read_text(encoding="utf-8")),
        args.output,
        require_reviewed_symbols=args.require_reviewed_symbols,
        color=args.color,
    )


if __name__ == "__main__":
    main()
