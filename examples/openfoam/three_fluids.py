"""Extend the unmeshed Foundation 13 bubble column with an immiscible oil."""

import re
import sys
from pathlib import Path


def extend(case):
    """Reuse tutorial closures for all pairs as numerical fixtures, without fitting."""
    constant = case / "constant"
    for name in ("phaseProperties", "heatTransfer", "momentumTransfer"):
        path = constant / name
        text = path.read_text()
        # Duplicate each original air/water interaction in both new pairs.
        # Match only flat model blocks, leaving the surrounding groups intact.
        pair = r"(?m)^ *\b(?:air_\w*water|water_\w*air)\s*\{[^{}]*\}"

        def pairs(match):
            block = match[0]
            return "\n".join(
                (block, block.replace("water", "oil"), block.replace("air", "oil"))
            )

        text, count = re.subn(pair, pairs, text)
        if (
            count
            != {"phaseProperties": 1, "heatTransfer": 2, "momentumTransfer": 5}[name]
        ):
            raise ValueError(f"Review tutorial interactions in {name}")
        text = re.sub(
            r"(?m)^.*ContinuousAlpha\.water.*;$",
            lambda m: m[0] + "\n" + m[0].replace(".water", ".oil"),
            text,
        )
        if name == "phaseProperties":
            text, count = re.subn(
                r"phases\s+\(air water\)", "phases (air oil water)", text
            )
            if count != 1:
                raise ValueError("Unexpected tutorial phases")
            start = text.index("\nwater\n")
            end = text.index("\n}", start) + 2
            text = text[:end] + text[start:end].replace("water", "oil") + text[end:]
        path.write_text(text)

    for name in ("constant/momentumTransport", "0/U", "0/T", "0/alpha"):
        water = case / (name + ".water")
        # Foundation 13 setFields reads alpha.<phase>.orig before creating
        # the initial fields. Keep the same naming convention for the oil.
        if name == "0/alpha" and not water.exists():
            water = water.with_suffix(".water.orig")
        oil = water.read_text().replace(".water", ".oil")
        if name == "0/T":
            oil = re.sub(
                r"internalField\s+uniform [^;]+;", "internalField uniform 305;", oil
            )
        if name == "0/alpha":
            # Split the 0.5 water inlet into 0.48 water and 0.02 oil.
            if "uniform 0.5;" not in oil:
                raise ValueError("Unexpected inlet fractions")
            water.write_text(water.read_text().replace("uniform 0.5;", "uniform 0.48;"))
            oil = oil.replace("uniform 0.5;", "uniform 0.02;")
            oil = re.sub(
                r"internalField\s+uniform 1;", "internalField uniform 0.02;", oil
            )
        water.with_name(water.name.replace(".water", ".oil")).write_text(oil)

    path = case / "system/setFieldsDict"
    text = path.read_text()
    for before, after in (("0.95", "0.94"), ("0.05", "0.04")):
        text, count = re.subn(
            r"(alpha\.\w+\s+)" + re.escape(before) + ";", r"\g<1>" + after + ";", text
        )
        if count != 2:
            raise ValueError("Unexpected initial fractions")
    path.write_text(
        re.sub(r"(alpha\.water\s+[^;]+;)", r"\1\n        alpha.oil 0.02;", text)
    )


if __name__ == "__main__":
    extend(Path(sys.argv[1]))
