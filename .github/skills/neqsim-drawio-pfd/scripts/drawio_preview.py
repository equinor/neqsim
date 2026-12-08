"""Render a draw.io file (or the NeqSim ISO stencil library) to SVG/PNG for visual review without draw.io.

The preview is an approximation for agents and reviewers: it draws the stencil geometry exactly, places labels from
the cell styles and routes edges orthogonally through their exit/entry ports and waypoints. draw.io's own router may
choose slightly different elbows, so always confirm the final drawing in draw.io when it is available.

Usage::

    python drawio_preview.py case.drawio out_dir            # one SVG (and PNG if rsvg-convert/cairosvg exist) per page
    python drawio_preview.py --library symbols.xml out_dir  # symbol catalogue sheet for symbol review
"""

import argparse
import base64
import html
import math
import re
import shutil
import subprocess
import sys
import textwrap
import zlib
from pathlib import Path
from urllib.parse import unquote
from xml.etree import ElementTree as ET

INK = "#000000"


# --------------------------------------------------------------------------------------------- stencils
def decode_stencil(blob):
    """Decode a draw.io ``shape=stencil(...)`` payload into XML text."""
    raw = zlib.decompress(base64.b64decode(blob), -15).decode("utf-8")
    return unquote(raw)


def _svg_arc(x0, y0, rx, ry, rot, large, sweep, x, y):
    return f"A {rx} {ry} {rot} {int(large)} {int(sweep)} {x} {y}"


def stencil_svg(
    shape, x, y, w, h, stroke=INK, fill="#ffffff", stroke_width=1.5, dashed_cell=False
):
    """Return SVG elements drawing a draw.io <shape> element into the box (x, y, w, h)."""
    sw_, sh_ = float(shape.get("w", 100)), float(shape.get("h", 100))
    sx, sy = w / sw_, h / sh_
    if shape.get("aspect") == "fixed":
        sx = sy = min(sx, sy)

    def px(v):
        return x + float(v) * sx

    def py(v):
        return y + float(v) * sy

    out, current = [], []
    state = {
        "dashed": dashed_cell,
        "fill": fill,
        "stroke": stroke,
        "fontsize": 12,
        "sw": stroke_width,
    }

    def paint(do_fill, do_stroke):
        if not current:
            return
        d = " ".join(current)
        attrs = [f'd="{d}"', f'fill="{state["fill"] if do_fill else "none"}"']
        if do_stroke:
            attrs.append(
                f'stroke="{state["stroke"]}" stroke-width="{state["sw"]}" stroke-linejoin="round"'
            )
            if state["dashed"]:
                attrs.append('stroke-dasharray="4 3"')
        else:
            attrs.append('stroke="none"')
        out.append(f"<path {' '.join(attrs)}/>")
        current.clear()

    def walk(node):
        for el in node:
            tag = el.tag
            if tag == "path":
                for seg in el:
                    a = seg.attrib
                    if seg.tag == "move":
                        current.append(f"M {px(a['x'])} {py(a['y'])}")
                    elif seg.tag == "line":
                        current.append(f"L {px(a['x'])} {py(a['y'])}")
                    elif seg.tag == "quad":
                        current.append(
                            f"Q {px(a['x1'])} {py(a['y1'])} {px(a['x2'])} {py(a['y2'])}"
                        )
                    elif seg.tag == "curve":
                        current.append(
                            f"C {px(a['x1'])} {py(a['y1'])} {px(a['x2'])} {py(a['y2'])} "
                            f"{px(a['x3'])} {py(a['y3'])}"
                        )
                    elif seg.tag == "arc":
                        current.append(
                            _svg_arc(
                                None,
                                None,
                                float(a["rx"]) * sx,
                                float(a["ry"]) * sy,
                                a.get("x-axis-rotation", 0),
                                a.get("large-arc-flag", "0") == "1",
                                a.get("sweep-flag", "0") == "1",
                                px(a["x"]),
                                py(a["y"]),
                            )
                        )
                    elif seg.tag == "close":
                        current.append("Z")
            elif tag in ("rect", "roundrect"):
                a = el.attrib
                x0, y0, x1, y1 = (
                    px(a["x"]),
                    py(a["y"]),
                    px(float(a["x"]) + float(a["w"])),
                    py(float(a["y"]) + float(a["h"])),
                )
                current.append(f"M {x0} {y0} L {x1} {y0} L {x1} {y1} L {x0} {y1} Z")
            elif tag == "ellipse":
                a = el.attrib
                cx = px(float(a["x"]) + float(a["w"]) / 2)
                cy = py(float(a["y"]) + float(a["h"]) / 2)
                rx, ry = float(a["w"]) * sx / 2, float(a["h"]) * sy / 2
                current.append(
                    f"M {cx - rx} {cy} A {rx} {ry} 0 1 0 {cx + rx} {cy} A {rx} {ry} 0 1 0 {cx - rx} {cy} Z"
                )
            elif tag == "fillstroke":
                paint(True, True)
            elif tag == "stroke":
                paint(False, True)
            elif tag == "fill":
                paint(True, False)
            elif tag == "dashed":
                state["dashed"] = el.get("dashed") == "1"
            elif tag == "fillcolor":
                state["fill"] = el.get("color", fill)
            elif tag == "strokecolor":
                state["stroke"] = el.get("color", stroke)
            elif tag == "fontsize":
                state["fontsize"] = float(el.get("size", 12))
            elif tag == "text":
                a = el.attrib
                fs = state["fontsize"] * min(sx, sy)
                out.append(
                    f'<text x="{px(a["x"])}" y="{py(a["y"])}" font-size="{fs:.1f}" font-family="Arial" '
                    f'text-anchor="middle" dominant-baseline="central" fill="{stroke}">'
                    f'{html.escape(a.get("str", ""))}</text>'
                )

    bg, fg = shape.find("background"), shape.find("foreground")
    if bg is not None:
        walk(bg)
    if fg is not None:
        walk(fg)
    paint(True, True) if current else None
    return out


