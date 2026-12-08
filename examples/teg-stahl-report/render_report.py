import argparse
import json
import tempfile
import zipfile
from math import ceil
from pathlib import Path
from xml.etree import ElementTree
from xml.sax.saxutils import escape

import fitz
from check_case import check
from export import json_digest
from reportlab.lib import colors
from reportlab.lib.enums import TA_LEFT, TA_RIGHT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import (
    PageBreak,
    Paragraph,
    SimpleDocTemplate,
    Spacer,
    Table,
    TableStyle,
)

root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(
    description="Render the qualified Norwegian engineering report."
)
parser.add_argument(
    "--result", type=Path, default=root / "reference" / "mcp-result.zip"
)
parser.add_argument("--output", type=Path, required=True)
parser.add_argument(
    "--font-dir", type=Path, default=Path("/usr/share/fonts/truetype/dejavu")
)
args = parser.parse_args()
working = tempfile.TemporaryDirectory()
qa = Path(working.name)
with zipfile.ZipFile(args.result) as bundle:
    for name in (
        "report.json",
        "equipment-list.json",
        "equipment-list.xlsx",
        "layout-review.json",
    ):
        (qa / name).write_bytes(bundle.read(name))
    if (
        bundle.read("TEG_Stahl.drawio")
        != (root / "assets" / "approved.drawio").read_bytes()
    ):
        raise ValueError(
            "Reference sheet rendering does not match the requested drawing"
        )
env = json.loads((qa / "report.json").read_text())
case = json.loads((root / "TEG_Stahl_MCP.json").read_text())
eq = json.loads((qa / "equipment-list.json").read_text())
items = eq["equipment"]
valves = eq["valves"]
total = eq["totals"]
r = env["report"]
manifest = json.loads((root / "manifest.json").read_text())
if json_digest(r) != manifest["resultDigests"]["report"]:
    raise ValueError("Requalify the supplemental column energy and rendered PFD for this operating point")
m = check(case, env)
m.update(json.loads((root / "reference" / "column-energy.json").read_text()))
(qa / "metrics.json").write_text(
    json.dumps(m, indent=2, ensure_ascii=False), encoding="utf-8"
)
qc = json.loads((qa / "layout-review.json").read_text())
assert len(qc) == 6 and all(
    x["status"] == "PASS" and not x["counts"]["WARN"] and not x["counts"]["ERROR"]
    for x in qc
)
for k, f in [
    ("Sans", "DejaVuSans"),
    ("Bold", "DejaVuSans-Bold"),
    ("Book", "DejaVuSerif"),
]:
    pdfmetrics.registerFont(TTFont(k, str(args.font_dir / (f + ".ttf"))))
ink = "#173647"
teal = "#00716F"
line = "#D7E4E5"


def style(name, sz, lead, font="Sans", color=ink, align=TA_LEFT):
    return ParagraphStyle(
        name,
        fontName=font,
        fontSize=sz,
        leading=lead,
        textColor=colors.HexColor(color),
        alignment=align,
    )


styles = {
    k: style(k, *v)
    for k, v in {
        "title": (27, 32, "Book"),
        "h2": (14, 19, "Bold"),
        "body": (9.6, 14.5),
        "s": (8.5, 12),
        "cell": (8.0, 10),
        "right": (8, 10, "Sans", ink, TA_RIGHT),
        "head": (7.8, 10, "Bold", "#FFFFFF"),
        "kicker": (8, 11, "Bold", teal),
    }.items()
}
story = []


def para(s, sty="body", gap=6):
    story.extend([Paragraph(escape(s), styles[sty]), Spacer(1, gap)])


def heading(n, t):
    if story:
        story.append(PageBreak())
    para(n, "kicker", 8)
    para(t, "title", 12)


def sub(t):
    para(t, "h2")


