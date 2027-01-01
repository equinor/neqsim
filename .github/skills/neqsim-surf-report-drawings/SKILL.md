---
name: neqsim-surf-report-drawings
version: "1.0.0"
description: "SURF drawing set, datasheets, registers and 20-chapter report contract: 15 deterministic A3 sheets (field plan, network schematic, functional process sheets, route profiles, riser, template/PLEM, jumper, umbilical, thermal cross-sections, installation, results, comparison, quantities), canonical dataset tokens, fail-closed validation and visual inspection. USE WHEN: SURF drawings or the SURF design report are requested, reviewed or extended."
last_verified: "2027-01-01"
requires:
  python_packages: [python-docx, matplotlib, pymupdf, pyyaml]
---

# SURF drawings and report

Library: `devtools/surf_draw.py` (plan map, symbols, tables), `surf_sheets_a.py` / `surf_sheets_b.py` (sheets), `surf_diagrams.py` (package),
`surf_report.py` (DOCX), `surf_validate.py` (gates), `surf_dataset.py` (canonical dataset and token resolver). It reuses the shared
`fa_draw.Sheet`/`Axes`, `psr_diagrams.kit` and `psr_report.ReportBuilder`; do not fork or edit those generic generators.

## Sheets (A3 landscape, title block, SVG + PNG + vector PDF)

DWG-01 field plan (overall + detail), 02 network schematic, 03/04 functional process sheets with operating overlay and omitted systems, 05/06 route
profiles (elevation, p, T, hydrate, erosion on one chainage), 07 riser configuration (**CONCEPT SCHEMATIC - GEOMETRY NOT ANALYZED**), 08 template/manifold/PLEM/PLET,
09 jumper details, 10 umbilical architecture + conceptual section, 11 thermal cross-sections (to scale, U on the bore area), 12 installation sequence,
13 design results, 14 concept comparison, 15 quantities/interfaces/drawing register.

Sheets scale with the layout: DWG-07 shares its width between all risers, DWG-08 between all PLEMs/PLETs (all structures receive full-size plan panels, two per sheet on DWG-08 and its numbered continuations; the drawing register and arrangement-coverage gate account for each), DWG-10 spaces any number of terminations, DWG-11 reduces the section scale for a second row, DWG-15 moves the count tables beside a long line register, and crowded labels are moved or merged (`surf_draw.place_clear`, `fit_list`). Measured 2027-01-01 on a synthetic field with four templates, 12 wells and three risers: nine sheets failed layout QA before, none after; the four-well example still passes. The title-block cell fits long titles using both SVG review and glyph-width estimates at no less than 2.2 mm, with an ellipsis if necessary; the layout spec retains the full titles. This does not qualify the separate flow-diagram structure gate.

DWG-03/04 node temperatures use the accepted native mixing result, an assigned well fluid,
a direction-matched single incoming pipe outlet or an explicitly specified source boundary.
The node record identifies the provenance as `temperature_source`; unknown or legacy temperatures
without provenance are shown as n/a. Regenerate pre-1.1 cached runs/datasets for this evidence.
Do not infer a multi-inlet mixture temperature from arithmetic averages or node guesses.

Omit DWG-10 without renumbering when no umbilical is specified. On DWG-01, verify that dotted umbilical links connect the host to each distinct termination location. Those links show functional reach only because the specification does not define a route or branch topology. Check the bypass lanes on DWG-02/03/04 for parallel lines that cross intermediate columns; verify every tag and flow label remains readable.

Rules: every number is bound to the dataset or a registered input; every sheet states scale or NOT TO SCALE; checker/approver stay
`not assigned`; schematic envelopes are never vendor GAs; absent geometry is labelled synthetic or schematic, never invented (no surveyed accuracy, clearances, ROV access, bends, tolerances).

## Visual gate (mandatory)

Use `neqsim pfd-check` on the DWG-02/03/04 SVGs and arrangement sheets (skill `neqsim-pfd-layout-review`, agent `pfd-layout-review`).
The network SVG groups expose the drawn symbols, flow paths and arrowheads. Check that forward
branches meet each symbol at separate schematic ports and that unlabelled bypasses use clear lanes. Resolve the independent findings before issue even if the drawing package QA passes.

Render and look at **every** PNG at intended size: clipped text, overlaps, illegible labels, crossing lines, wrong arrows, blank views, misleading geometry. Automated QA
(`layout_spec.json`: bounds, overlaps, minimum text 2.2 mm) is necessary, not sufficient. Fix the sheet code or the input and re-render; never hide a finding.

## Report (DOCX + PDF where Word is available)

20 chapters (executive summary ... appendices) with a coverage table, discipline/requirement matrix, numbered captions, lists of figures and tables, landscape drawing appendix.
Tokens: `[[ds:path|fmt|unit=..]]` and `[[fact:key]]`. Unresolved tokens, unit mismatches and invalid-value markers fail validation.
Every conclusion states its evidence and its remaining dependency; discuss each principal figure and table; justify non-applicable disciplines instead of padding.

## Validation gates (`validation_report.md`)

Inputs, convergence and fallback, hand checks, mesh sensitivity, cooldown RK4, dimensions, reconciliation of register/design basis/cost, feasibility-before-cost,
structural status, standards (no conformity claim), drawing layout/assets/title block/files, document tokens/sections/captions/dataset hash/PDF. FAIL -> `NOT_READY`; open evidence
-> `SCREENING`; the label `REVIEWED` is never assigned by software.

## Pitfalls

- 3D views of the SURF layout (templates with trees, PLET/PLEM, manifold, jumpers, flowline field joints, riser base/SSIV, umbilical) come from `neqsim-asset-scene` (`asset_scene.subsea`), not from these A3 sheets. Follow its source-register rule: every drawn element is SOURCED, DERIVED or ASSUMED, and assumed items carry the label `antatt/skjematisk` in the figure; document the facts (slot and template positions, line lengths) from the design basis with document number, revision and page.
- Diagram text must be at least 7 pt at the width it has in the report; split a dense figure instead of shrinking the text.
- Plan panels with an extreme aspect ratio need a strip plus a detail panel at a stated scale.
- Keep labels at least 2.2 mm high; shorten with `surf_draw.fit` instead of shrinking below the minimum.
- The Word PDF export needs Word; without it the report is DOCX only and the check warns (use `--no-word`).
- Keep the words "NaN" and "None" out of validation-table wording; the document check scans the text for them.