# --------------------------------------------------------------------------------------------- styles and text
def parse_style(style):
    result = {}
    for part in (style or "").split(";"):
        if not part:
            continue
        if "=" in part:
            key, value = part.split("=", 1)
            result[key] = value
        else:
            result[part] = "1"
    return result


def label_lines(value):
    text = re.sub(r"<br\s*/?>", "\n", value or "", flags=re.I)
    text = re.sub(r"<[^>]+>", "", text)
    return [html.unescape(line) for line in text.split("\n")]


def text_svg(lines, x, y, w, h, style, default_size=11):
    size = float(style.get("fontSize", default_size))
    color = style.get("fontColor", INK)
    if style.get("fontColor") in (None, "none"):
        color = INK
    align = style.get("align", "center")
    valign = style.get("verticalAlign", "middle")
    lpos = style.get("labelPosition", "center")
    vpos = style.get("verticalLabelPosition", "middle")
    if lpos == "left":
        x -= w
    elif lpos == "right":
        x += w
    if vpos == "top":
        y -= h
    elif vpos == "bottom":
        y += h
    line_h = size * 1.2
    if style.get("whiteSpace") == "wrap":
        # draw.io wraps the text to the cell width; approximate it with the average character width of Arial
        chars = max(1, int((w - 8) / (size * 0.5)))
        wrapped = []
        for line in lines:
            wrapped.extend(textwrap.wrap(line, chars) or [""])
        lines = wrapped
    total = line_h * len(lines)
    if valign == "top":
        y0 = y + 2
    elif valign == "bottom":
        y0 = y + h - total - 2
    else:
        y0 = y + (h - total) / 2
    if align == "left":
        tx, anchor = x + 3, "start"
    elif align == "right":
        tx, anchor = x + w - 3, "end"
    else:
        tx, anchor = x + w / 2, "middle"
    weight = "bold" if style.get("fontStyle") in ("1", "3") else "normal"
    out = []
    for i, line in enumerate(lines):
        if not line:
            continue
        out.append(
            f'<text x="{tx:.1f}" y="{y0 + line_h * (i + 0.8):.1f}" font-size="{size}" font-family="Arial" '
            f'font-weight="{weight}" text-anchor="{anchor}" fill="{color}">{html.escape(line)}</text>'
        )
    return out


# --------------------------------------------------------------------------------------------- pages
def _port(cell_geom, style, prefix):
    x, y, w, h = cell_geom
    fx = float(style.get(prefix + "X", 0.5))
    fy = float(style.get(prefix + "Y", 0.5))
    return x + fx * w, y + fy * h, fx, fy