def table(head, rows, widths, nums=(), compact=False):
    cols = [head] + list(rows)
    vals = [
        [
            Paragraph(
                escape(str(value)),
                styles["head" if i == 0 else "right" if j in nums else "cell"],
            )
            for j, value in enumerate(row)
        ]
        for i, row in enumerate(cols)
    ]
    t = Table(vals, colWidths=[w * mm for w in widths], repeatRows=1, hAlign="LEFT")
    t.setStyle(
        TableStyle(
            [
                ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor(ink)),
                (
                    "ROWBACKGROUNDS",
                    (0, 1),
                    (-1, -1),
                    [colors.white, colors.HexColor("#F0F6F5")],
                ),
                ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
                ("TOPPADDING", (0, 0), (-1, -1), 3.3 if compact else 5),
                ("BOTTOMPADDING", (0, 0), (-1, -1), 3.3 if compact else 5),
                ("LEFTPADDING", (0, 0), (-1, -1), 4),
                ("RIGHTPADDING", (0, 0), (-1, -1), 4),
            ]
        )
    )
    story.extend([t, Spacer(1, 10)])


def fmt(n, d=2):
    return f"{float(n):,.{d}f}".replace(",", " ").replace(".", ",")


def val(s, n, group="conditions"):
    return float(s[group]["overall"][n]["value"])


def mf(s):
    return val(s, "mass flow")


def pct(a, k):
    return float(a["composition"]["overall"].get(k, {"value": 0})["value"]) * 100


def lim(s):
    return "0" if s == 0 else ("<0,001" if 0 < s < 0.001 else fmt(s, 3))


