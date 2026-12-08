# TEG/Stahl process report, checked PFD and equipment list

This synthetic three-stage separation, recompression and glycol dehydration case has 74 model objects. The reference PDF includes a complete process and equipment report, one physical packed contactor, and six checked PFD sheets. All estimates use 2025 USD on a US Gulf Coast basis.

- [Process report and six PFD sheets (PDF)](reference/process-report.pdf)
- [Equipment, weight, cost and holds (Excel)](reference/equipment-list.xlsx)
- [Actual MCP result with HTML, data, editable drawing and strict layout results](reference/mcp-result.zip)
- [Equipment sizing coverage for all concrete NeqSim types](../../docs/process/mechanical_design/equipment-sizing-coverage.md)
- [Norwegian instructions for stdio and offline export](LES_MEG.md)

The three equilibrium stages in the input are estimated as one packed tower T-301. The reference design uses a 0.60 m HETP, 70% design flood fraction, 2.0 m combined end allowance and a 1.10 flow factor. The selected 0.80 m ID by 3.80 m tangent-to-tangent shell has a preliminary 22 mm wall and 2.27 t dry mass. The native minimum-wetting check leaves an open vendor/distribution action.

Use the ordinary server's `runProcess` flags to request the process and equipment register. The additional stdio example tool `runTegStahlReport` solves the case again, verifies the complete model and operating results, then returns the reviewed drawing only after checks on all six sheets. `assets/approved-pfd.pdf` is the corresponding six-page rendering. A changed operating point or drawing needs requalification.

With Python 3, ReportLab, PyMuPDF and DejaVu fonts installed, the report can be rendered without a running solver. The four supplementary energy values in [column-energy.json](reference/column-energy.json) come from the solved distillation-column API and external stream balances. The renderer checks the complete unit report against the approved model digest before using those values.

```sh
python render_report.py --result reference/mcp-result.zip --output report.pdf
```

To recheck the complete reference using only Python's standard library, unpack the archive and compare the full report and checked sheet results. The `check_case.py` helper independently recomputes the material and thermal balances from the process report. For live execution the stdio wrapper also requires the Python MCP 1.x SDK and a NeqSim MCP server containing this change. Examples are synthetic; installed prices are direct ISBL estimates.