def _side(fx, fy):
    """Outward direction of a port from its relative position."""
    if fx <= 0.001:
        return (-1, 0)
    if fx >= 0.999:
        return (1, 0)
    if fy <= 0.001:
        return (0, -1)
    if fy >= 0.999:
        return (0, 1)
    dist = {(-1, 0): fx, (1, 0): 1 - fx, (0, -1): fy, (0, 1): 1 - fy}
    return min(dist, key=dist.get)


def _orthogonal(start, start_dir, end, end_dir, waypoints, jetty=20):
    """Approximate draw.io orthogonal routing: leave and enter each port along its direction."""
    a = (start[0] + start_dir[0] * jetty, start[1] + start_dir[1] * jetty)
    b = (end[0] + end_dir[0] * jetty, end[1] + end_dir[1] * jetty)
    if waypoints:
        pts = [start, a] + list(waypoints) + [b, end]
        route = [pts[0]]
        horizontal = start_dir[1] == 0
        for nxt in pts[1:]:
            cur = route[-1]
            if abs(cur[0] - nxt[0]) > 0.5 and abs(cur[1] - nxt[1]) > 0.5:
                route.append((nxt[0], cur[1]) if horizontal else (cur[0], nxt[1]))
            route.append(nxt)
            horizontal = abs(route[-1][1] - route[-2][1]) > 0.5
        return route
    route = [start]
    sh, eh = start_dir[1] == 0, end_dir[1] == 0
    if sh and eh:
        if start_dir[0] > 0 and end_dir[0] < 0 and start[0] < end[0]:
            mid = (start[0] + end[0]) / 2
            route += [(mid, start[1]), (mid, end[1])]
        else:
            route += [a, (a[0], b[1]) if abs(a[1] - b[1]) > 0.5 else a, b]
    elif not sh and not eh:
        if (
            start_dir[1] < 0
            and end_dir[1] > 0
            and start[1] > end[1]
            or start_dir[1] > 0
            and end_dir[1] < 0
            and start[1] < end[1]
        ):
            mid = (start[1] + end[1]) / 2
            route += [(start[0], mid), (end[0], mid)]
        else:
            route += [a, (b[0], a[1]), b]
    elif not sh and eh:
        corner = (start[0], end[1])
        if (end[0] - start[0]) * end_dir[0] < 0 and (end[1] - start[1]) * start_dir[
            1
        ] > 0:
            route += [corner]
        else:
            route += [a, (b[0], a[1]), b]
    else:
        corner = (end[0], start[1])
        if (end[0] - start[0]) * start_dir[0] > 0 and (start[1] - end[1]) * end_dir[
            1
        ] > 0:
            route += [corner]
        else:
            route += [a, (a[0], b[1]), b]
    route.append(end)
    clean = [route[0]]
    for p in route[1:]:
        if math.dist(p, clean[-1]) > 0.5:
            clean.append(p)
    return clean


def _point_along(route, t):
    lengths = [math.dist(route[i], route[i + 1]) for i in range(len(route) - 1)]
    total = sum(lengths) or 1.0
    target = max(0.0, min(1.0, t)) * total
    for (a, b), seg in zip(zip(route, route[1:]), lengths):
        if target <= seg and seg > 0:
            f = target / seg
            return a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f
        target -= seg
    return route[-1]