heading(
    "NEQSIM   /   PROSESSSTUDIE   /   8. DESEMBER 2026",
    "Tretrinnsseparasjon og TEG-tørking",
)
para(
    "Simulert driftspunkt med rekompresjon, gasseksport og separat Stahl-stripper. Beregningsgrunnlag for prosessvurdering.",
    "body",
    14,
)
table(
    ["Størrelse", "Beregnet verdi"],
    [
        (
            "Brønnstrøm inn",
            fmt(sum(mf(r[n]) for n in ["Gas feed", "Oil feed", "Water feed"]) / 1000, 2)
            + " t/h",
        ),
        (
            "Netto salgsgass",
            fmt(m["net_sales_gas_kg_h"] / 1000, 3) + " t/h ved 100 bara og 35 °C",
        ),
        ("Vann i salgsgass", fmt(m["dry_export_water_mol_ppm"]) + " mol-ppm"),
        (
            "TEG fra stripperen, før etterfylling",
            fmt(m["lean_TEG_wt_pct_before_makeup"], 3) + " vekt-%",
        ),
        (
            "Prisede hovedutstyr",
            str(len(items))
            + " enheter · "
            + fmt(total["dryWeight_t"], 1)
            + " t tørrvekt",
        ),
        (
            "Samlet kompressoreffekt",
            fmt(
                sum(
                    r[n]["power"]
                    for n in ["LP recompressor", "MP recompressor", "Export compressor"]
                )
                / 1000,
                3,
            )
            + " MW",
        ),
    ],
    [83, 91],
)
sub("Hva driftspunktet viser")
para(
    "De to ideelle strippetrinnene løfter TEG-konsentrasjonen over målet på 99,5 vekt-%. Modellen beregner væskens konsentrasjon før den blander inn ny glykol. Vanninnholdet i salgsgassen er beregnet ved eksportbetingelsene. Ingen kontraktsgrense for vann eller vannduggpunkt er oppgitt."
)
para(
    "Prosessen konvergerer. Kapasitetsberegningen markerer fem enheter over modellens grense, med høyest utnyttelse i innløpsskrubberen til CPA-seksjonen. Kontrollene av materialbalanse og kapasitet er dokumentert hver for seg."
)
sub("Om rapporten")
para(
    "Rapporten dekker ett syntetisk driftspunkt, 74 modellobjekter og seks resirkulasjoner. Utstyrslisten gir foreløpige størrelser, tørrvekter og kostnader på prisbasis 2025. Strøm- og sammensetningstabellene bruker modellens navn. Seks flytskjema i A3 følger til slutt. PDF-vedleggene inneholder råresultatet, modellinngangen og den strenge layoutkontrollen.",
    "s",
)
heading("01   /   BEREGNINGSGRUNNLAG", "Innløp og prosessforløp")
table(
    ["Innløp", "Mengde, kg/h", "Trykk, bara", "Temperatur, °C"],
    [
        (
            n,
            fmt(mf(r[n]), 1),
            fmt(val(r[n], "pressure"), 1),
            fmt(val(r[n], "temperature"), 1),
        )
        for n in ["Gas feed", "Oil feed", "Water feed", "TEG makeup"]
    ],
    [57, 41, 37, 39],
    (1, 2, 3),
)
sub("Fra brønnstrøm til eksport")
para(
    "Gass, olje og vann blandes før høytrykksseparatoren. Oljen trykkavlastes videre til mellom- og lavtrykksseparatorene. Gass fra de to lavere trykknivåene kjøles, skrubbes og rekomprimeres. Kondensat føres tilbake til separasjonstoget."
)
para(
    "Gassbehandlingen går fra SRK med klassisk blanderegel til SRK-CPA før TEG-kontaktoren. Overgangen kan endre antall faser. Begge overgangene mellom EOS-områdene rapporterer 0 kg/h i massedifferanse. Gassen tørkes over tre modellerte kontakttrinn og eksporteres etter kompresjon, kjøling og utskilling."
)
sub("Eksterne produkt- og sidestrømmer")
boundary = [
    (n, r[n])
    for n in [
        "Sales gas",
        "Oil product",
        "HP produced water",
        "MP produced water",
        "LP produced water",
        "Still overhead",
    ]
] + [("Rich TEG flash drum · gas", r["Rich TEG flash drum"]["gas"])]
table(
    ["Navn i modellen", "Mengde, kg/h", "Trykk, bara", "Temperatur, °C"],
    [
        (n, fmt(mf(s), 3), fmt(val(s, "pressure")), fmt(val(s, "temperature"), 1))
        for n, s in boundary
    ],
    [65, 36, 35, 38],
    (1, 2, 3),
)
para(
    "Netto salgsgass er målt etter uttaket av strippegass. Rikglykolens avgass og toppstrømmen fra regenereringen er med i anleggets ytre massebalanse. De gjenvunne væskene fra skrubberne er interne returer.",
    "s",
)
heading("02   /   REGENERERING", "Glykolkrets og kolonneprofiler")
para(
    "Rik glykol avgasses ved 5 bara, forvarmes mot mager glykol og trykkavlastes til regenereringskolonnen. Varm glykol fra kokeren møter tørr eksportgass i en separat motstrøms Stahl-kolonne. Den våte strippegassen går tilbake til kokertrinnet. Mager glykol varmeveksles, pumpes og kjøles før retur til kontaktoren."
)
table(
    ["Prosessverdi", "Beregnet verdi"],
    [
        (s, fmt(m[k], d) + " " + unit)
        for s, k, d, unit in [
            ("Rik TEG fra kontaktoren", "rich_TEG_wt_pct", 3, "vekt-%"),
            ("TEG fra kokeren", "from_reboiler_TEG_wt_pct", 3, "vekt-%"),
            ("TEG fra Stahl-kolonnen", "lean_TEG_wt_pct_before_makeup", 3, "vekt-%"),
            ("Strippet glykolløsning", "lean_TEG_solution_kg_h", 1, "kg/h"),
            (
                "Vann tatt opp i strippegassen",
                "stripper_water_transfer_kg_h",
                3,
                "kg/h",
            ),
            (
                "Vann i regenereringskolonnens toppstrøm",
                "still_overhead_water_kg_h",
                3,
                "kg/h",
            ),
            (
                "Netto vann fjernet fra hovedgass",
                "net_water_removed_from_main_gas_kg_h",
                3,
                "kg/h",
            ),
            ("TEG-etterfylling", "makeup_TEG_kg_h", 4, "kg/h"),
        ]
    ],
    [108, 66],
    (1,),
)
sub("Beregnede likevektstrinn, fra bunn til topp")
rows = []
for n, key, labels in [
    ("T-401", "regenerator", ["Koker", "Trinn 1", "Trinn 2", "Partiell kondensator"]),
    ("T-402", "stripper", ["Nedre trinn", "Øvre trinn"]),
]:
    for lab, t, p in zip(
        labels,
        m[key]["temperature_bottom_to_top_C"],
        m[key]["pressure_bottom_to_top_bara"],
    ):
        rows.append((n, lab, fmt(t, 2), fmt(p, 2)))
