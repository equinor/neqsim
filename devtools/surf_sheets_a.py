"""Layout, network, process and profile sheets of the SURF drawing package (A3 landscape)."""

import math
from collections import deque
from xml.sax.saxutils import quoteattr

import fa_draw
import surf_design
import surf_draw as D
from fa_draw import GREY, INK, RED
from psr_diagrams import kit as K

AREA = (14.0, 26.0, 406.0, 218.0)


def _design_case(ds):
    return next(c["id"] for c in ds["cases"] if c["role"] == "design")


def _clip_segment(p, q, rect):
    """Liang-Barsky clip of segment p-q to ``rect`` (x0, y0, x1, y1); returns the clipped segment or None."""
    x0, y0, x1, y1 = rect
    dx, dy = q[0] - p[0], q[1] - p[1]
    t0, t1 = 0.0, 1.0
    for pp, qq in (
        (-dx, p[0] - x0),
        (dx, x1 - p[0]),
        (-dy, p[1] - y0),
        (dy, y1 - p[1]),
    ):
        if pp == 0:
            if qq < 0:
                return None
            continue
        r = qq / pp
        if pp < 0:
            if r > t1:
                return None
            t0 = max(t0, r)
        else:
            if r < t0:
                return None
            t1 = min(t1, r)
    return (p[0] + t0 * dx, p[1] + t0 * dy), (p[0] + t1 * dx, p[1] + t1 * dy)


def _plan_lines(sh, ds, pm, rect, label_lines):
    """Draw every concept line inside ``rect`` (clipped); label the long ones near the middle of their visible part."""
    ref = ds["reference_concept"]
    lines, geom = D.concept_edges(ds, ref), ds["geometry"][ref]
    for eid, r in lines.items():
        pts = [pm.pt(p[0], p[1]) for p in geom[eid]["points"]]
        segs = []
        for a, b in zip(pts[:-1], pts[1:]):
            c = _clip_segment(a, b, rect)
            if c:
                segs.append(c)
        for a, b in segs:
            D.polyline(
                sh,
                [a, b],
                D.COLORS[r["service"]],
                0.7 if r["kind"] in ("trunkline", "flowline", "riser") else 0.5,
                None if r["service"] == "production" else "dash",
            )
        if segs and label_lines(r):
            a, b = max(
                segs, key=lambda s: math.hypot(s[1][0] - s[0][0], s[1][1] - s[0][1])
            )
            if math.hypot(b[0] - a[0], b[1] - a[1]) > 25.0:
                sh.text(
                    (a[0] + b[0]) / 2.0,
                    (a[1] + b[1]) / 2.0
                    + (-7.4 if r["service"] == "production" else 10.0),
                    (
                        "%s  %.0f x %.1f mm  L %.2f km"
                        % (
                            r["tag"],
                            r["od_mm"] or 0.0,
                            r["wall_mm"] or 0.0,
                            r["installed_length_m"] / 1000.0,
                        )
                        if r["wall_mm"]
                        else "%s  ID %.0f mm  L %.2f km"
                        % (r["tag"], r["id_mm"], r["installed_length_m"] / 1000.0)
                    ),
                    2.5,
                    "middle",
                    fill=D.COLORS[r["service"]],
                    bold=True,
                )