def render_page(diagram):
    model = diagram.find("mxGraphModel")
    if model is None:
        payload = (diagram.text or "").strip()
        model = ET.fromstring(
            unquote(zlib.decompress(base64.b64decode(payload), -15).decode("utf-8"))
        )
    width = float(model.get("pageWidth", 1654))
    height = float(model.get("pageHeight", 1169))
    cells = {}
    root_el = model.find("root")
    for el in (root_el if root_el is not None else model.iter("mxCell")):
        if el.tag == "mxCell":
            cells[el.get("id")] = el
        elif el.tag in ("object", "UserObject"):
            # draw.io stores cells with custom data as <object id=.. label=..><mxCell .../></object>
            inner = el.find("mxCell")
            if inner is not None:
                inner.set("id", el.get("id"))
                inner.set("value", el.get("label", ""))
                cells[el.get("id")] = inner
    geoms = {}
    for cid, cell in cells.items():
        g = cell.find("mxGeometry")
        if cell.get("vertex") == "1" and g is not None and g.get("relative") != "1":
            geoms[cid] = (
                float(g.get("x", 0)),
                float(g.get("y", 0)),
                float(g.get("width", 0)),
                float(g.get("height", 0)),
            )
    body = [f'<rect x="0" y="0" width="{width}" height="{height}" fill="#ffffff"/>']
    labels = []
    for cid, cell in cells.items():
        if cell.get("vertex") != "1" or cid not in geoms:
            continue
        style = parse_style(cell.get("style"))
        x, y, w, h = geoms[cid]
        stroke = style.get("strokeColor", INK)
        fill = style.get("fillColor", "#ffffff")
        sw = float(style.get("strokeWidth", 1))
        shape = style.get("shape", "")
        if shape.startswith("stencil("):
            xml = decode_stencil(shape[len("stencil(") : -1])
            body.extend(
                stencil_svg(
                    ET.fromstring(xml),
                    x,
                    y,
                    w,
                    h,
                    stroke if stroke != "none" else INK,
                    fill if fill != "none" else "none",
                    sw,
                    style.get("dashed") == "1",
                )
            )
        elif "text" not in style and stroke != "none":
            dash = ' stroke-dasharray="6 4"' if style.get("dashed") == "1" else ""
            body.append(
                f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{fill if fill != "none" else "none"}" '
                f'stroke="{stroke}" stroke-width="{sw}"{dash}/>'
            )
        elif fill not in ("none", None) and "text" not in style:
            body.append(
                f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{fill}"/>'
            )
        value = cell.get("value")
        if value:
            labels.extend(text_svg(label_lines(value), x, y, w, h, style))
    for cid, cell in cells.items():
        if cell.get("edge") != "1":
            continue
        style = parse_style(cell.get("style"))
        src, tgt = cell.get("source"), cell.get("target")
        if src not in geoms or tgt not in geoms:
            continue
        sx_, sy_, fx, fy = _port(geoms[src], style, "exit")
        tx_, ty_, gx, gy = _port(geoms[tgt], style, "entry")
        g = cell.find("mxGeometry")
        arr = g.find("Array") if g is not None else None
        way = (
            []
            if arr is None
            else [
                (float(p.get("x", 0)), float(p.get("y", 0)))
                for p in arr.findall("mxPoint")
            ]
        )
        route = _orthogonal((sx_, sy_), _side(fx, fy), (tx_, ty_), _side(gx, gy), way)
        color = style.get("strokeColor", INK)
        sw = float(style.get("strokeWidth", 1.5))
        dash = ' stroke-dasharray="8 5"' if style.get("dashed") == "1" else ""
        d = "M " + " L ".join(f"{px:.1f} {py:.1f}" for px, py in route)
        body.append(
            f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{sw}"{dash}/>'
        )
        if style.get("endArrow", "classic") != "none":
            (ax, ay), (bx, by) = route[-2], route[-1]
            ang = math.atan2(by - ay, bx - ax)
            size = 9
            p1 = (bx - size * math.cos(ang - 0.35), by - size * math.sin(ang - 0.35))
            p2 = (bx - size * math.cos(ang + 0.35), by - size * math.sin(ang + 0.35))
            body.append(
                f'<path d="M {bx:.1f} {by:.1f} L {p1[0]:.1f} {p1[1]:.1f} L {p2[0]:.1f} {p2[1]:.1f} Z" '
                f'fill="{color}" stroke="none"/>'
            )
        for child in cells.values():
            if child.get("parent") != cid or child.get("vertex") != "1":
                continue
            cg = child.find("mxGeometry")
            cstyle = parse_style(child.get("style"))
            t = (float(cg.get("x", 0)) + 1) / 2
            cx, cy = _point_along(route, t)
            off = cg.find("mxPoint")
            if off is not None:
                cx += float(off.get("x", 0))
                cy += float(off.get("y", 0))
            # draw.io: a relative child of an edge has its top-left corner at the edge point plus the offset
            w, h = float(cg.get("width", 30)), float(cg.get("height", 16))
            if off is None:
                cx, cy = cx - w / 2, cy - h / 2
            shape = cstyle.get("shape", "")
            fill = cstyle.get("fillColor", "none")
            if not shape and fill not in ("none", None):
                rx = 8 if cstyle.get("rounded") == "1" else 0
                body.append(
                    f'<rect x="{cx:.1f}" y="{cy:.1f}" width="{w}" height="{h}" rx="{rx}" fill="{fill}" '
                    f'stroke="{cstyle.get("strokeColor", INK)}" stroke-width="1"/>'
                )
            if shape.startswith("stencil("):
                xml = decode_stencil(shape[len("stencil(") : -1])
                body.extend(
                    stencil_svg(ET.fromstring(xml), cx, cy, w, h, INK, "#ffffff", 1)
                )
            labels.extend(
                text_svg(label_lines(child.get("value")), cx, cy, w, h, cstyle, 9)
            )
    return width, height, body + labels