table(
    ["Kolonne", "Beregningspunkt", "Temperatur, °C", "Trykk, bara"],
    rows,
    [35, 59, 43, 37],
    (2, 3),
)
para(
    "Begge kolonnene rapporterte RIGOROUS_CONVERGED i kontrollkjøringen. Antall trinn er hentet fra modellinngangen og de løste profilene. Den aktuelle rapportversjonen viser null i sammendragsfeltet numberOfTrays. Pakningshøyde, trinneffektivitet og trykkfall trenger anleggsdata.",
    "s",
)
heading("03   /   ENERGI OG KAPASITET", "Kompresjon og varmebelastning")
compressors = ["LP recompressor", "MP recompressor", "Export compressor"]
table(
    ["Kompressor", "Trykk inn → ut, bara", "Temperatur ut, °C", "Effekt, kW"],
    [
        (
            n,
            fmt(r[n]["suctionPressure"], 1) + " → " + fmt(r[n]["dischargePressure"], 1),
            fmt(r[n]["dischargeTemperature"], 1),
            fmt(r[n]["power"], 2),
        )
        for n in compressors
    ],
    [57, 47, 41, 29],
    (2, 3),
)
loads = [
    (u["name"], float(r[u["name"]]["data"]["duty"]["value"]) / 1000)
    for u in case["process"]
    if u["type"] in ("Heater", "Cooler", "Pump")
]
table(
    ["Utstyr", "Varme / arbeid til strøm, kW"],
    [(n, fmt(t, 3)) for n, t in loads]
    + [
        ("T-401 koker", fmt(m["reboiler_kW"], 3)),
        ("T-401 partiell kondensator", fmt(m["partial_condenser_kW"], 3)),
    ],
    [100, 74],
    (1,),
    True,
)
para(
    "Positiv varme tilføres prosessen. Pumpens rad viser arbeid. De to sidene av rik/mager-veksleren har motsatte fortegn og et netto restledd på "
    + fmt(m["heat_recovery_residual_W"], 3)
    + " W.",
    "s",
)
sub("Kapasitetsflagg ved det simulerte driftspunktet")
rank = [
    a
    for a in env["bottleneckRanking"]["ranking"]
    if a.get("utilizationPercent", 0) > 100
]
table(
    ["Enhet", "Beregnet utnyttelse", "Begrensende parameter"],
    [
        (a["name"], fmt(a["utilizationPercent"], 1) + " %", a["limitingConstraint"])
        for a in rank
    ],
    [66, 47, 61],
)
para(
    "Utnyttelsen bygger på geometri og grenser i modellen. Den sier hvor dimensjonene bør etterprøves. Modellert gassmengde alene kvalifiserer ikke skrubberstørrelse, pakning eller leverandørkapasitet.",
    "s",
)
heading("04   /   VALIDERING", "Massebalanse og beregningskontroll")
para(
    "Den ytre massebalansen summerer de tre brønnstrømmene og ny TEG inn, og alle produkt- og sidestrømmene ut. Restleddet er "
    + fmt(m["plant_mass_residual_kg_h"], 8)
    + " kg/h. Vannbalansen har et restledd på "
    + fmt(m["plant_water_residual_kg_h"], 8)
    + " kg/h. Restleddene i energibalansen er "
    + fmt(m["still_energy_residual_W"], 2)
    + " W for regenereringskolonnen og "
    + fmt(m["stripper_enthalpy_residual_W"], 2)
    + " W for strippekolonnen."
)
para(
    "NeqSims innebygde enhetskontroll flagger elleve separatorer ved grensen 0,1 %. Tabellen beholder flaggene og sammenholder dem med en separat beregning fra de rapporterte innløps- og utløpsstrømmene. Endelig årsak til forskjellen er ikke fastslått."
)
b = r["massBalanceEvidence"]
rows = []
maxres = 0
for n, u in b["units"].items():
    if u["failedConfiguredThreshold"]:
        o = r[n]
        residual = mf(o["feed"]) - sum(
            mf(s) for k, s in o.items() if k in ("liquid", "oil", "water", "gas")
        )
        maxres = max(maxres, abs(residual))
        rows.append((n, fmt(u["percentError"], 2) + " %", fmt(residual, 6)))
