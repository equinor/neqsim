"""Pressure-driven UniSim writer helpers. All COM handles belong to the caller's case."""

import math


def _number(value, name, low=0, high=math.inf):
    value = float(value)
    if not math.isfinite(value) or not low <= value <= high:
        raise ValueError(f"{name} outside allowed range: {value}")
    return value


def _lookup(op):
    """Use the BackDoor Automation interface, including late-bound operations."""
    try:
        lookup = op.BackDoorVariable
    except AttributeError:
        import pythoncom
        from win32com.client import dynamic

        library, _ = op._oleobj_.GetTypeInfo().GetContainingTypeLib()
        for i in range(library.GetTypeInfoCount()):
            if library.GetDocumentation(i)[0].lower() == "backdoor":
                iid = library.GetTypeInfo(i).GetTypeAttr().iid
                dispatch = op._oleobj_.QueryInterface(iid, pythoncom.IID_IDispatch)
                lookup = dynamic.Dispatch(dispatch).BackDoorVariable
                break
        else:
            raise ValueError(
                "BackDoor interface not found in the installed type library"
            )
    return lookup


def backdoor_variable(op, moniker):
    """Resolve one operation-relative moniker to its live COM variable."""
    return _lookup(op)(moniker).Variable


def _write(lookup, moniker, value, unit=""):
    """Write a RealVariable by its operation-relative BackDoor moniker."""
    try:
        lookup(moniker).Variable.SetValue(value, unit)
    except Exception as exc:
        raise RuntimeError(f"UniSim refused {moniker} ({unit}): {exc}") from exc


def _ascending(values, name):
    if any(second <= first for first, second in zip(values, values[1:])):
        raise ValueError(f"{name} must be strictly increasing")


def add_pump_curves(op, *, speed_rpm, curves, speed_moniker, efficiency_moniker=None):
    """Write measured head and optional efficiency points to the R510 rating table.

    Each curve has speed_rpm, flow_m3h, head_m and optionally efficiency_percent.
    Supply the reference-speed and efficiency monikers from the installed pump
    datasheet, using {curve} and {point} for zero-based indices. Operating speed
    and reference speeds are independent specifications.
    """
    speed = _number(speed_rpm, "operating speed")
    rows = []
    if not curves:
        raise ValueError("at least one pump curve is required")
    for i, curve in enumerate(curves):
        rpm = _number(curve["speed_rpm"], "curve speed")
        if rpm == 0 or "{curve}" not in speed_moniker:
            raise ValueError(
                "positive reference speed and an indexed speed_moniker required"
            )
        flow = [_number(q, "flow") for q in curve["flow_m3h"]]
        head = [_number(h, "head") for h in curve["head_m"]]
        eff = curve.get("efficiency_percent")
        if len(flow) < 2 or len(head) != len(flow):
            raise ValueError(
                "each curve needs at least two paired flow and head points"
            )
        _ascending(flow, "pump flow")
        if eff is not None:
            eff = [_number(v, "efficiency", high=100) for v in eff]
            if (
                len(eff) != len(flow)
                or not efficiency_moniker
                or not all(
                    token in efficiency_moniker for token in ("{curve}", "{point}")
                )
            ):
                raise ValueError(
                    "efficiency needs paired points and an indexed efficiency_moniker"
                )
        rows.append((speed_moniker.format(curve=i), rpm, "rpm"))
        for j, (q, h) in enumerate(zip(flow, head)):
            prefix = f"PumpCurve.500.{i}:"
            rows.extend(
                [
                    (f"{prefix}LiqVolFlow.100.{j}", q, "m3/h"),
                    (f"{prefix}Length.100.{j}", h, "m"),
                ]
            )
            if eff is not None:
                rows.append((efficiency_moniker.format(curve=i, point=j), eff[j], "%"))
    lookup = _lookup(op)
    for name, value, unit in rows:
        _write(lookup, name, value, unit)
    _write(lookup, ":Frequency.500", speed, "rpm")
    _write(lookup, ":Boolean.509", 1)


def set_valve_cv(
    op,
    *,
    cv,
    opening_percent,
    cv_moniker,
    opening_moniker,
    table=(),
    table_selection=None,
):
    """Specify full US Cv, opening, and steady pressure drop from Cv and flow.

    For a tabulated characteristic give (opening %, capacity %) pairs plus the
    user-table selection moniker and value from this release's datasheet.
    """
    cv = _number(cv, "US Cv")
    if cv == 0:
        raise ValueError("full US Cv must be positive")
    opening = _number(opening_percent, "valve opening", high=100)
    rows = [
        (_number(x, "table opening", high=100), _number(y, "table Cv", high=100))
        for x, y in table
    ]
    if rows:
        _ascending([x for x, _ in rows], "valve opening")
        if len(rows) < 2 or not table_selection or len(table_selection) != 2:
            raise ValueError(
                "user table requires at least two points and table_selection"
            )
    lookup = _lookup(op)
    _write(lookup, cv_moniker, cv)
    _write(lookup, opening_moniker, opening, "%")
    for i, (x, y) in enumerate(rows):
        _write(lookup, f"ValveCurve.500:Percent.100.{i}", x, "%")
        _write(lookup, f"ValveCurve.500:Percent.101.{i}", y, "%")
    if rows:
        _write(lookup, table_selection[0], table_selection[1])
    _write(lookup, ":Selection.410", 1)