def write_svg(path, width, height, elements):
    path.write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}">\n' + "\n".join(elements) + "\n</svg>\n",
        encoding="utf-8",
    )


def to_png(svg_path):
    png = svg_path.with_suffix(".png")
    if shutil.which("rsvg-convert"):
        subprocess.run(["rsvg-convert", "-o", str(png), str(svg_path)], check=True)
        return png
    try:
        import cairosvg  # noqa: PLC0415

        cairosvg.svg2png(url=str(svg_path), write_to=str(png))
        return png
    except ImportError:
        pass
    try:
        import pymupdf  # noqa: PLC0415
    except ImportError:
        try:
            import fitz as pymupdf  # noqa: PLC0415
        except ImportError:
            return None
    with pymupdf.open(str(svg_path)) as doc:
        doc[0].get_pixmap(dpi=110).save(str(png))
    return png


def render_library(library, out_dir):
    root = ET.parse(library).getroot()
    shapes = root.findall("shape")
    cols, cell_w, cell_h = 6, 230, 250
    rows = math.ceil(len(shapes) / cols)
    width, height = cols * cell_w, rows * cell_h + 40
    els = [
        f'<rect width="{width}" height="{height}" fill="#ffffff"/>',
        f'<text x="10" y="26" font-size="16" font-family="Arial" font-weight="bold">{html.escape(root.get("name", ""))} '
        f"- {len(shapes)} symbols (schematic, close to ISO 10628-2; conformity to be confirmed by project review)</text>",
    ]
    for i, shape in enumerate(shapes):
        c, r = i % cols, i // cols
        sw_, sh_ = float(shape.get("w")), float(shape.get("h"))
        scale = min(150 / sw_, 170 / sh_, 1.6)
        w, h = sw_ * scale, sh_ * scale
        x0 = c * cell_w + (cell_w - w) / 2
        y0 = 40 + r * cell_h + 10 + (190 - h) / 2
        els.append(
            f'<rect x="{c * cell_w + 4}" y="{40 + r * cell_h + 4}" width="{cell_w - 8}" height="{cell_h - 8}" '
            f'fill="none" stroke="#cccccc"/>'
        )
        els.extend(stencil_svg(shape, x0, y0, w, h, INK, "#ffffff", 1.5))
        for con in shape.iter("constraint"):
            cx, cy = x0 + float(con.get("x")) * w, y0 + float(con.get("y")) * h
            els.append(
                f'<circle cx="{cx}" cy="{cy}" r="3" fill="none" stroke="#d00000"/>'
            )
        els.append(
            f'<text x="{c * cell_w + cell_w / 2}" y="{40 + r * cell_h + cell_h - 18}" font-size="13" '
            f'font-family="Arial" text-anchor="middle">{html.escape(shape.get("name"))}</text>'
        )
    out = Path(out_dir) / "symbol_library.svg"
    write_svg(out, width, height, els)
    return [out]


def render_file(drawio, out_dir):
    root = ET.parse(drawio).getroot()
    written = []
    for i, diagram in enumerate(root.findall("diagram"), start=1):
        width, height, els = render_page(diagram)
        name = re.sub(r"[^A-Za-z0-9_-]+", "_", diagram.get("name", f"page{i}"))[:60]
        out = Path(out_dir) / f"{Path(drawio).stem}_p{i:02d}_{name}.svg"
        write_svg(out, width, height, els)
        written.append(out)
    return written


def main(argv=None):
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument(
        "source", type=Path, help=".drawio file, or stencil library with --library"
    )
    parser.add_argument("out_dir", type=Path)
    parser.add_argument(
        "--library", action="store_true", help="render a stencil library catalogue"
    )
    parser.add_argument("--no-png", action="store_true")
    args = parser.parse_args(argv)
    args.out_dir.mkdir(parents=True, exist_ok=True)
    files = (
        render_library(args.source, args.out_dir)
        if args.library
        else render_file(args.source, args.out_dir)
    )
    for svg in files:
        png = None if args.no_png else to_png(svg)
        try:
            print(svg if png is None else png)
        except BrokenPipeError:
            break
    return 0


if __name__ == "__main__":
    sys.exit(main())