table(
    ["Enhet", "Innebygd avvik", "Innløp − utløp, kg/h"],
    rows,
    [80, 45, 49],
    (1, 2),
    True,
)
para(
    "Største absolutte restledd fra de rapporterte portene er "
    + fmt(maxres, 6)
    + " kg/h. Massebalansen for anlegget, diagnostikk per enhet og geometrikontroll av tegningen har forskjellige systemgrenser.",
    "s",
)
sub("Resirkulasjoner")
table(
    ["Sløyfe", "Største rapporterte feilindikator"],
    [(k, f"{n:.3g}".replace(".", ",")) for k, n in m["recycle_max_errors"].items()],
    [87, 87],
    (1,),
    True,
)
para(
    "For hver sløyfe er største numeriske verdi av de fire rapporterte indikatorene for strøm, trykk, temperatur og sammensetning vist. Alle er under kontrollgrensen 0,0001 brukt i denne studien.",
    "s",
)
heading("05   /   UTSTYRSREGISTER", "Størrelse, tørrvekt og kostnad")
para(
    "Alle tagger følger de seks PFD-arkene. Dimensjoner er innvendig diameter × lengde mellom tangentlinjene. Prisene er beregnede innkjøpspriser per enhet, i tusen USD på 2025-basis. Det er én installert enhet per priset tagg.",
    "s",
)


def size(x):
    if x.get("innerDiameter_mm") and x.get("length_mm"):
        return (
            fmt(x["innerDiameter_mm"] / 1000, 2)
            + " × "
            + fmt(x["length_mm"] / 1000, 2)
            + " m"
        )
    if x.get("area_m2"):
        return fmt(x["area_m2"], 2) + " m²"
    if x.get("driverRating_kW"):
        return fmt(x["driverRating_kW"], 1) + " kW motor"
    return x["size"]


