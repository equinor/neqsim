# Subsea equipment design with 3D illustrations

Size the subsea equipment of a synthetic four-well tie-back with NeqSim and show the result
on 3D illustrations of the equipment it belongs to. Four 55 t/h wells produce through
horizontal Christmas trees and rigid M-shape jumpers into a four-slot manifold; an export
jumper, a PLET, a 4.2 km 10 in flowline and a lazy-wave flexible riser take the stream to an
FPSO in 350 m of water, and a control umbilical runs back to the drill centre.

![Field overview](figures/01_field_overview.png)

All input is synthetic. The pictures are illustrations with representative equipment shapes;
they are not engineering drawings.

## Run from the repository root

Use Java 17, the Maven wrapper, and Python with JPype1, NumPy and Matplotlib.

```sh
./mvnw -DskipTests compile
python examples/subsea-equipment-design/design.py
python examples/subsea-equipment-design/illustrate.py
```

`design.py` uses the checkout's compiled Java classes and writes
`target/subsea-equipment-design/design.json`. `illustrate.py` reads that file and writes the
pictures, an interactive `field_3d.html` viewer, a `field_3d.glb` model, the scene
specification and a manifest with a quality verdict per picture to
`target/subsea-equipment-design/figures/`.

The rendering is done by the community skill `neqsim-subsea-3d-illustration` from
[neqsim-community-skills](https://github.com/equinor/neqsim-community-skills). Install it
from a checkout, or set `NEQSIM_COMMUNITY_SKILLS` to the checkout:

```sh
pip install -e <neqsim-community-skills>/skills/subsea/subsea-3d-illustration
```

A full-size picture takes 10 to 20 seconds on one CPU core; the set takes about two minutes.
The pictures in `figures/` were written with
`illustrate.py --width 1280 --pictures-only --out examples/subsea-equipment-design/figures`.

## What NeqSim calculates

| Step | NeqSim class | Result used |
| --- | --- | --- |
| Wellstream | `SystemSrkEos`, `Stream` | 180 bara, 85 °C, 55 t/h per well |
| Christmas tree | `SubseaTree`, `SubseaTreeMechanicalDesign` | bore wall, test pressure, connector capacity, envelope, cost |
| Well and export jumpers | `SubseaJumper`, `SubseaJumperMechanicalDesign` | required wall thickness, hoop stress, unity check |
| Manifold | `SubseaManifold`, `SubseaManifoldMechanicalDesign` | header walls, structure size and weight, cost |
| PLET | `PLET`, `PLETMechanicalDesign` | hub wall, mudmat area, structure size, cost |
| Flowline | `PipeBeggsAndBrills` | pressure and temperature at the riser base |
| Riser | `FlexiblePipe`, `FlexiblePipeMechanicalDesign` | burst pressure, tensile capacity, minimum bend radius |
| Umbilical | `Umbilical`, `UmbilicalMechanicalDesign` | overall diameter, tube walls, top tension |

Results of the committed run (design pressure 310 bara, design temperature 110 °C):

| Item | Key results | Installed cost |
| --- | --- | --- |
| Christmas tree (each of 4) | 5.125 in bore, 25.4 mm bore wall, 465 bar test pressure, 5 x 3 m, 10.3 t | 35.2 MUSD |
| Well jumper (each of 4) | 6.625 in OD, 40 m, 12.9 mm required wall, unity check 0.56 | 2.9 MUSD |
| Manifold | 25 x 12 x 6 m, 720 t, 10 in header with 18.2 mm wall, 6 in test header with 12.1 mm wall | 64.3 MUSD |
| Export jumper | 10.75 in OD, 46 m, 18.8 mm required wall, unity check 0.98 | 3.6 MUSD |
| PLET | 6 x 4 x 3 m, 30.7 t, 31.1 mm hub wall, 16 m² mudmat | 4.7 MUSD |
| Flexible riser | 10 in lazy wave, 620 m, 463 bar burst requirement, 2.27 m minimum bend radius | 7.7 MUSD |
| Control umbilical | 87 mm OD, 4.6 km, 4 hydraulic + 2 chemical lines, 2 cables, fibre | 28.2 MUSD |

The manifold header leaves at 179.5 bara, the flowline loses 7.3 bar and cools the stream
from 85 to 79 °C, and the riser top sees 160 bara. The listed items add up to 261 MUSD; the
rigid flowline itself is not in that sum.

## The illustrations

The drill centre at true scale, with the jumper design data:

![Drill centre](figures/02_drill_centre_a.png)

Close-ups call out the main components and carry the NeqSim design data of that item:

![Manifold](figures/03_manifold_manifold_m_1.png)

![Christmas tree](figures/03_xmas_tree_xt_a_1.png)

![PLET](figures/03_plet_flowline_plet.png)

What the pictures take from NeqSim: the structure length, width and height of the manifold
and the PLET, the tree envelope, the number of slots and hubs, header and bore diameters,
jumper spans, rise and diameters, riser configuration and umbilical diameter. What they do
not take from NeqSim: the detailed shape of each item, which is a generic representation,
and the positions in the field, which `illustrate.py` lays out (each tree one jumper span
outside its manifold slot, the PLET one export-jumper span from the manifold).

The field overview is deliberately not to scale and says so in its caption: at true scale a
3 m tree in a 4 km field is smaller than a pixel. Drill-centre views and close-ups are at
true scale. `figures/illustrations.json` records the enlargement factors and the quality
check of every picture (all `PASS` in the committed run).

## Notes on the NeqSim API

- `SubseaManifold.getProductionStream()` is `null` until the manifold has run once. Run the
  gathering system first, then connect the export jumper; the manifold keeps publishing on
  that same stream object afterwards.
- The cost getters of the tree, jumper, manifold, riser and umbilical designs return zero
  until `calculateCostEstimate()` has been called after `calcDesign()`.
- `Umbilical.addHydraulicLine(name, innerDiameterMm, designPressureBar)` takes the name
  first.

`SubseaTiebackDesignExampleTest` runs the same equipment chain as a unit test.

## Limitations

- Screening-level sizing with NeqSim defaults for everything not set in `design.py`
  (materials, cost region, structure weights). The costs are NeqSim cost-curve estimates,
  not quotes.
- The wellstream pressure is given at the tree outlet; no reservoir, tubing or choke model
  is included. The flowline is horizontal with a constant seabed temperature and one overall
  heat-transfer coefficient.
- No flow-assurance check (hydrate, wax, slugging) and no on-bottom stability, free-span or
  riser dynamic analysis is made here.
- Jumper and riser shapes in the pictures are schematic curves, not analysis results.
