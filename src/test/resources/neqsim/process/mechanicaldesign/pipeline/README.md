# Legacy calculator serialization fixture

`pipe-calculator-80dbffa.ser.b64` is a Base64-encoded Java serialization stream written by
the **unmodified upstream calculator**, compiled from NeqSim commit
`80dbffa146779c884f3eae8eb25a1d03198ba2a2`, source blob
`ffde7f72c4bb5224c2c8b9071ed3ddcb4f831487`.

It contains only a synthetic 24-inch X65 pipe: 10 MPa design pressure, 50 C design temperature,
15.9 mm nominal wall, zero corrosion allowance and 12 km length. The writer selected flange 900,
calculated submerged weight with 800 kg/m3 contents, cost and labor, requested 2 mm support
deflection, a U-loop at 45 K and a 0.5 m/s span case, and recorded an 8 MPa / 40 K restrained
stress case. The old cost method changed the earlier flange selection to 600 before writing;
600 is therefore the serialized value that the migration must preserve. The old binary did not serialize the contents/expansion/span inputs or activation
flags; it did serialize the stress and support cases.

`PipeDerivedResultFreshnessTest` reads this fixture with the current class and verifies that
unrecoverable optional snapshots are discarded, known input cases survive, and new calculations
remain fresh after setters. It does not emulate an old stream by writing the new class and
changing a version field. No project or user data is present.

`pipe-calculator-16cd5f2.ser.b64` was written by the unmodified quantity-refresh calculator from
commit `16cd5f29a6b6332ad0c7efd7fe62eaa7274cd25a`, source blob
`67cbb834b61bc7b0e9ce13472108fceba31634fd`. It uses the same synthetic geometry and load cases,
but lets the cost estimate select automatic onshore supports and the flange class. It also
requests external pressure and the old 18D bend estimate. This upstream version records the
contents/expansion/span cases and cost/labor request flags. The regression verifies that they
survive migration and follow changed inputs, while moving offshore drops automatic supports
and the unreviewed legacy bend estimate is discarded. Both fixtures were generated with JDK 21
from their exact upstream sources, compiled with `--release 8`.