no = {
    "T-301": "TEG-kontaktor",
    "T-401": "Regenereringskolonne",
    "T-402": "Stahl-stripper",
    "V-101": "HP-separator",
    "V-102": "MP-separator",
    "V-103": "LP-separator",
    "V-201": "MP-skrubber",
    "V-202": "Sugeskrubber, eksport",
    "V-301": "Innløpsskrubber, TEG",
    "V-302": "Eksportseparator",
    "V-401": "Flashbeholder, rik TEG",
    "E-201": "Sugekjøler, MP",
    "E-202": "Sugekjøler, eksport",
    "E-301": "Etterkjøler, eksport",
    "E-405": "Strippegassforvarmer",
    "E-401": "Rik/mager-veksler",
    "E-402": "Koker, T-401",
    "E-403": "Delkondensator, T-401",
    "E-404": "Sluttkjøler, mager TEG",
    "K-201": "LP-rekompressor",
    "K-202": "MP-rekompressor",
    "K-301": "Eksportkompressor",
    "P-401": "TEG-sirkulasjonspumpe",
}
rows = [
    (
        x["tag"],
        no[x["tag"]],
        size(x),
        fmt(x["dryWeight_t"], 3),
        fmt(x["purchasedCostTotal"] / 1000, 1),
    )
    for x in sorted(items, key=lambda x: x["tag"])
]
tower = next(x for x in items if x["tag"] == "T-301")
hydraulic = tower["packedColumnDesign"]
assert (
    tower["innerDiameter_mm"] > 0
    and tower["dryWeight_t"] > 0
    and tower["purchasedCostTotal"] > 0
)
table(
    ["Tagg", "Fysisk utstyr", "Størrelse / rating", "Tørrvekt, t", "Kjøp, kUSD"],
    rows,
    [22, 60, 42, 25, 25],
    (3, 4),
    True,
)
para(
    "T-301 er beregnet og priset som én pakket kolonne. De tre likevektstrinnene gir gass- og væskelast til hydraulikkberegningen. E-401 er priset én gang fra riksiden.",
    "s",
)
heading("06   /   KOLONNEDIMENSJONERING", "T-301 · fysisk TEG-kontaktor")
para(
    "NeqSim dimensjonerer diameteren mot det mest belastede av de tre beregnede trinnene. Pakningshøyden følger antall teoretiske trinn multiplisert med antatt HETP. Høyden mellom tangentlinjene inkluderer også avsatt plass over og under pakningen."
)
data = [
    ("Pakning", hydraulic["packing"]),
    (
        "Hydraulisk designmengde",
        fmt(hydraulic["designFlowFactor"], 2) + " × simulert mengde",
    ),
    ("Tillatt flombelastning", fmt(100 * hydraulic["targetFloodFraction"], 1) + " %"),
    ("Dimensjonerende trinn", str(hydraulic["governingStage"])),
    ("Flombelastning ved valgt diameter", fmt(hydraulic["flood_pct"], 2) + " %"),
    (
        "Beregnet trykkfall gjennom selve pakningen",
        fmt(hydraulic["bedPressureDrop_Pa"], 1) + " Pa",
    ),
    ("HETP · prosjekteringsantakelse", fmt(hydraulic["hetp_m"], 2) + " m/trinn"),
    ("Pakningshøyde", fmt(hydraulic["packedHeight_m"], 2) + " m"),
    ("Samlet høyde over og under pakning", fmt(hydraulic["endAllowance_m"], 2) + " m"),
    ("Innvendig diameter × lengde mellom tangentlinjer", size(tower)),
    ("Designtrykk for mantel", fmt(hydraulic["shellDesignPressure_barg"], 2) + " barg"),
    ("Beregnet mantelvegg", fmt(tower["wallThickness_mm"], 1) + " mm"),
    (
        "Tørrvekt inkl. innmat og beregnet støttetillegg",
        fmt(tower["dryWeight_t"], 3) + " t",
    ),
    ("Estimert innkjøp", fmt(tower["purchasedCostTotal"] / 1000, 1) + " kUSD"),
    (
        "Estimert direkte installert kostnad",
        fmt(tower["bareModuleCostTotal"] / 1000, 1) + " kUSD",
    ),
]
table(["Prosjekteringsgrunnlag", "Verdi"], data, [104, 70], (1,), True)
sub("Hydraulikk og avklaringer")
para(
    "Modellens fuktingskontroll ved dimensjonerende last: "
    + (
        "bestått."
        if hydraulic["adequateWetting"]
        else "under modellens grense. Kontroller væskefordeler og minimumssirkulasjon mot leverandørens data før valg av innmat."
    )
    + " Ved lavlast må væskefordeling, turndown og HETP for gass/TEG verifiseres mot leverandørdata. Korrelasjonene gir et forprosjektestimat. Endelig materialvalg, lokal last fra stusser, dynamiske laster og fundament er egne dimensjoneringsoppgaver.",
    "s",
)
heading("07   /   ESTIMATGRUNNLAG", "Ventiler og kostnadsomfang")
vno = {
    "VLV-101": "HP-olje til MP",
    "VLV-102": "MP-olje til LP",
    "VLV-201": "HP-kondensatretur",
    "VLV-202": "CPA-kondensatretur",
    "VLV-401": "Rik TEG til avgassing",
    "VLV-402": "Innløp til stillkolonne",
    "VLV-403": "Reduksjon, strippegass",
}
table(
    ["Tagg", "Tjeneste", "Estimert mål¹", "Vekt¹, kg", "Kjøp, kUSD"],
    [
        (
            x["tag"],
            vno[x["tag"]],
            x["size"],
            fmt(x["dryWeight_t"] * 1000, 2),
            fmt(x["purchasedCostTotal"] / 1000, 1),
        )
        for x in sorted(valves, key=lambda x: x["tag"])
    ],
    [25, 56, 38, 27, 28],
    (3, 4),
    True,
)
para(
    "¹ NeqSims grove størrelses- og vektanslag for ventilene. Estimerte millimetermål er ikke en verifisert nominell rørdiameter. Valg av hus, trykklasse, trim og aktuator må bekreftes. Modellen gir lik innkjøpspris for alle sju ventiler.",
    "s",
)
sub("Kostnader på felles basis")


def vs(key):
    return sum(x[key] for x in valves)


