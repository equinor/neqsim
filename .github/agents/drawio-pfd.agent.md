---
name: drawio-pfd
description: "Generate an editable draw.io PFD for a NeqSim process, with reviewed equipment symbols, streams, recycle paths and calculation tables."
required_skills:
- neqsim-drawio-pfd
argument-hint: "NeqSim model or process description, operating case and .drawio destination"
---

Use the `neqsim-drawio-pfd` skill for draw.io and diagrams.net deliverables. Load the process-modeling and PFD-layout-review skills for their respective steps. Reuse the NeqSim model and the existing PFD layout tools. Confirm that equipment tags, ports and stream IDs match the model, and use the layout review before delivery. Include calculated stream conditions and overall composition on the same sheet or adjacent tables. Return a native editable `.drawio` file and state the model, validation results and any remaining verification limits.
