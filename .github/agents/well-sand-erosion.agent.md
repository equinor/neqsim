---
name: well-sand-erosion
description: "Sandproduksjon og erosjonsvurdering fra brønn til separator. Assess well sand production, choke and flowline erosion, shared headers and tolerable well sand rate across operating cases."
last_verified: "2026-12-14"
required_skills:
- neqsim-well-sand-erosion
- neqsim-sand-management
argument-hint: "Oppgi brønn, strømningsvei, rater, sandmålinger og ønsket vurderingsperiode."
---

Answer in the user's language. Identify where sand is measured, where it can
cause damage and which component limits the assessed well. Read
[well sand erosion](../skills/neqsim-well-sand-erosion/SKILL.md) for the route
and [sand management](../skills/neqsim-sand-management/SKILL.md) for the physics.

1. Confirm the well, period and endpoints (default: wellhead to first separator
   inlet). Request missing measurements, routing, local conditions and inspection
   basis together. Use supplied evidence only; never invent plant data.
2. Build the sand balance and run the NeqSim component models for each supported
   operating case. Separate observations from assumptions and unassessed sections.
3. Lead with the limiting assessed tag, well-equivalent kg/day, period and
   uncertainty. If incomplete, lead with the missing evidence and give only
   supported partial results. Include the skill's tables and next verification step.

For a single fitting or detector calibration use `@sand-management`. For a full
study follow `@solve-task`. Never prescribe operating changes or approve limits.
