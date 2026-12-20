# Inspect a solved process offline

```sh
python devtools/neqsim_cli.py process-report process.json --out review --no-word --single-sheet --sheet-size A1 --colour
```

Single sheet overrides the packing limit and explicit partitions. A3, A2 and
A1 are landscape. If the layout cannot fit at readable size, remove
--single-sheet or use larger paper. The default remains automatic A3.
The first case supplies stream colour. Gas is orange, oil green and water
blue at 99% or above. Mixed or unknown lines retain the drawing ink.

Open flowsheet.html beside the PFD files. Choose pressure or temperature to
recolour paths. Hover a row to identify the stream, or click a path to find
its row. The page is an offline snapshot. Re-run after editing a model. SVG
and PNG sheets remain available if scripts are disabled.

For a layout, put the EquipmentList JSON object under equipment_register
in the study basis, or pass it as register to psr_diagrams.build_pfd.
Match unique tags or names and check the review status in geometry.json.
The layout.svg is an isometric projection of rectangular module envelopes
in metres with assumed positions, 2 m gaps and straight centreline routes.
Unknown sizes appear in unplaced. Actual nozzles, routing, maintenance
clearances and clash checks require a separate layout review.

Optionally set line_velocity_m_s in the basis (velocity in Python).
The table reports sqrt(4 Q / (π v)) in metres from actual m³/s.
This single target is a sensitivity assumption. Select commercial pipe
sizes and check pressure drop, erosion and multiphase hydraulics separately.