def add_pipe_rows(op, rows):
    """Configure pipe segment arrays in metres and installed fitting identifiers.

    A segment may carry insert_args from the installed InsertSegment signature
    (e.g. for a swage). Existing default rows are reused first.
    """
    if not rows:
        raise ValueError("pipe rows are empty")
    arrays = {
        member: []
        for member in (
            "SegmentLengthValue",
            "SegmentElevationChangeValue",
            "SegmentInnerDiamValue",
            "RoughnessValue",
            "SegmentFittingsValue",
        )
    }
    for row in rows:
        length = _number(row["length_m"], "length")
        dz = _number(row["elevation_change_m"], "elevation change", -length, length)
        diameter = _number(row["diameter_m"], "inside diameter")
        if diameter == 0:
            raise ValueError("inside diameter must be positive")
        arrays["SegmentLengthValue"].append(length)
        arrays["SegmentElevationChangeValue"].append(dz)
        arrays["SegmentInnerDiamValue"].append(diameter)
        arrays["RoughnessValue"].append(_number(row["roughness_m"], "roughness"))
        arrays["SegmentFittingsValue"].append(row["fitting"])
    current = len(op.SegmentLengthValue)
    if current > len(rows):
        raise ValueError("existing pipe has more rows than the specification")
    for i in range(current, len(rows)):
        op.InsertSegment(*rows[i].get("insert_args", [i]))
    for member, values in arrays.items():
        setattr(op, member, tuple(values))


def add_adjust(flowsheet, name, adjusted, target, target_value):
    """Create an Adjust with explicit COM variable references (including cell targets)."""
    op = flowsheet.Operations.Add(name, "adjust")
    op.AdjustedVariable = adjusted
    op.TargetVariable = target
    op.OptionalTargetValueObject = target_value
    return op


def set_sheet_cells(op, cells):
    """Set zero-based column/row cells in a spreadsheet while its solver is held.

    A formula uses the case's displayed units. For an export, the caller supplies
    its unspecific target and the link member exposed by the local type library.
    """
    for spec in cells:
        formula = spec.get("formula")
        sources = [key for key in ("formula", "value", "import") if key in spec]
        if len(sources) != 1:
            raise ValueError("specify exactly one cell value, formula or import")
        if "import" in spec and not spec.get("import_member"):
            raise ValueError("a spreadsheet import requires its COM link member")
        if formula is not None and not formula.startswith("="):
            raise ValueError("a formula must begin with '='")
        if "export" in spec and (formula is None or not spec.get("export_member")):
            raise ValueError(
                "spreadsheet export requires a formula and its COM link member"
            )
        cell = op.Cell(spec["column"], spec["row"])
        if "import" in spec:
            setattr(cell, spec["import_member"], spec["import"])
        elif formula is None:
            cell.CellValue = spec["value"]
        else:
            cell.CellText = formula
        if "export" in spec:
            setattr(cell, spec["export_member"], spec["export"])


def newton_flows(
    session,
    case,
    initial,
    write_flows,
    read_residuals,
    *,
    tolerance=1e-5,
    max_evaluations=100,
    seconds=120.0,
    diff_step=None,
):
    """Balance nonnegative branch flows against equally many pressure residuals.

    Each evaluation pauses the solver for all flow writes, releases it and then
    reads residuals. The final COM state corresponds to the returned flows.
    Tolerance is the maximum absolute residual in the caller's pressure units.
    """
    import numpy as np
    from scipy.optimize import least_squares

    initial = np.asarray(initial, dtype=float)
    if (
        initial.ndim != 1
        or not len(initial)
        or not np.isfinite(initial).all()
        or (initial < 0).any()
    ):
        raise ValueError("expected a vector of finite, nonnegative starting flows")
    if _number(tolerance, "residual tolerance") == 0 or max_evaluations < 1:
        raise ValueError("positive tolerance and evaluation budget required")
    if not case.Solver.CanSolve:
        raise ValueError("enable the solver before balancing branch flows")

    def residual(flows):
        with session.hold(case, seconds):
            write_flows(flows.copy())
        values = np.asarray(read_residuals(), dtype=float)
        if (
            values.shape != initial.shape
            or not np.isfinite(values).all()
            or (values == -32767).any()
        ):
            raise ValueError("expected one solved, finite pressure residual per branch")
        return values

    result = least_squares(
        residual,
        initial,
        bounds=(0, math.inf),
        method="dogbox",
        x_scale="jac",
        max_nfev=max_evaluations,
        diff_step=diff_step,
    )
    error = np.max(np.abs(residual(result.x)))
    if error > tolerance:
        raise RuntimeError(
            f"branch flow solve ended with maximum pressure residual {error:g}"
        )
    return result.x.tolist()
