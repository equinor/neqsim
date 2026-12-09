"""Read native COMPSALT saturation ratios from a solved NeqSim station."""

from math import isfinite, log10


def screen_station(tag, fluid, minerals, operations, *, qualification_gaps):
    """Return one row per requested mineral; pass the ThermodynamicOperations constructor.

    The caller checks assay coverage, model applicability, balances and reaction
    residuals before supplying an empty sequence of qualification gaps. Input is
    a solved flow-basis SystemInterface (e.g. stream.getFluid()).
    """
    if isinstance(minerals, str):
        raise TypeError("Pass mineral identifiers as a sequence")
    names = tuple(dict.fromkeys(minerals))
    if not names or any(
        not isinstance(name, str) or not name.strip() for name in names
    ):
        raise ValueError("Supply at least one nonempty COMPSALT mineral identifier")
    basis = {
        "station": tag,
        "temperature_C": None,
        "pressure_bara": None,
        "aqueous_water_kg_h": None,
    }

    def row(name, status, reason=None, ratio=None):
        return {
            **basis,
            "mineral": name,
            "status": status,
            "reason": reason,
            "SR": ratio,
            "SI": log10(ratio) if ratio is not None and ratio > 0 else None,
        }

    def all_rows(status, reason):
        return [row(name, status, reason) for name in names]

    if qualification_gaps:
        return all_rows("unqualified", "; ".join(qualification_gaps))
    if qualification_gaps is None:
        raise ValueError("Supply the findings of the station qualification checks")
    try:
        basis["temperature_C"] = float(fluid.getTemperature("C"))
        basis["pressure_bara"] = float(fluid.getPressure("bara"))
        if not all(isfinite(basis[key]) for key in ("temperature_C", "pressure_bara")):
            return all_rows("unqualified", "Nonfinite station conditions")
        if not fluid.hasPhaseType("aqueous"):
            return all_rows(
                "no_aqueous_phase", "No resolved aqueous phase at this station"
            )
        aqueous = fluid.getPhase("aqueous")
        water = float(aqueous.getComponent("water").getFlowRate("kg/hr"))
        if not isfinite(water) or water <= 0:
            return all_rows("unqualified", "Invalid aqueous solvent-water throughput")
        basis["aqueous_water_kg_h"] = water
        if (
            aqueous.hasComponent("MEG")
            and aqueous.getComponent("MEG").getNumberOfMolesInPhase() > 0
        ):
            return all_rows(
                "unqualified",
                "Native COMPSALT screen substitutes water for aqueous MEG",
            )
        probe = fluid.clone()
        op = operations(probe)
        op.checkScalePotential(probe.getPhaseNumberOfPhase("aqueous"))
        table = op.getResultTable()
        if table is None:
            return all_rows("unqualified", "No COMPSALT result table")
        ratios = {str(entry[0]): float(str(entry[1])) for entry in list(table)[1:]}
    except Exception as error:
        return all_rows("unqualified", str(error))

    rows = []
    for name in names:
        ratio = ratios.get(name)
        if ratio is None or not isfinite(ratio) or ratio < 0:
            rows.append(row(name, "unqualified", "No valid SR for this mineral"))
        else:
            status = "supersaturated" if ratio > 1.0 else "at_or_below_saturation"
            rows.append(row(name, status, ratio=ratio))
    return rows
