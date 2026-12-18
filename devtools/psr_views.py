"""Offline process views from solved stream data and equipment envelopes."""

import json
import math
from html import escape
from pathlib import Path


def geometry(data, register, velocity):
    """Build a metres-based indicative arrangement without inventing missing dimensions."""
    if velocity is not None and not (math.isfinite(velocity) and velocity > 0):
        raise ValueError("Specify a positive screening velocity in m/s")
    units = {}
    unplaced = []
    offset = 0
    case = (data.get("cases") or [{}])[0].get("id", "A")
    for unit in data.get("equipment", []):
        matches = [
            r
            for r in register.get("equipment", []) + register.get("valves", [])
            if r.get("tag") == unit["tag"] or r.get("neqsimName") == unit.get("name", unit["tag"])
        ]
        design = matches[0] if len(matches) == 1 else unit.get("design", {})
        dims = [
            design.get("module" + key + "_m") for key in ("Length", "Width", "Height")
        ]
        if not all(x and math.isfinite(x) and x > 0 for x in dims):
            unplaced.append(unit["tag"])
            continue
        length, width, height = dims
        units[unit["tag"]] = dict(
            x=offset,
            y=0,
            z=0,
            length=length,
            width=width,
            height=height,
            centreElevation=height / 2,
            status=design.get("dataStatus", "unchecked"),
        )
        offset += length + 2
    lines = []
    for stream in data.get("streams", []):
        state = (stream.get("results") or {}).get(case) or {}
        q = state.get("vol_actual_m3_h")
        bore = None
        if q and q > 0 and math.isfinite(q) and velocity:
            bore = math.sqrt(4 * q / (3600 * math.pi * velocity))
        lines.append(
            dict(
                id=stream["id"],
                source=stream.get("source"),
                destination=stream.get("destination"),
                bore_m=bore,
                state=state.get("state"),
                temperature_C=state.get("t_c"),
                pressure_bara=state.get("p_bara"),
                mass_kg_h=state.get("mass_kg_h"),
            )
        )
    return dict(
        case=case,
        units_m=units,
        unplaced=unplaced,
        lines=lines,
        velocity_m_s=velocity,
        basis="Assumed row with 2 m gaps. Module envelopes only. Indicative straight routes and velocity bores.",
    )


def plan_svg(layout):
    """Draw isometric projections with one common length scale for all axes."""
    units = layout["units_m"]
    if not units:
        return ""
    points = []

    def project(x, y, z):
        point = ((x - y) * math.sqrt(3) / 2, (x + y) / 2 - z)
        points.append(point)
        return "%g,%g" % point

    parts = []
    for line in layout["lines"]:
        start, end = (units.get(line[k]) for k in ("source", "destination"))
        if not (start and end and line["bore_m"]):
            continue
        pts = [
            project(u["x"] + u["length"] * f, u["width"] / 2, u["height"] / 2)
            for u, f in [(start, 1), (end, 0)]
        ]
        parts.append(
            '<polyline data-stream="%s" points="%s" stroke="#385979" stroke-width="%g"/>'
            % (escape(str(line["id"])), " ".join(pts), line["bore_m"])
        )
    for tag, u in units.items():
        corners = [
            project(u["x"] + x * u["length"], y * u["width"], z * u["height"])
            for z in (0, 1)
            for x, y in [(0, 0), (1, 0), (1, 1), (0, 1)]
        ]
        for indices, colour in [
            ([1, 2, 6, 5], "#49769a"),
            ([2, 3, 7, 6], "#739eae"),
            ([4, 5, 6, 7], "#cde1eb"),
        ]:
            parts.append(
                '<polygon points="%s" fill="%s" stroke="#21445c" stroke-width=".02"/>'
                % (" ".join(corners[i] for i in indices), colour)
            )
        x, y = points[-4]
        parts.append(
            '<text x="%g" y="%g" font-size=".32">%s</text>'
            % (x, y - 0.2, escape(str(tag)))
        )
    xs, ys = zip(*points)
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="%g %g %g %g">%s</svg>' % (
        min(xs) - 1,
        min(ys) - 1,
        max(xs) - min(xs) + 4,
        max(ys) - min(ys) + 2,
        "".join(parts),
    )