table(
    ["Omfang", "Tørrvekt, t", "Innkjøp, MUSD", "Installert², MUSD"],
    [
        (
            str(len(items)) + " hovedenheter",
            fmt(total["dryWeight_t"], 3),
            fmt(total["purchasedEquipmentCost"] / 1e6, 3),
            fmt(total["bareModuleCost"] / 1e6, 3),
        ),
        (
            "7 ventiler, separat",
            fmt(vs("dryWeight_t"), 3),
            fmt(vs("purchasedCostTotal") / 1e6, 3),
            fmt(vs("bareModuleCostTotal") / 1e6, 3),
        ),
    ],
    [55, 33, 41, 45],
    (1, 2, 3),
)
para(
    "² Installert kostnad er modellens direkte, faktorberegnede ISBL-estimat. Ventilpostene er vist separat fordi installasjonsfaktorer for hovedutstyret også dekker bulkmateriell. Innkjøpssummen for de "
    + str(len(items) + len(valves))
    + " prisede taggene er "
    + fmt((total["purchasedEquipmentCost"] + vs("purchasedCostTotal")) / 1e6, 3)
    + " MUSD. Prosjektindirekte kostnader, eierkostnader og usikkerhetsavsetning ligger utenfor.",
    "s",
)
para(
    "Prisbasis er US Gulf Coast, USD 2025, CEPCI 810 og lokasjonsfaktor 1,00. Størrelsene gjelder det simulerte driftspunktet. T-301 har 10 % hydraulisk designmargin. Det er én installert enhet per tagg. Tørrvekt omfatter utstyret og modellert innmat. Last fra væske, skid, tilhørende rør og bærestål ligger utenfor."
)
para(
    "K-301 er den største innkjøpsposten. Modellens kapasitetssjekk gir utslag for flere beholdere. For enkelte separatorer er oppgitt geometri og kostkorrelasjon basert på ulike dimensjoner. Disse postene, små varmevekslere og ventilene er særlig usikre. Excel-arket viser metoder, korrelasjonssammenligning og åpne avklaringer per tagg.",
    "s",
)
streams = []
for u in case["process"]:
    n = u["name"]
    v = r[n]
    if "conditions" in v:
        streams.append((n, v))
    for k, s in v.items():
        if isinstance(s, dict) and "conditions" in s:
            streams.append((n + " / " + k, s))


def chunks(rows, maximum):
    count = ceil(len(rows) / maximum)
    size = ceil(len(rows) / count)
    return [rows[k : k + size] for k in range(0, len(rows), size)]


for i, rr in enumerate(chunks(streams, 33)):
    heading("VEDLEGG A   /   STRØMDATA", "Strømmer og utstyrsporter")
    para(
        "Tabell "
        + str(i + 1)
        + " av "
        + str(len(chunks(streams, 33)))
        + ". Alle "
        + str(len(streams))
        + " strøm- og portoppføringer med rapporterte totalbetingelser er med. En fysisk strøm kan opptre både under eget navn og som utstyrsport.",
        "s",
    )
    table(
        ["Strøm / port", "kg/h", "bara", "°C", "ρ, kg/m³"],
        [
            (
                n,
                fmt(mf(s), 2),
                fmt(val(s, "pressure")),
                fmt(val(s, "temperature"), 1),
                fmt(val(s, "density", "properties"), 2),
            )
            for n, s in rr
        ],
        [76, 33, 21, 18, 26],
        (1, 2, 3, 4),
        True,
    )
comp = [
    "methane",
    "ethane",
    "propane",
    "n-butane",
    "n-heptane",
    "nC10",
    "nC16",
    "water",
    "TEG",
]
for i, rr in enumerate(chunks(streams, 30)):
    heading("VEDLEGG B   /   SAMMENSETNING", "Komponentfordeling")
    para(
        "Tabell "
        + str(i + 1)
        + " av "
        + str(len(chunks(streams, 30)))
        + ". Total mol-% for hver oppføring. C4 og C7 er normalalkanene. Avrunding kan gi summer som avviker fra 100 %. Full presisjon og sammensetning per fase finnes i råresultatet.",
        "s",
    )
    table(
        ["Strøm / port", "C1", "C2", "C3", "C4", "C7", "C10", "C16", "H₂O", "TEG"],
        [(n, *[lim(pct(s, k)) for k in comp]) for n, s in rr],
        [48] + [14] * 9,
        tuple(range(1, 10)),
        True,
    )
for i, rr in enumerate(chunks(case["process"], 32)):
    heading("VEDLEGG C   /   MODELLREGISTER", "Utstyr og modellforbindelser")
    para(
        "Tabell "
        + str(i + 1)
        + " av "
        + str(len(chunks(case["process"], 32)))
        + ". Modellens objekter i definert rekkefølge. Navngitte fluider og resirkulasjonsutløp er oppgitt der forbindelsen er definert.",
        "s",
    )

    def connections(u):
        ports = u.get("inlets") or ([u["inlet"]] if "inlet" in u else [])
        info = ", ".join(str(p) for p in ports)
        if u.get("outlet"):
            info += " → " + str(u["outlet"])
        if u.get("fluidRef"):
            info += (" · " if info else "") + "fluid " + u["fluidRef"]
        return info or "Egen strømdefinisjon"

    table(
        ["Objekt", "Klasse", "Kobling / fluidreferanse"],
        [(u["name"], u["type"], connections(u)) for u in rr],
        [57, 40, 77],
        compact=True,
    )
