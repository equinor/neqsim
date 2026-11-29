"""Write editable diagrams.net XML from a NeqSim PFD layout spec."""
import argparse
import json
from pathlib import Path
from xml.etree import ElementTree as ET


SCALE = 12
INK = "#18374b"
SHAPES = {
    "vessel": "rounded=1;arcSize=50;",
    "column": "rounded=1;arcSize=35;",
    "tank": "shape=cylinder;",
    "hx": "ellipse;",
    "pump": "ellipse;",
    "compressor": "shape=trapezoid;direction=west;",
    "valve": "shape=mxgraph.pid.valves.gate_valve;",
    "boundary": "rounded=1;dashed=1;",
    "junction": "ellipse;fillColor=#18374b;",
    "note": "text;strokeColor=none;",
}


def export_drawio(spec, destination):
    """Export a reviewed, y-down neqsim.pfd_layout.v1 layout."""
    if spec.get("schema") != "neqsim.pfd_layout.v1" or spec.get("y_axis", "down") != "down":
        raise ValueError("Expected a y-down neqsim.pfd_layout.v1 layout")
    file = ET.Element("mxfile", host="app.diagrams.net")
    page = ET.SubElement(file, "diagram", id="pfd", name="PFD")
    graph = ET.SubElement(page, "mxGraphModel", background="#ffffff")
    root = ET.SubElement(graph, "root")
    ET.SubElement(root, "mxCell", id="0")
    ET.SubElement(root, "mxCell", id="1", parent="0")

    def vertex(identifier, value, bbox, style):
        cell = ET.SubElement(root, "mxCell", id=identifier, value=value, vertex="1", parent="1", style=style)
        ET.SubElement(cell, "mxGeometry", {
            **dict(zip(("x", "y", "width", "height"), (str(v * SCALE) for v in bbox))),
            "as": "geometry",
        })
        return cell

    def text(identifier, label):
        if min(label["bbox"][:2]) < 0:
            return
        size = max(9, round(label.get("font_size", 1) * SCALE))
        vertex(identifier, label["text"], label["bbox"],
               f"text;strokeColor=none;fillColor=none;html=0;align=center;fontSize={size};fontColor={INK};")

    def port(point, node, prefix):
        x, y, w, h = node["bbox"]
        if w <= 0 or h <= 0:
            raise ValueError(f"Invalid bounds for {node['id']}")
        return f"{prefix}X={(point[0] - x) / w};{prefix}Y={(point[1] - y) / h};{prefix}Perimeter=0;"

    nodes = {node["id"]: node for node in spec["nodes"]}
    if len(nodes) != len(spec["nodes"]):
        raise ValueError("Duplicate layout node ID")
    for identifier, node in nodes.items():
        kind = node["kind"]
        if kind not in SHAPES:
            raise ValueError(f"Unmapped draw.io symbol: {kind} for {identifier}")
        style = f"strokeColor={INK};fillColor=#ffffff;strokeWidth=2;html=0;" + SHAPES[kind]
        vertex("node-" + identifier, "", node["bbox"], style)
        for i, label in enumerate(node.get("texts", [])):
            text(f"node-text-{identifier}-{i}", label)
        if node.get("tag") and not any(node["tag"] in label["text"] for label in node.get("texts", [])):
            x, y, w, h = node["bbox"]
            text(f"tag-{identifier}", {"text": node["tag"], "bbox": [x, y - 2, w, 2]})

    for edge in spec["edges"]:
        source, target = edge["from"], edge["to"]
        points = edge["points"]
        if len(points) < 2:
            raise ValueError(f"Missing route for {edge['id']}")
        color = edge.get("style", {}).get("color") or INK
        start = "block" if edge.get("arrow_start") else "none"
        end = "block" if edge.get("arrow_end", True) else "none"
        style = f"noEdgeStyle=1;rounded=0;strokeWidth=2;strokeColor={color};startArrow={start};endArrow={end};"
        style += port(points[0], nodes[source], "exit") + port(points[-1], nodes[target], "entry")
        if edge.get("style", {}).get("dash"):
            style += "dashed=1;"
        identifier = edge["id"]
        cell = ET.SubElement(root, "mxCell", id="edge-" + identifier, edge="1", parent="1",
                             source="node-" + source, target="node-" + target, style=style)
        geometry = ET.SubElement(cell, "mxGeometry", relative="1", attrib={"as": "geometry"})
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
        widths = [max(7, max(len(str(row[c]) if row[c] is not None else "") for row in rows) * 0.62 + 2) for c in range(len(columns))]
        text(f"table-title-{i}", {"text": table["title"], "bbox": [2, y, sum(widths), 2]})
        y += 3
        for r, row in enumerate(rows):
            x = 2
            for c, (value, width) in enumerate(zip(row, widths)):
                fill = "#e9f1f5" if r == 0 else "#ffffff"
                vertex(f"table-{i}-{r}-{c}", "" if value is None else str(value), [x, y, width, 2.4],
                       f"strokeColor=#cfdae1;fillColor={fill};fontColor={INK};html=0;fontSize=12;")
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
    args = parser.parse_args()
    export_drawio(json.loads(args.layout.read_text(encoding="utf-8")), args.output)


if __name__ == "__main__":
    main()