def write_views(data, sheets, directory, register=None, velocity=None):
    """Link a generated PFD to a linked stream table, with no network access."""
    out = Path(directory)
    layout = geometry(data, register or {}, velocity)
    (out / "geometry.json").write_text(
        json.dumps(layout, indent=2, allow_nan=False), encoding="utf-8"
    )
    iso = plan_svg(layout)
    if iso:
        (out / "layout.svg").write_text(iso, encoding="utf-8")
    diagrams = []
    for sheet in sheets:
        svg = Path(sheet["svg"]).read_text(encoding="utf-8")
        diagrams.append(svg[svg.index("<svg ") :])
    rows = []
    for line in layout["lines"]:
        cells = "".join(
            "<td>"
            + escape(
                str(
                    round(x, 4) if isinstance(x, float) else x if x is not None else "—"
                )
            )
            + "</td>"
            for x in (
                line["id"],
                line["state"],
                line["temperature_C"],
                line["pressure_bara"],
                line["mass_kg_h"],
                line["bore_m"],
            )
        )
        rows.append(
            '<tr tabindex="0" data-stream="%s">%s</tr>'
            % (escape(str(line["id"])), cells)
        )
    content = (
        """<!doctype html><meta charset="utf-8"><title>Process review</title>
<style>body{font:15px system-ui;color:#173249;margin:2%}main{display:grid;grid-template-columns:2fr 1fr;gap:1em}
svg{width:100%;height:auto}table{border-collapse:collapse;width:100%;font-variant-numeric:tabular-nums}
td,th{padding:6px;text-align:right;border-bottom:1px solid #ddd}
tr.active{background:#ffe39c}svg .active{filter:drop-shadow(0 0 1px orange)}
aside{overflow:auto;max-height:85vh}th{position:sticky;top:0;background:#e6eff6}
@media(max-width:950px){main{display:block}}</style><h1>Process review</h1>
<label>Stream colour <select><option>Phase or original</option><option>Temperature</option><option>Pressure</option></select></label>
<span id="legend"></span><main><section>"""
        + "".join(diagrams)
        + iso
        + "</section><aside><table><thead><tr><th>ID</th><th>Phase</th><th>°C</th><th>bara</th><th>kg/h</th><th>Bore m</th></tr></thead><tbody>"
        + "".join(rows)
        + "</tbody></table></aside></main>"
    )
    content += (
        "<p>Case "
        + escape(str(layout["case"]))
        + ". "
        + escape(layout["basis"])
        + " Unplaced: "
        + escape(", ".join(layout["unplaced"]))
        + "</p>"
    )
    content += """<script>
const all=[...document.querySelectorAll('[data-stream]')], rows=[...document.querySelectorAll('tbody tr')];
function select(el){for(const x of all)x.classList.toggle('active',x.dataset.stream===el.dataset.stream)}
for(const el of all){el.onmouseenter=el.onfocus=()=>select(el);el.onclick=()=>{select(el);rows.find(r=>r.dataset.stream===el.dataset.stream)?.scrollIntoView({block:'nearest'})}}
const menu=document.querySelector('select');
menu.onchange=()=>{
 const i=menu.selectedIndex, values=new Map(rows.map(r=>[r.dataset.stream,Number(r.cells[i+1].textContent)]));
 const nums=[...values.values()].filter(Number.isFinite), lo=Math.min(...nums),hi=Math.max(...nums);
 document.querySelector('#legend').textContent=i&&nums.length?' Blue '+lo+' to red '+hi+(i===1?' °C':' bara'):'';
 for(const g of document.querySelectorAll('svg [data-stream]')){
  const v=values.get(g.dataset.stream), c='hsl('+(220-220*(v-lo)/(hi-lo||1))+' 75% 42%)';
  for(const e of [g,...g.querySelectorAll('[stroke],[fill]')])for(const a of ['stroke','fill']){
   const old=e.getAttribute(a);if(old&&old!=='none'&&old!=='#fff')e.style[a]=i&&Number.isFinite(v)?c:'';
  }
 }
};
</script>"""
    page = out / "flowsheet.html"
    page.write_text(content, encoding="utf-8")
    return str(page)