def _kp_marks(sh, ds, pm):
    """KP ticks (km from the host inlet) along the riser and trunk of the production path."""
    ref = ds["reference_concept"]
    lines, geom = D.concept_edges(ds, ref), ds["geometry"][ref]
    riser = next(
        (
            r
            for r in lines.values()
            if r["kind"] == "riser" and r["service"] == "production"
        ),
        None,
    )
    # KP is measured back from the host. Only mark the continuous pair
    # whose specified direction and chainage match that convention.
    if not riser or D.concept_nodes(ds, ref)[riser["to"]]["kind"] != "host":
        return False
    trunk = next(
        (
            r
            for r in lines.values()
            if r["kind"] == "trunkline"
            and r["service"] == "production"
            and r["to"] == riser["from"]
        ),
        None,
    )
    if not trunk:
        return False
    g = geom[trunk["id"]]
    ch = g["chainage_m"]
    scale = trunk["installed_length_m"] / ch[-1]
    for km in range(
        2,
        int((riser["installed_length_m"] + trunk["installed_length_m"]) // 1000) + 1,
        2,
    ):
        dd = trunk["installed_length_m"] - (km * 1000.0 - riser["installed_length_m"])
        if dd < 0 or dd > trunk["installed_length_m"]:
            continue
        for i in range(len(ch) - 1):
            if ch[i] * scale <= dd <= ch[i + 1] * scale:
                t = (dd - ch[i] * scale) / max((ch[i + 1] - ch[i]) * scale, 1e-9)
                p0, p1 = g["points"][i], g["points"][i + 1]
                x, y = pm.pt(p0[0] + t * (p1[0] - p0[0]), p0[1] + t * (p1[1] - p0[1]))
                sh.add(K.line(x, y - 1.6, x, y + 1.6, sw=0.4))
                D.place_clear(sh, x, y - 3.6, "KP %d" % km, 2.3, "middle", tries=0, skip=True, fill=GREY)
                break
    return True


def field_plan(sh, ds, rs, ctx):
    """DWG-01: overall field layout plan of the reference concept (overall strip and template-area detail; lines to scale, symbols exaggerated)."""
    ref = ds["reference_concept"]
    nodes, lines, geom = (
        D.concept_nodes(ds, ref),
        D.concept_edges(ds, ref),
        ds["geometry"][ref],
    )
    allp = [(n["x_m"], n["y_m"]) for n in nodes.values()] + [
        (p[0], p[1]) for g in geom.values() for p in g["points"]
    ]
    rect_a = (22.0, 52.0, 400.0, 104.0)
    pm_a = D.PlanMap(D.bbox_of(allp, 150.0), rect_a)
    tpl = [(n["x_m"], n["y_m"]) for n in nodes.values() if n.get("structure")]
    wells = [
        (n["x_m"], n["y_m"]) for n in nodes.values() if n["kind"].endswith("_well")
    ]
    # A concept may combine template wells and outlying satellites. Both
    # must fit the same detail map, even when a template is present.
    bb = D.bbox_of(tpl + wells or allp, 260.0)
    rect_b = (22.0, 132.0, 400.0, 206.0)
    pm_b = D.PlanMap(bb, rect_b)
    den_a, den_b = (
        int(round(pm_a.scale_denominator, -2)),
        int(round(pm_b.scale_denominator, -2)),
    )
    sh.scale_text = (
        "overall 1:%s, detail 1:%s (equal x and y); symbols not to scale"
        % (format(den_a, ",d").replace(",", " "), format(den_b, ",d").replace(",", " "))
    )
    sh.tb["scale"] = sh.scale_text
    sh.text(
        22.0,
        31.0,
        "Reference concept %s (%s). Coordinates: local synthetic grid (m); vertical datum mean sea level."
        % (ref, ds["concepts"][ref]["label"]),
        2.8,
        bold=True,
    )
    sh.text(
        22.0,
        40.0,
        "OVERALL PLAN 1:%s" % format(den_a, ",d").replace(",", " "),
        2.8,
        bold=True,
    )
    sh.text(
        22.0,
        120.0,
        "%s DETAIL 1:%s"
        % ("TEMPLATE AREA" if tpl else "FIELD", format(den_b, ",d").replace(",", " ")),
        2.8,
        bold=True,
    )
    for eid, r in lines.items():
        sh.items.append(
            {
                "type": "line",
                "id": eid,
                "tag": r["tag"],
                "service": r["service"],
                "length_m": r["installed_length_m"],
            }
        )
    # Draw behind the physical routes and node symbols. A shallow offset in
    # sheet coordinates separates the functional links from nearby flowlines.
    umb = ds["umbilical"]["spec"]
    termination_nodes = sorted({t["node"] for t in umb.get("terminations", [])})
    host = next(n for n in nodes.values() if n["kind"] == "host")
    hx, hy = pm_a.pt(host["x_m"], host["y_m"])
    for node_id in termination_nodes:
        n = nodes[node_id]
        px, py = pm_a.pt(n["x_m"], n["y_m"])
        mid = ((hx + px) / 2.0, (hy + py) / 2.0 + 12.0)
        D.polyline(
            sh, [(hx, hy), mid, (px, py)], D.COLORS["umbilical"], 0.5, "dot"
        )
    _plan_lines(
        sh,
        ds,
        pm_a,
        (rect_a[0] - 2, rect_a[1] - 12, rect_a[2] + 2, rect_a[3] + 14),
        lambda r: (
            r["kind"] == "trunkline"
            or (
                r["service"] == "injection"
                and r["kind"] == "flowline"
                and r["installed_length_m"] > 8000
            )
        ),
    )
    _plan_lines(
        sh,
        ds,
        pm_b,
        (rect_b[0], rect_b[1], rect_b[2], rect_b[3]),
        lambda r: r["kind"] in ("flowline", "trunkline"),
    )
    for n in nodes.values():
        if n["kind"] in ("plem", "plet", "host", "injection_source"):
            x, y = pm_a.pt(n["x_m"], n["y_m"])
            D.symbol(sh, "host" if n["kind"] == "host" else n["kind"], x, y, 3.0)
            dy = {"host": -9.0, "plem": -5.4, "injection_source": 9.0, "plet": 12.6}[
                n["kind"]
            ]
            D.place_clear(
                sh,
                x + (-5.0 if n["kind"] in ("host", "injection_source") else 4.0),
                y + dy,
                "%s (%s)" % (n["tag"], n["id"]),
                2.5,
                "start",
                step=(0.0, -3.4 if dy < 0 else 3.4),
                bold=True,
            )
            sh.items.append(
                {"type": "asset", "id": n["id"], "kind": n["kind"], "tag": n["tag"]}
            )
    single_well_structures = {}
    for structure_index, st in enumerate(ds["structures"]):
        members = [n["id"] for n in nodes.values() if n.get("structure") == st["id"]]
        x, y = pm_a.pt(st["x_m"], st["y_m"])
        # At export-line scale several single-well structures can occupy less than
        # one template symbol. Put their IDs beside the wells on the detail map.
        single = len(members) == 1 and nodes[members[0]]["kind"].endswith("_well")
        if single:
            single_well_structures[members[0]] = st["id"]
            sh.add(K.rect(x - 0.5, y - 0.5, 1.0, 1.0, fill=INK, sw=0.2))
            sh.raw_box((x - 0.5, y - 0.5, x + 0.5, y + 0.5), "template")
        else:
            sh.add(K.rect(x - 4.0, y - 3.0, 8.0, 6.0, fill="#f4f4f4", sw=0.5))
            sh.text(x, y - 6.0, st["id"], 2.6, "middle", bold=True)
            sh.raw_box((x - 4.0, y - 3.0, x + 4.0, y + 3.0), "template")
        sh.items.append(
            {"type": "asset", "id": st["id"], "kind": "template", "members": members}
        )
        a = pm_b.pt(st["x_m"] - st["length_m"] / 2.0, st["y_m"] + st["width_m"] / 2.0)
        b = pm_b.pt(st["x_m"] + st["length_m"] / 2.0, st["y_m"] - st["width_m"] / 2.0)
        sh.add(K.rect(a[0], a[1], b[0] - a[0], b[1] - a[1], fill="#f4f4f4", sw=0.5))
        if single:
            continue
        sh.text(
            (a[0] + b[0]) / 2.0,
            a[1] - 2.2,
            "%s %s (see %s)" % (
                st["id"], st["name"], D.arrangement_code(structure_index)
            ),
            2.6,
            "middle",
            bold=True,
        )
        sh.text(
            (a[0] + b[0]) / 2.0,
            b[1] + 4.6,
            ", ".join(sorted(members)),
            2.3,
            "middle",
            fill=GREY,
        )
        for n in nodes.values():
            if n.get("structure") == st["id"] and n["kind"] in (
                "manifold",
                "injection_manifold",
            ):
                px, py = pm_b.pt(n["x_m"], n["y_m"])
                D.symbol(sh, n["kind"], px, py, 1.4)
    # Template wells are identified in the footprint caption. For a satellite,
    # put its ID on the side away from its jumper, directly on the detail map.
    neighbours = {}
    for line in lines.values():
        a, b = line["from"], line["to"]
        neighbours.setdefault(a, nodes[b])
        neighbours.setdefault(b, nodes[a])
    for n in nodes.values():
        if n["kind"].endswith("_well"):
            x, y = pm_b.pt(n["x_m"], n["y_m"])
            color = D.COLORS[n["service"]]
            sh.add(K.circle(x, y, 0.9, fill=color, sw=0.2))
            sh.raw_box((x - 0.9, y - 0.9, x + 0.9, y + 0.9), "well", aid=n["id"])
            if not n.get("structure") or n["id"] in single_well_structures:
                label = n["id"]
                if label in single_well_structures:
                    label = "%s / %s" % (label, single_well_structures[label])
                other = neighbours.get(n["id"], n)
                right = n["x_m"] >= other["x_m"]
                if n["x_m"] == other["x_m"]:
                    # A vertical jumper leaves both sides free. Point away from
                    # the closest well in another column, regardless of node order.
                    adjacent = min(
                        (pt for pt in wells if pt[0] != n["x_m"]),
                        key=lambda pt: math.hypot(pt[0] - n["x_m"], pt[1] - n["y_m"]),
                        default=None,
                    )
                    if adjacent is not None:
                        right = n["x_m"] > adjacent[0]
                width = 4.0 + K.text_w(label, 2.5, True)
                if x + width > rect_b[2] or x - width < rect_b[0]:
                    right = x - width < rect_b[0]
                dx = 4.0 if right else -4.0
                above = n["y_m"] >= other["y_m"]
                if y - 7.0 < rect_b[1] or y + 7.0 > rect_b[3]:
                    above = y + 7.0 > rect_b[3]
                dy = -4.0 if above else 4.0
                sh.add(K.line(x, y, x + dx, y + dy, stroke=color, sw=0.3))
                sh.text(
                    x + dx,
                    y + dy + (2.5 if dy > 0 else -0.6),
                    label,
                    2.5,
                    "start" if right else "end",
                    bold=True,
                    fill=color,
                )
        if n["kind"] not in ("plem", "plet", "host", "injection_source"):
            sh.items.append(
                {"type": "asset", "id": n["id"], "kind": n["kind"], "tag": n["tag"]}
            )
    if single_well_structures:
        sh.text(210.0, 120.0, "Single-well labels show well ID / structure ID", 2.5, "middle")
    has_kp = _kp_marks(sh, ds, pm_a)
    D.north_arrow(sh, 396.0, 188.0)
    D.scale_bar(sh, 30.0, 112.0, pm_a, 2000.0)
    D.scale_bar(sh, 330.0, 214.0, pm_b, 500.0)
    if has_kp:
        sh.text(
            240.0,
            112.0,
            "KP = kilometres of production route from the host inlet (riser then trunk)",
            2.4,
            fill=GREY,
        )
    sh.legend.append(("line", D.COLORS["production"], "solid", "production line"))
    if any(line["service"] == "injection" for line in lines.values()):
        sh.legend.append(("line", D.COLORS["injection"], "dash", "injection line"))
    if termination_nodes:
        sh.legend.append(
            ("line", D.COLORS["umbilical"], "dot", "umbilical (functional reach)")
        )
    if ds["structures"]:
        sh.legend.append(
            ("marker", "square", False, "template footprint (to scale in the detail)")
        )
    sh.legend.append(
        ("marker", "diamond", False, "PLEM / PLET / host symbols (exaggerated)")
    )
    if termination_nodes:
        umbilical_note = (
            "Dotted umbilical links show host-to-termination connectivity only. "
            "Route and branch topology are unspecified; see DWG-10."
        )
    elif umb:
        umbilical_note = "No umbilical termination locations specified; see DWG-10."
    else:
        umbilical_note = "No umbilical specified; chemical distribution not assessed."
    sh.notes += [
        "Plan view of the reference concept from the canonical dataset; line coordinates are the specification route points (synthetic, not surveyed).",
        umbilical_note,
        "Symbols are exaggerated for legibility; positions are accurate only for line geometry and template footprints at the stated scales.",
    ]


def _levels(edges_dir, nodes):
    """Layer the forward graph, keeping ring closures for drawing only."""
    outgoing = {n: [] for n in nodes}
    for a, b in edges_dir:
        outgoing[a].append(b)
    active, visited, ordered = set(), set(), []

    def visit(node):
        visited.add(node)
        active.add(node)
        for target in outgoing[node]:
            # Requiring a ring closure to advance a layer would keep
            # increasing ranks and compress the entire ring against the host.
            if target in active:
                continue
            if target not in visited:
                visit(target)
            ordered.append((node, target))
        active.remove(node)

    # Visit the supply side of a ring before considering internal junctions.
    targets = {b for _, b in edges_dir}
    for node in sorted(nodes, key=lambda n: n in targets):
        if node not in visited:
            visit(node)
    levels = dict.fromkeys(nodes, 0)
    for a, b in reversed(ordered):
        levels[b] = max(levels[b], levels[a] + 1)
    return levels


def graph_layout(ds, concept, domain, x_rng, y_rng):
    """Left-to-right layered layout of one service graph; returns ``{node: (x, y)}``, the edge rows (pumps included) and the nodes."""
    nodes = {
        k: n for k, n in D.concept_nodes(ds, concept).items() if n["service"] == domain
    }
    lines = D.service_edges(ds, concept, domain)
    edges = [(r["from"], r["to"]) for r in lines]
    start_kind, end_kind = (
        ("production_well", "host")
        if domain == "production"
        else ("injection_source", "injection_well")
    )
    starts = {n for n, r in nodes.items() if r["kind"] == start_kind}
    ends = {n for n, r in nodes.items() if r["kind"] == end_kind}
    if (
        set(nodes) - {b for _, b in edges} != starts
        or set(nodes) - {a for a, _ in edges} != ends
    ):
        # Signed edges can face either way. For layout only, rank nodes
        # towards the host or away from the source using undirected hops.
        # Keep the original lines, arrows and sign convention in draw_graph.
        adjacent = {n: [] for n in nodes}
        for a, b in edges:
            adjacent[a].append(b)
            adjacent[b].append(a)
        queue = deque(ends if domain == "production" else starts)
        distance = dict.fromkeys(queue, 0)
        while queue:
            node = queue.popleft()
            for neighbour in adjacent[node]:
                if neighbour not in distance:
                    distance[neighbour] = distance[node] + 1
                    queue.append(neighbour)
        sign = -1 if domain == "production" else 1
        edges = [
            (b, a) if sign * (distance[b] - distance[a]) < 0 else (a, b)
            for a, b in edges
        ]
    lvl = _levels(edges, nodes)
    top = max(lvl.values()) or 1
    ys = {}
    order = sorted(nodes, key=lambda n: (lvl[n], nodes[n].get("structure") or "", n))
    by_level = {}
    for n in order:
        by_level.setdefault(lvl[n], []).append(n)
    for lv, ns_ in by_level.items():
        # Keep branches in the order of their upstream nodes, rather than
        # allowing a junction's spelling to send it across the whole graph.
        def upstream_y(node):
            parents = [ys[a] for a, b in edges if b == node and lvl[a] < lv]
            return sum(parents) / len(parents) if parents else 0.0

        ns_.sort(key=upstream_y)
        for i, n in enumerate(ns_):
            ys[n] = y_rng[0] + (y_rng[1] - y_rng[0]) * ((i + 0.5) / len(ns_))
    pos = {n: (x_rng[0] + (x_rng[1] - x_rng[0]) * lvl[n] / top, ys[n]) for n in nodes}
    return pos, lines, nodes


def _bypass_lane(pos, start, end, y_rng, occupied, overlay):
    """Choose the nearest clear horizontal lane across intermediate columns."""
    x1, y1 = start
    x2, y2 = end
    # Reserve the entire label stack, including the pressure below each node.
    blocked = [
        (y - (12 if overlay else 9), y + (18 if overlay else 15))
        for x, y in pos.values()
        if x1 < x < x2
    ]
    # At disjoint label centres only the line itself needs to clear the text.
    for left, right, y in occupied:
        if left < x2 and x1 < right:
            adjacent = abs((left + right - x1 - x2) / 2) > 32
            blocked.append((y - 8, y + 5) if adjacent else (y - 11, y + 11))
    candidates = range(int(y_rng[0]) - 9, int(y_rng[1]) + 9)
    clear = [y for y in candidates if all(y <= lo or y >= hi for lo, hi in blocked)]
    # A saturated band still goes through normal sheet QA, never hide a line.
    return min(clear or candidates, key=lambda y: (abs(y - y1), abs(y - y2)))


def _branch_ports(lines, pos, endpoint):
    """Assign distinct schematic ports ordered by the adjacent node position."""
    other = "to" if endpoint == "from" else "from"
    by_node = {}
    for line in lines:
        if pos[line["from"]][0] < pos[line["to"]][0]:
            group = by_node.setdefault(line[endpoint], {})
            group.setdefault(line[other], line)
    offsets = {}
    for group in by_node.values():
        ordered = sorted(group.values(), key=lambda line: (pos[line[other]][1], line["id"]))
        if len(ordered) > 1:
            pitch = 3.6 / (len(ordered) - 1)
            offsets.update((line["id"], index * pitch - 1.8) for index, line in enumerate(ordered))
    return offsets


def draw_graph(sh, ds, rs, ctx, domain, y_rng, overlay, case=None, x_rng=(30.0, 385.0)):
    """Draw one service graph with tags, sizes, flow arrows and (optionally) the design-case operating overlay."""
    ref = ds["reference_concept"]
    pos, lines, nodes = graph_layout(ds, ref, domain, x_rng, y_rng)
    case = case or _design_case(ds)
    rec_key = "production" if domain == "production" else "injection"
    res = ds["results"][ref][case][rec_key]
    out_count = {}
    for r in lines:
        out_count[r["from"]] = out_count.get(r["from"], 0) + 1
    drawn = {}
    occupied = []
    start_ports = _branch_ports(lines, pos, "from")
    end_ports = _branch_ports(lines, pos, "to")
    bypass_entries = []

    def skips_column(line):
        left, right = pos[line["from"]][0], pos[line["to"]][0]
        return any(left < x < right for x, _ in pos.values())

    # Reserve the short runs first; long connections can move between lanes.
    for edge_index, r in enumerate(sorted(lines, key=skips_column), 1):
        pair = (r["from"], r["to"])
        parallel = drawn.get(pair, 0)
        drawn[pair] = parallel + 1
        (x1, y1), (x2, y2) = pos[r["from"]], pos[r["to"]]
        start_offset = start_ports.get(r["id"], 0.0)
        end_offset = end_ports.get(r["id"], 0.0)
        y1 += start_offset
        y2 += end_offset
        color = D.COLORS[domain]
        branch = abs(y1 - y2) > 0.1
        xm = None
        if branch:
            side = -1 if y1 < y2 else 1
            xm = (
                x1 + 16.0 + side * start_offset
                if out_count[r["from"]] > 1
                else x2 - 14.0 + side * end_offset
            )
        if x2 < x1:
            # Route the closing leg below the nodes, with its own label
            # and arrow, instead of covering the forward legs of the ring.
            lane_y = y_rng[1] + (10.0 if overlay else 6.0)
            pts = [
                (x1 - 3.0, y1 + 2.0),
                (x1 - 10.0, y1 + 6.0),
                (x1 - 10.0, lane_y),
                (x2 + 10.0, lane_y),
                (x2 + 10.0, y2 + 6.0),
                (x2 + 3.0, y2 + 2.0),
            ]
        elif skips_column(r):
            lane_y = _bypass_lane(pos, (x1, y1), (x2, y2), y_rng, occupied, overlay)
            inset = 11.0 + parallel * 4.0
            # Approach from the bypass side instead of merging into a
            # neighbouring line's arrow at a shared destination.
            side = -1 if lane_y < y2 else 1
            end_bend = x2 - inset + side * end_offset
            # Stagger overlapping vertical entries while keeping the bend
            # before the first column the path bypasses.
            start_bend = x1 + inset
            first_column = min(x for x, _ in pos.values() if x1 < x < x2)
            last_entry = min(first_column - 6.0, end_bend - 6.0)
            y_top, y_bottom = sorted((y1, lane_y))
            for shift in range(math.floor(last_entry - start_bend) + 1):
                entry = start_bend + shift
                if all(
                    abs(entry - x) >= 3.0 or y_top >= y_max or y_bottom <= y_min
                    for x, y_min, y_max in bypass_entries
                ):
                    start_bend = entry
                    break
            bypass_entries.append((start_bend, y_top, y_bottom))
            # Short jumpers can suppress an overlay label, but their bypass
            # still occupies its lane and must not be reused by another line.
            occupied.append((start_bend, end_bend, lane_y))
            pts = [
                (x1 + 4.5, y1),
                (start_bend, y1),
                (start_bend, lane_y),
                (end_bend, lane_y),
                (end_bend, y2),
                (x2 - 4.5, y2),
            ]
        elif parallel:
            # Leave the first connection in place. Additional parallel pipes
            # need separate horizontal spans for the tag, size and flow labels.
            # Offset upwards first to leave space for a ring closure below.
            offset = 12.0 * ((parallel + 1) // 2)
            lane_y = min(y1, y2) - offset if parallel % 2 else max(y1, y2) + offset
            side = -1 if parallel % 2 else 1
            pts = [
                (x1 + 3.0, y1 + side * 2.0),
                (x1 + 10.0, lane_y),
                (x2 - 10.0, lane_y),
                (x2 - 3.0, y2 + side * 2.0),
            ]
        elif xm:
            pts = [(x1 + 4.5, y1), (xm, y1), (xm, y2), (x2 - 4.5, y2)]
        else:
            pts = [(x1 + 4.5, y1), (x2 - 4.5, y2)]
        # Give the independent SVG checker the actual line and arrow.
        edge_key = f"{domain[0]}-{edge_index}"
        sh.add(f'<g data-edge={quoteattr(edge_key)} data-model-id={quoteattr(r["id"])}>')
        D.polyline(sh, pts, color, 0.8)
        ex, ey = pts[-2]
        tip_x, tip_y = pts[-1]
        sh.add(K.arrowhead(tip_x, tip_y, tip_x - ex, tip_y - ey))
        sh.add("</g>")
        sh.items.append(
            {
                "type": "line",
                "id": r["id"],
                "tag": r["tag"],
                "service": domain,
                "length_m": r["installed_length_m"],
            }
        )
        if r["kind"] == "pump":
            mx = (x1 + x2) / 2.0
            D.symbol(sh, "pump", mx, y1, 2.4)
            sh.text(
                mx, y1 - 5.2, "%s (%s)" % (r["tag"], r["id"]), 2.5, "middle", bold=True
            )
            sh.text(
                mx,
                y1 + 7.6,
                "discharge %.0f bara" % r["discharge_pressure_bara"],
                2.4,
                "middle",
            )
            continue
        runs = [
            (abs(b[0] - a[0]), a, b)
            for a, b in zip(pts[:-1], pts[1:])
            if abs(b[1] - a[1]) < 0.01
        ]
        seg = (
            (
                runs[-1]
                if (branch and out_count[r["from"]] > 1 and not skips_column(r))
                else max(runs, key=lambda t: t[0])
            )
            if runs
            else None
        )
        if seg and seg[0] > 18.0 and (r["installed_length_m"] > 150.0 or not overlay):
            left, right = sorted((seg[1][0], seg[2][0]))
            cx = (left + right) / 2.0
            cy = seg[1][1]
            occupied.append((left, right, cy))
            sh.text(
                cx, cy - 4.4, "%s (%s)" % (r["tag"], r["id"]), 2.5, "middle", bold=True
            )
            sh.text(
                cx,
                cy - 1.6,
                "ID %.0f mm | L %.2f km"
                % (r["id_mm"], r["installed_length_m"] / 1000.0),
                2.4,
                "middle",
            )
            if overlay:
                sh.bound_text(
                    rs,
                    cx,
                    cy + 3.0,
                    "ds:results.%s.%s.%s.edges.%s.flow_kg_s"
                    % (ref, case, rec_key, r["id"]),
                    ".1f",
                    prefix="m ",
                    suffix=" kg/s",
                    size=2.4,
                    anchor="middle",
                )
    need = 21.0 if overlay else 17.0
    for n, (x, y) in pos.items():
        k = nodes[n]["kind"]
        node_key = f"{domain[0]}:{n}"
        sh.add(f'<g data-tag={quoteattr(node_key)}>')
        D.symbol(sh, k, x, y, 2.6)
        # A crowded column (many wells or manifolds at one level) has no room for three stacked labels per node:
        # print tag and identifier on one line above the symbol and keep only the pressure below it.
        below = [oy - y for m, (ox, oy) in pos.items() if m != n and abs(ox - x) < 0.1 and oy > y]
        compact = False
        if below and min(below) < need:
            # The stacked labels of this node reach down to y + low; the tag of the next node spans gap - 7.2 to gap - 4.6.
            # Evenly interleaved labels are left as they are; only a real collision switches to the compact form.
            gap = min(below)
            offsets = [6.6 if k != "injection_well" else 8.2]
            if overlay and n in res["nodes"]:
                offsets.append(9.4 if k != "injection_well" else 11.0)
            compact = any(off - 2.0 < gap - 4.5 and gap - 7.3 < off + 0.7 for off in offsets)
        # A column of many wells leaves less than a label height between the symbols. A node at the open end of the
        # graph (nothing drawn on its outer side) then carries its labels beside the symbol instead of above and below.
        others = [abs(oy - y) for m, (ox, oy) in pos.items() if m != n and abs(ox - x) < 0.1]
        has_in = any(r["to"] == n for r in lines)
        has_out = any(r["from"] == n for r in lines)
        side = None
        if others and min(others) < 13.0 and has_in != has_out:
            at_left = x <= min(px for px, _ in pos.values()) + 0.1
            at_right = x >= max(px for px, _ in pos.values()) - 0.1
            side = -1.0 if at_left else (1.0 if at_right else None)
        if side:
            anchor = "end" if side < 0 else "start"
            has_p = overlay and n in res["nodes"]
            room = (x - 4.2 - 11.2) if side < 0 else (408.8 - (x + 4.2))
            D.fit(
                sh,
                x + side * 4.2,
                y - (0.6 if has_p else -0.9),
                "%s (%s)" % (nodes[n]["tag"], n),
                room,
                2.5,
                anchor,
                bold=True,
            )
            if has_p:
                sh.bound_text(
                    rs,
                    x + side * 4.2,
                    y + 2.5,
                    "ds:results.%s.%s.%s.nodes.%s.pressure_bara" % (ref, case, rec_key, n),
                    ".1f",
                    suffix=" bara",
                    size=2.4,
                    anchor=anchor,
                )
            sh.add("</g>")
            sh.items.append({"type": "asset", "id": n, "kind": k, "tag": nodes[n]["tag"]})
            continue
        if compact:
            sh.text(x, y - 5.2, "%s (%s)" % (nodes[n]["tag"], n), 2.5, "middle", bold=True)
        else:
            sh.text(x, y - 5.2, "%s" % nodes[n]["tag"], 2.5, "middle", bold=True)
            sh.text(
                x, y + (6.6 if k != "injection_well" else 8.2), n, 2.3, "middle", fill=GREY
            )
        if overlay and n in res["nodes"]:
            sh.bound_text(
                rs,
                x,
                y + (6.6 if k != "injection_well" else 8.2)
                if compact
                else y + (9.4 if k != "injection_well" else 11.0),
                "ds:results.%s.%s.%s.nodes.%s.pressure_bara" % (ref, case, rec_key, n),
                ".1f",
                suffix=" bara",
                size=2.4,
                anchor="middle",
            )
        sh.add("</g>")
        sh.items.append({"type": "asset", "id": n, "kind": k, "tag": nodes[n]["tag"]})
    return pos


def network_schematic(sh, ds, rs, ctx):
    """DWG-02: actual modelled connectivity of both services (flow direction, tags, sizes, lengths, battery limits)."""
    ref = ds["reference_concept"]
    sh.text(22.0, 31.0, "PRODUCTION NETWORK (concept %s)" % ref, 3.0, bold=True)
    pos_p = draw_graph(sh, ds, rs, ctx, "production", (50.0, 120.0), False)
    nodes = D.concept_nodes(ds, ref)
    host = next(pos_p[n] for n in pos_p if nodes[n]["kind"] == "host")
    D.polyline(
        sh, [(host[0] - 14.0, 36.0), (host[0] - 14.0, 124.0)], "#666", 0.4, "longdash"
    )
    sh.text(
        host[0] - 16.0,
        39.0,
        "BATTERY LIMIT 2: host inlet (pressure specified)",
        2.4,
        "end",
        fill="#444",
    )
    if D.service_edges(ds, ref, "injection"):
        sh.text(22.0, 134.0, "INJECTION NETWORK", 3.0, bold=True)
        pos_i = draw_graph(sh, ds, rs, ctx, "injection", (150.0, 205.0), False)
        srcx = next(
            pos_i[n][0] for n in pos_i if nodes[n]["kind"] == "injection_source"
        )
        D.polyline(
            sh, [(srcx + 12.0, 140.0), (srcx + 12.0, 212.0)], "#666", 0.4, "longdash"
        )
        sh.text(
            srcx + 14.0,
            143.0,
            "BATTERY LIMIT 1: injection water supply (pressure specified)",
            2.4,
            fill="#444",
        )
    else:
        sh.text(22.0, 134.0, "No injection service in this concept.", 3.0)
    sh.legend += [
        (
            "line",
            D.COLORS["production"],
            "solid",
            "production line (arrow = positive flow direction)",
        ),
    ]
    if D.service_edges(ds, ref, "injection"):
        sh.legend.append(("line", D.COLORS["injection"], "solid", "injection line"))
    sh.legend.append(
        ("marker", "diamond", False, "well / manifold / PLEM / PLET / host symbols")
    )
    sh.notes += [
        "Connectivity is read from the generated NeqSim topology (FieldNetworkTopology over LoopedPipeNetwork); each tag and size is the canonical dataset value.",
        "Production chokes, isolation valves and instrumentation are not modelled and are not shown; see the functional sheets for omitted systems.",
        "Each specified service has a separate hydraulic domain.",
    ]


def process_sheet(sh, ds, rs, ctx, domain):
    """DWG-03/04: functional process-flow sheet of one service with the design-case overlay and the operating table of every case."""
    ref = ds["reference_concept"]
    d_case = _design_case(ds)
    rec_key = "production" if domain == "production" else "injection"
    sh.text(
        22.0,
        31.0,
        "%s - design case %s (%s)"
        % (
            domain.upper(),
            d_case,
            next(c["label"] for c in ds["cases"] if c["id"] == d_case),
        ),
        3.0,
        bold=True,
    )
    draw_graph(sh, ds, rs, ctx, domain, (50.0, 120.0), True, d_case)
    nodes = [
        n
        for n in D.concept_nodes(ds, ref).values()
        if n["service"] == domain
        and n["kind"]
        in (
            ("manifold", "plem", "host", "production_well")
            if domain == "production"
            else ("injection_manifold", "plet", "injection_well", "injection_source")
        )
    ]
    header = ["Node", "Tag"]
    for c in ds["cases"]:
        header += ["%s p" % c["id"], "%s T" % c["id"]]
    rows = []
    for n in nodes:
        row = [n["id"], n["tag"]]
        for c in ds["cases"]:
            rec = ds["results"][ref][c["id"]][rec_key]
            node = rec["nodes"].get(n["id"], {})
            p = node.get("pressure_bara")
            # Old result files contain the configured node temperature (often
            # 15 C), without evidence that it is the physical mixed state.
            t = (
                node.get("temperature_c")
                if node.get("temperature_source")
                in (
                    "mixed_node",
                    "assigned_node_fluid",
                    "single_incoming_pipe",
                    "specified_source",
                )
                else None
            )
            row += [
                "%.1f" % p if p is not None else "n/a",
                "%.1f" % t if t is not None else "n/a",
            ]
        rows.append(row)
    widths = [24.0, 22.0] + [22.0, 22.0] * len(ds["cases"])
    # The table may use the sheet down to the status banner: 18 rows at the normal height, 21 at a reduced one.
    row_h = 4.0 if len(rows) <= 18 else 3.4
    shown = rows[:21]
    bottom = D.table(
        sh,
        22.0,
        140.0,
        widths,
        header,
        shown,
        size=2.3,
        row_h=row_h,
        title="Operating conditions at modelled nodes: p (bara), T (degC); n/a when unverified",
    )
    if len(shown) < len(rows):
        sh.text(
            22.0,
            bottom + 3.4,
            "%d further nodes are not listed on this sheet; see the results tables of the report." % (len(rows) - len(shown)),
            2.4,
            fill=GREY,
        )
    omitted = [
        "Production/injection chokes and tree valves (master, wing, swab): not modelled",
        "Isolation valves, ESD and depressurisation valves: not modelled",
        "Pressure, temperature and flow instrumentation and the control system: not modelled",
        "Chemical injection points and the umbilical service tubes: see DWG-10"
        if ds["umbilical"]["spec"]
        else "Umbilical and chemical distribution: not assessed",
        "Safety functions, SIL, valve closure times and cause-and-effect: not defined",
    ]
    sh.add(K.rect(272.0, 140.0, 134.0, 40.0, fill="#fff", sw=0.4))
    sh.text(
        274.0,
        144.4,
        "OMITTED SYSTEMS (functional schematic, not an issued P&ID)",
        2.7,
        bold=True,
    )
    for i, o in enumerate(omitted):
        D.fit(sh, 274.0, 149.6 + i * 5.4, "- " + o, 129.0, 2.4)
    sh.raw_box((272.0, 140.0, 406.0, 180.0), "box")
    sh.legend += [
        ("line", D.COLORS[domain], "solid", "arrow = positive flow direction"),
        (
            "marker",
            "circle",
            False,
            "modelled node symbols; values are the %s case" % d_case,
        ),
    ]
    sh.notes += [
        "Functional process-flow schematic: only items present in the generated model are drawn; omitted systems are listed on the sheet.",
        "This is not an issued-for-construction P&ID: instrumentation, valves and safety design are absent from the study scope.",
    ]


def production_process(sh, ds, rs, ctx):
    process_sheet(sh, ds, rs, ctx, "production")


def injection_process(sh, ds, rs, ctx):
    process_sheet(sh, ds, rs, ctx, "injection")


def _paths(ds, concept, domain, start_kinds, end_kind):
    """All simple directed paths (list of edge ids) from nodes of ``start_kinds`` to the first node of ``end_kind``."""
    lines = D.service_edges(ds, concept, domain)
    nodes = D.concept_nodes(ds, concept)
    out_edges = {}
    for r in lines:
        out_edges.setdefault(r["from"], []).append(
            (r["id"], r["to"], r["installed_length_m"])
        )
    paths = []
    # Only the current route is off limits. Parallel legs and other wells
    # may reach the same junction after this branch has been explored.
    active = set()

    def dfs(node, acc, total):
        if nodes[node]["kind"] == end_kind:
            paths.append((total, list(acc)))
            return
        active.add(node)
        for eid, nxt, ln in out_edges.get(node, []):
            if nxt in active:
                continue
            acc.append(eid)
            dfs(nxt, acc, total + ln)
            acc.pop()
        active.remove(node)

    for n in nodes.values():
        if n["kind"] in start_kinds and n["service"] == domain:
            dfs(n["id"], [], 0.0)
    return sorted(paths, key=lambda t: -t[0])


def profile_route(ds, concept, domain):
    """Return the ordered edge IDs and a description shared by the drawing and report."""
    if domain == "production":
        paths = _paths(ds, concept, domain, ("production_well",), "host")
    else:
        paths = _paths(ds, concept, domain, ("injection_source",), "injection_well")
    if paths and paths[0][0] > 0:
        return paths[0][1], "longest directed %s path" % domain

    # Connectivity is undirected. Reversing an edge just to join a profile
    # would also require reversing its chainage and the solved state arrays.
    # Show a named physical line instead, excluding zero-length pump edges.
    lines = [r for r in D.concept_edges(ds, concept).values() if r["service"] == domain]
    if not lines:
        return [], "no physical %s line" % domain
    line = max(lines, key=lambda r: r["installed_length_m"])
    return [line["id"]], "longest %s line (no directed end-to-end route)" % domain


def profile_sheet(sh, ds, rs, ctx, domain):
    """DWG-05/06: aligned elevation, pressure, temperature and production velocity panels."""
    ref = ds["reference_concept"]
    geom, lines = ds["geometry"][ref], D.concept_edges(ds, ref)
    path, description = profile_route(ds, ref, domain)
    rec_key = "production" if domain == "production" else "injection"
    offs = {}
    cur = 0.0
    for eid in path:
        offs[eid] = cur
        cur += lines[eid]["installed_length_m"] if eid in lines else 0.0
    path_len = cur
    sh.scale_text = (
        "horizontal: chainage 1:%s; vertical exaggerated (see axes)"
        % format(int(round(path_len * 1000.0 / 330.0, -3)), ",d").replace(",", " ")
    )
    sh.tb["scale"] = sh.scale_text
    sh.text(
        22.0,
        31.0,
        "%s along the %s. Chainage follows the specified line orientation."
        % (" > ".join(path), description),
        2.8,
        bold=True,
    )
    x0, w = 42.0, 352.0
    xr = (0.0, path_len / 1000.0)
    # elevation panel
    z_x, z_y = [], []
    for eid in path:
        if eid not in geom or eid not in lines:
            continue
        g = geom[eid]
        sc = lines[eid]["installed_length_m"] / g["chainage_m"][-1]
        for c, p in zip(g["chainage_m"], g["points"]):
            z_x.append((offs[eid] + c * sc) / 1000.0)
            z_y.append(p[2])
    zr = (math.floor(min(z_y) / 50.0) * 50.0 - 20.0, 60.0)
    ax0 = fa_draw.Axes(
        sh,
        x0,
        40.0,
        w,
        40.0,
        xr,
        zr,
        "P-ELEV",
        "Pipe centreline elevation (synthetic seabed; surface-laid lines on the seabed)",
        ylabel="z (m MSL)",
        show_xticks=False,
        y_step_target=3,
    )
    ax0.series(
        z_x, z_y, INK, "solid", "centreline / seabed", meta={"quantity": "elevation_m"}
    )
    ax0.hline(0.0, "sea surface", color="#1f78b4", pattern="dash", label_x=x0 + w - 2.0)
    nodes = D.concept_nodes(ds, ref)
    labelled_x = []
    for eid in path:
        r = lines.get(eid)
        n_end = nodes.get(r["to"]) if r else None
        if n_end:
            xk = (offs[eid] + r["installed_length_m"]) / 1000.0
            if xr[0] <= xk <= xr[1] and n_end["kind"] in (
                "manifold",
                "plem",
                "plet",
                "host",
                "injection_manifold",
                "injection_well",
                "production_well",
            ):
                last = xk > xr[1] - 0.05 * (xr[1] - xr[0])
                crowded = any(
                    abs(xk - lx) < 0.06 * (xr[1] - xr[0]) for lx in labelled_x
                )
                if not crowded:
                    labelled_x.append(xk)
                ax0.marker(
                    xk,
                    max(min(n_end["z_m"], zr[1]), zr[0]),
                    "square",
                    True,
                    1.0,
                    label=None if crowded else n_end["id"],
                    dx=-1.6 if last else 1.6,
                    dy=4.2 if last else -2.0,
                    anchor="end" if last else "start",
                )
    # pressure, temperature and velocity panels
    series_p, series_t, series_v = {}, {}, {}
    for c in ds["cases"]:
        rec = ds["results"][ref][c["id"]][rec_key]
        xs, ps, ts, vs = [], [], [], []
        for eid in path:
            if eid not in rec["edges"]:
                continue
            e = rec["edges"][eid]
            prof = e.get("profile")
            if not prof:
                continue
            for pos, p, t in zip(
                prof["position_m"], prof["pressure_bara"], prof["temperature_c"]
            ):
                xs.append((offs[eid] + pos) / 1000.0)
                ps.append(p)
                ts.append(t)
            if domain == "production" and prof["kind"] == "distributed":
                rho = (e.get("outlet_fluid") or {}).get("density_kg_m3")
                ve = ds["solver"]["erosional_c_factor_si"] / math.sqrt(rho)
                for a, b in zip(prof["vsg_m_s"], prof["vsl_m_s"]):
                    vs.append(((a or 0.0) + (b or 0.0)) / ve)
            elif domain == "production":
                vs.extend([None] * len(prof["position_m"]))
        series_p[c["id"]], series_t[c["id"]], series_v[c["id"]] = (
            (xs, ps),
            (xs, ts),
            (xs, vs),
        )
    pmax = max(max(v for v in s[1] if v is not None) for s in series_p.values())
    pmin = min(min(v for v in s[1] if v is not None) for s in series_p.values())
    ax1 = fa_draw.Axes(
        sh,
        x0,
        92.0,
        w,
        38.0,
        xr,
        (math.floor(pmin / 10.0) * 10.0, math.ceil(pmax / 10.0) * 10.0),
        "P-PRES",
        "Pressure by case",
        ylabel="p (bara)",
        show_xticks=False,
        y_step_target=4,
    )
    for c in ds["cases"]:
        col, pat = ctx["styles"][c["id"]]
        ax1.series(
            series_p[c["id"]][0],
            series_p[c["id"]][1],
            col,
            pat,
            c["id"],
            meta={"quantity": "pressure_bara", "case": c["id"]},
        )
    tmax = max(max(v for v in s[1] if v is not None) for s in series_t.values())
    tmin = min(min(v for v in s[1] if v is not None) for s in series_t.values())
    curve = (
        ds["hydrate_curves"].get(
            next(
                c["production_fluid"]
                for c in ds["cases"]
                if c["id"] == _design_case(ds)
            )
        )
        if domain == "production"
        else None
    )
    th_vals = []
    if curve:
        d_case = _design_case(ds)
        xs, ps = series_p[d_case]
        th_vals = [surf_design.t_hyd(curve, p) if p is not None else None for p in ps]
        lo = min([tmin] + [t for t in th_vals if t is not None])
    else:
        lo = tmin
    ax2 = fa_draw.Axes(
        sh,
        x0,
        142.0,
        w,
        38.0,
        xr,
        (math.floor((lo - 2) / 10.0) * 10.0, math.ceil(tmax / 10.0) * 10.0 + 10.0),
        "P-TEMP",
        "Temperature by case%s"
        % (" and hydrate equilibrium temperature (design case)" if curve else ""),
        ylabel="T (degC)",
        show_xticks=domain != "production",
        xlabel=None if domain == "production" else "chainage (km)",
        y_step_target=4,
    )
    for c in ds["cases"]:
        col, pat = ctx["styles"][c["id"]]
        ax2.series(
            series_t[c["id"]][0],
            series_t[c["id"]][1],
            col,
            pat,
            c["id"],
            meta={"quantity": "temperature_c", "case": c["id"]},
        )
    if curve:
        ax2.series(
            series_p[_design_case(ds)][0],
            th_vals,
            RED,
            "dashdot",
            "T hydrate",
            meta={"quantity": "hydrate_temperature_c"},
        )
    if domain == "production":
        vmax = max(
            [v for s in series_v.values() for v in s[1] if v is not None] + [0.2]
        )
        ax3 = fa_draw.Axes(
            sh,
            x0,
            192.0,
            w,
            26.0,
            xr,
            (0.0, max(1.2, math.ceil(vmax * 10) / 10.0 + 0.1)),
            "P-EROS",
            "Mixture velocity / erosional velocity (limit 1.0)",
            xlabel="chainage (km)",
            ylabel="ratio",
            y_step_target=3,
        )
        for c in ds["cases"]:
            col, pat = ctx["styles"][c["id"]]
            ax3.series(
                series_v[c["id"]][0],
                series_v[c["id"]][1],
                col,
                pat,
                c["id"],
                meta={"quantity": "erosional_ratio", "case": c["id"]},
            )
        ax3.hline(1.0, "limit", color=RED, pattern="dash")
    else:
        sh.text(
            x0 + w / 2.0,
            206.0,
            "Single-phase liquid injection: profiles show the end values of each edge (the network gives the distributed profile only for multiphase edges).",
            2.6,
            "middle",
            fill=GREY,
        )
    sh.legend += [
        (
            "line",
            ctx["styles"][c["id"]][0],
            ctx["styles"][c["id"]][1],
            "%s: %s" % (c["id"], c["label"]),
        )
        for c in ds["cases"]
    ]
    if curve:
        sh.legend.append(
            (
                "line",
                RED,
                "dashdot",
                "hydrate equilibrium temperature (CPA, uninhibited)",
            )
        )
    sh.notes += [
        "Profiles are extracted once from the solved cases of the reference concept; the same chainage runs through all panels.",
        "Hydraulic and thermal profiles are steady-state screening results. The seabed profile is synthetic.",
        "Horizontal scale is the chainage axis; the vertical scale of each panel is stated by its axis and is exaggerated.",
    ]
    for eid in path:
        sh.items.append({"type": "line", "id": eid, "service": domain})


def production_profile(sh, ds, rs, ctx):
    profile_sheet(sh, ds, rs, ctx, "production")


def injection_profile(sh, ds, rs, ctx):
    profile_sheet(sh, ds, rs, ctx, "injection")