heading("VEDLEGG D   /   SPORBARHET", "Tegninger og råresultater")
para(
    "De neste seks sidene er de redigerte flytskjemaene i A3 fra det samme driftspunktet. De er kontrollert på nytt med NeqSims strenge layoutkontroll. Hvert ark fikk 100 av 100 poeng, null feil og null advarsler."
)
source_pfd = root / "assets" / "approved-pfd.pdf"
doc = fitz.open(source_pfd)
names = [
    d.get("name")
    for d in ElementTree.parse(root / "assets" / "approved.drawio")
    .getroot()
    .findall("diagram")
]
table(
    ["Tegningsark", "Layout", "Feil", "Advarsler"],
    [(n, "PASS", 0, 0) for n in names],
    [102, 28, 20, 24],
    (2, 3),
)
sub("Data som følger rapporten")
para(
    "runProcess.json er det fullstendige svaret fra sluttkjøringen, med alle 74 modellobjekter, faseegenskaper, sammensetninger, utstyrsdata, dimensjoneringsrapport og kapasitetsrangering. process.json er modellinngangen. resultater.json inneholder de uavhengige balansene og kolonneprofilene. layoutkontroll.json dokumenterer kontrollen per tegningsark."
)
sub("Modell og bruksområde")
para(
    "Simulert 8. desember 2026 med NeqSim MCP over stdio, servertransport 3.30.0 og utviklingskode for prosess-JSON og SRK/CPA-overgang. Beregningen gjelder innstilte gass- og glykolmengder ved dette ene driftspunktet. Det er ikke oppgitt måledata for validering mot anleggsdrift."
)


def frame(c, d):
    w, h = A4
    c.setFillColor(colors.HexColor(teal))
    c.rect(20 * mm, h - 15 * mm, 17 * mm, 2, fill=1, stroke=0)
    c.setFont("Sans", 8)
    c.setFillColor(colors.HexColor(ink))
    c.drawString(41 * mm, h - 16 * mm, "NEQSIM    /    PROSESSIMULERING")
    c.setStrokeColor(colors.HexColor(line))
    c.line(20 * mm, 15 * mm, w - 16 * mm, 15 * mm)
    c.setFont("Sans", 7.2)
    c.drawString(
        20 * mm,
        10 * mm,
        "TEG / STAHL    ·    Syntetisk referansetilfelle    ·    08.12.2026",
    )
    c.drawRightString(w - 16 * mm, 10 * mm, str(d.page))


base = qa / "report-main.pdf"
d = SimpleDocTemplate(
    str(base),
    pagesize=A4,
    topMargin=23 * mm,
    bottomMargin=20 * mm,
    leftMargin=18 * mm,
    rightMargin=15 * mm,
    title="Prosessrapport – tretrinnsseparasjon og TEG-tørking",
    author="NeqSim",
)
d.build(story, onFirstPage=frame, onLaterPages=frame)
full = fitz.open(base)
headpages = len(full)
full.insert_pdf(doc)
for name, path, desc in [
    (
        "runProcess.json",
        qa / "report.json",
        "Fullstendig prosessresultat med fysisk dimensjonering",
    ),
    ("process.json", root / "TEG_Stahl_MCP.json", "Modellinngang"),
    ("resultater.json", qa / "metrics.json", "Uavhengige studieberegninger"),
    (
        "layoutkontroll.json",
        qa / "layout-review.json",
        "Layoutkontroll for seks A3-ark",
    ),
]:
    full.embfile_add(name, path.read_bytes(), filename=name, desc=desc)
book = []
for i, p in enumerate(full):
    if i < headpages:
        lines = p.get_text().splitlines()
        title = lines[3] if len(lines) > 4 else None
        if title:
            book.append([1, title, i + 1])
    else:
        book.append([1, names[i - headpages], i + 1])
for name, path in [
    ("Utstyrsliste.xlsx", qa / "equipment-list.xlsx"),
    ("Utstyrsliste.json", qa / "equipment-list.json"),
    ("MCP_utstyrsvalg.json", root / "equipment-options.json"),
]:
    full.embfile_add(name, path.read_bytes(), filename=name, desc=name)
if book:
    full.set_toc(book)
full.save(args.output, garbage=4, deflate=True)
full.close()
doc.close()
working.cleanup()
