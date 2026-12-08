"""Pressure-driven UniSim writer helpers. All COM handles belong to the caller's case.

The defaults below were measured on UniSim Design R510 through COM on
5 December 2026 (issue #5533). Other releases may number variables differently;
check them with ``unisim_names`` and pass the override arguments.

* Pump curves and valve characteristic tables cannot be created through the
  BackDoor: a pump starts with no curve and a table row that does not exist yet
  refuses writes. Both are written into the operation XML
  (``ProvideXMLForOperation``/``ApplyXMLForOperation``) and read back, because
  ``ApplyXMLForOperation`` returns False even when it succeeds.
* UniSim solves a pump on curves only when its outlet pressure and, for curves
  with efficiency, its efficiency are not specified. An operating speed is
  accepted only after "Use Curves" is on and leaves a single-curve pump unsolved.
* Pipe fitting types cannot be set through COM (typed and BackDoor writes are
  ignored, editing the segment type in the XML ends the server), and the
  equivalent length of a pipe row is accepted but does not change its pressure
  drop. Fittings are therefore added to the friction length of their row.
* A pipe segment without an energy stream stays unsolved; an adiabatic pipe
  gets one with zero duty.
"""

import math
import xml.etree.ElementTree as ET

#: ``ProvideXMLForOperation``/``ApplyXMLForOperation`` flag that includes curves.
XML_FLAGS = 8
#: Missing value returned by UniSim.
EMPTY = -32767.0

PUMP_USE_CURVES = ":Boolean.509"
PUMP_OPERATING_SPEED = ":Frequency.500"
PUMP_CURVES = "PumpCurve.500.[]"
PUMP_CURVE = "PumpCurve.500.{curve}:{field}"

VALVE_CV = ":ExtraData.501"
VALVE_OPENING = ":Percent.500"
VALVE_CHARACTERISTIC = ":Selection.500"
VALVE_USER_TABLE = 3
VALVE_TABLE = "ValveCurve.500.0:{field}.[]"
VALVE_DP_FROM_CV = ":Selection.410"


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


def _values(lookup, moniker, unit=""):
    """Read a BackDoor array without UniSim's trailing empty slot."""
    variable = lookup(moniker).Variable
    values = list(variable.GetValues(unit) if unit else variable.Values)
    while values and values[-1] == EMPTY:
        values.pop()
    return values


def _ascending(values, name):
    if any(second <= first for first, second in zip(values, values[1:])):
        raise ValueError(f"{name} must be strictly increasing")


def _close(actual, expected, tolerance=1e-6):
    return len(actual) == len(expected) and all(
        abs(a - e) <= tolerance * max(1.0, abs(e)) for a, e in zip(actual, expected)
    )


def _param(tag, owner, value, value_type="Real", moniker=None):
    """One ``Param`` element in the layout UniSim writes for operation XML."""
    element = ET.Element(tag, owner, Type="Param")
    ET.SubElement(element, "Value").text = (
        repr(float(value)) if value_type == "Real" else str(value)
    )
    ET.SubElement(element, "ValueType").text = value_type
    if moniker:
        ET.SubElement(element, "Moniker").text = moniker
    ET.SubElement(element, "Status").text = "Specified"
    return element


def _apply_operation_xml(case, name, edit):
    """Edit the operation's own XML in place and apply it to the case."""
    root = ET.fromstring(str(case.ProvideXMLForOperation(name, XML_FLAGS)))
    edit(root)
    case.ApplyXMLForOperation(name, XML_FLAGS, ET.tostring(root, encoding="unicode"))


def _operation_case(op, case):
    return case if case is not None else op.SimulationCase


def _release(variable):
    """Erase a specified value so UniSim calculates it."""
    try:
        variable.Erase()
    except Exception as exc:
        raise RuntimeError(f"UniSim refused to release a specification: {exc}") from exc


def _release_outlet_pressure(op):
    product = op.ProductStream
    if product is not None:
        _release(product.Pressure)


def _pump_curve_element(owner, number, curve):
    pc = ET.Element("PumpCurve", owner, Type="ParamSet")
    pc.append(_param("PumpCurveName", owner, f"PumpCurve-{number}", "Text"))
    pc.append(_param("Number", owner, number))
    pc.append(
        _param(
            "PumpCurvePlotMe", owner, "True", "Boolean", f":Boolean.540.{number - 1}"
        )
    )
    pc.append(
        _param(
            "PumpSpeed",
            owner,
            curve["speed_rpm"] / 60.0,
            moniker=":NoLimitFrequency.100",
        )
    )
    pc.append(_param("PumpCurveHeadUnits", owner, "m", "Text", ":Units.101"))
    pc.append(_param("PumpCurveFlowUnits", owner, "m3/h", "Text", ":Units.100"))
    efficiency = curve["efficiency_percent"]
    for j, (q, h) in enumerate(zip(curve["flow_m3h"], curve["head_m"])):
        point = ET.SubElement(pc, "PumpCurveDataPoint", owner, Type="ParamSet")
        point.append(_param("Number", owner, j + 1))
        # XML values are internal SI units; the unit fields only set the display.
        point.append(
            _param("PumpCurveFlow", owner, q / 3600.0, moniker=f":LiqVolFlow.100.{j}")
        )
        point.append(_param("PumpCurveHead", owner, h, moniker=f":Head.100.{j}"))
        if efficiency is not None:
            point.append(
                _param(
                    "PumpCurveEfficiency",
                    owner,
                    efficiency[j],
                    moniker=f":ExtraData.100.{j}",
                )
            )
    return pc


def _check_pump_curves(op, lookup, curves):
    """Compare the curves UniSim holds, which it orders by speed, with the request."""
    count = len(lookup(PUMP_CURVES).Variable.Values)
    stored = {}
    for k in range(count):
        field = lambda name: PUMP_CURVE.format(curve=k, field=name)  # noqa: E731
        rpm = lookup(field("Frequency.100")).Variable.GetValue("rpm")
        stored[round(rpm, 6)] = (
            _values(lookup, field("LiqVolFlow.100.[]"), "m3/h"),
            _values(lookup, field("Length.100.[]"), "m"),
            _values(lookup, field("ExtraData.100.[]")),
        )
    for curve in curves:
        flow, head, efficiency = stored.get(round(curve["speed_rpm"], 6), ([], [], []))
        expected = curve["efficiency_percent"]
        if (
            count != len(curves)
            or not _close(flow, curve["flow_m3h"])
            or not _close(head, curve["head_m"])
            or (expected is not None and not _close(efficiency, expected))
        ):
            raise RuntimeError(
                f"UniSim did not keep the pump curves of {op.name}: "
                f"requested {len(curves)}, read back {stored}"
            )


def add_pump_curves(op, *, curves, speed_rpm=None, case=None, release_specs=True):
    """Replace the rating curves of a pump and let UniSim solve it on them.

    Each curve has speed_rpm, flow_m3h (strictly increasing), head_m and
    optionally efficiency_percent; give efficiency for all curves or none.
    The curves are written through the operation XML and verified by reading
    them back. ``speed_rpm`` is the operating speed and needs at least two
    curves. With ``release_specs`` the outlet pressure, and with efficiency
    curves the efficiency, are unspecified so that the curves determine them.
    Run it while the solver is held.
    """
    if not curves:
        raise ValueError("at least one pump curve is required")
    prepared = []
    for curve in curves:
        rpm = _number(curve["speed_rpm"], "curve speed")
        flow = [_number(q, "flow") for q in curve["flow_m3h"]]
        head = [_number(h, "head") for h in curve["head_m"]]
        eff = curve.get("efficiency_percent")
        if rpm == 0:
            raise ValueError("curve reference speed must be positive")
        if len(flow) < 2 or len(head) != len(flow):
            raise ValueError(
                "each curve needs at least two paired flow and head points"
            )
        _ascending(flow, "pump flow")
        if eff is not None:
            eff = [_number(v, "efficiency", high=100) for v in eff]
            if len(eff) != len(flow):
                raise ValueError("efficiency needs one value per flow point")
        prepared.append(
            {
                "speed_rpm": rpm,
                "flow_m3h": flow,
                "head_m": head,
                "efficiency_percent": eff,
            }
        )
    if len({c["speed_rpm"] for c in prepared}) != len(prepared):
        raise ValueError("pump curves need distinct reference speeds")
    with_efficiency = {c["efficiency_percent"] is not None for c in prepared}
    if len(with_efficiency) != 1:
        raise ValueError("give efficiency_percent for every curve or for none")
    if speed_rpm is not None:
        speed_rpm = _number(speed_rpm, "operating speed")
        if len(prepared) < 2:
            raise ValueError(
                "an operating speed needs at least two curves; UniSim leaves a "
                "single-curve pump with a speed unsolved"
            )

    name = str(op.name)
    owner = {"OwnerType": "PumpOpObject", "OwnerName": name}

    def edit(root):
        data = root.find(".//PumpCurveData")
        if data is None:
            raise RuntimeError(f"operation XML of {name} has no PumpCurveData")
        for old in data.findall("PumpCurve"):
            data.remove(old)
        for number, curve in enumerate(prepared, start=1):
            data.append(_pump_curve_element(owner, number, curve))

    _apply_operation_xml(_operation_case(op, case), name, edit)
    lookup = _lookup(op)
    _check_pump_curves(op, lookup, prepared)
    _write(lookup, PUMP_USE_CURVES, 1)
    if release_specs:
        _release_outlet_pressure(op)
        if with_efficiency == {True}:
            _release(op.AdiabaticEfficiency)
    if speed_rpm is not None:
        _write(lookup, PUMP_OPERATING_SPEED, speed_rpm, "rpm")


def _valve_point(owner, number, opening, capacity):
    point = ET.Element("ValveCurveDataPoint", owner, Type="ParamSet")
    point.append(_param("Number", owner, number))
    point.append(
        _param("ValveCurveLift", owner, opening, moniker=f":Percent.100.{number - 1}")
    )
    point.append(
        _param("ValveCurveFlow", owner, capacity, moniker=f":Percent.101.{number - 1}")
    )
    return point


def set_valve_cv(
    op,
    *,
    cv,
    opening_percent,
    table=(),
    case=None,
    release_outlet_pressure=True,
    cv_moniker=VALVE_CV,
    opening_moniker=VALVE_OPENING,
):
    """Specify full US Cv and opening; steady pressure drop follows from Cv and flow.

    Without ``table`` the valve keeps its characteristic (linear by default).
    ``table`` holds (opening %, capacity %) pairs from 0 to 100 % opening with
    non-decreasing capacity; it becomes a user table written through the
    operation XML and verified by reading it back. With
    ``release_outlet_pressure`` the product pressure is unspecified so the Cv
    determines it. Run it while the solver is held.
    """
    cv = _number(cv, "US Cv")
    if cv == 0:
        raise ValueError("full US Cv must be positive")
    opening = _number(opening_percent, "valve opening", high=100)
    rows = [
        (_number(x, "table opening", high=100), _number(y, "table capacity", high=100))
        for x, y in table
    ]
    if rows:
        if len(rows) < 2 or rows[0][0] != 0 or rows[-1][0] != 100:
            raise ValueError("a valve table needs rows from 0 to 100 % opening")
        _ascending([x for x, _ in rows], "valve opening")
        if any(b < a for (_, a), (_, b) in zip(rows, rows[1:])):
            raise ValueError("valve table capacity must not decrease")
    lookup = _lookup(op)
    _write(lookup, cv_moniker, cv)
    _write(lookup, opening_moniker, opening, "%")
    if rows:
        name = str(op.name)
        owner = {"OwnerType": "ValveOpObject", "OwnerName": name}
        _write(lookup, VALVE_CHARACTERISTIC, VALVE_USER_TABLE)

        def edit(root):
            data = root.find(".//ValveCharacteristicsTable")
            if data is None:
                raise RuntimeError(f"operation XML of {name} has no user table")
            for old in list(data):
                data.remove(old)
            for number, (x, y) in enumerate(rows, start=1):
                data.append(_valve_point(owner, number, x, y))

        _apply_operation_xml(_operation_case(op, case), name, edit)
        lifts = _values(lookup, VALVE_TABLE.format(field="Percent.100"))
        capacities = _values(lookup, VALVE_TABLE.format(field="Percent.101"))
        if not (
            _close(lifts, [x for x, _ in rows])
            and _close(capacities, [y for _, y in rows])
        ):
            raise RuntimeError(
                f"UniSim did not keep the valve table of {name}: {lifts} {capacities}"
            )
    _write(lookup, VALVE_DP_FROM_CV, 1)
    if release_outlet_pressure:
        _release_outlet_pressure(op)


def _adiabatic(op):
    """Give the pipe a zero-duty energy stream; without one it stays unsolved."""
    try:
        stream = op.EnergyStream
    except Exception:  # noqa: BLE001 - R510 raises E_FAIL when none is attached
        stream = None
    if stream is None:
        stream = op.Flowsheet.EnergyStreams.Add(f"{op.name}_duty")
        op.EnergyStream = stream
    stream.HeatFlow.SetValue(0.0, "kW")


def add_pipe_rows(op, rows, *, adiabatic=True):
    """Configure pipe rows in metres; fittings add their equivalent length.

    Each row has length_m, signed elevation_change_m (at most the length),
    diameter_m, roughness_m and optionally equivalent_length_m, e.g. the
    Crane (L/D) of its fittings times the diameter. UniSim R510 offers no COM
    route to its fitting types, so the equivalent length is added to the
    friction length of the row; the elevation change is unaffected. Existing
    default rows are reused first. With ``adiabatic`` the pipe gets a
    zero-duty energy stream when it has none and an existing one is set to
    zero duty.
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
        )
    }
    for row in rows:
        if "fitting" in row or "insert_args" in row:
            raise ValueError(
                "UniSim R510 has no COM route to pipe fitting types; give "
                "equivalent_length_m for the fittings of a row instead"
            )
        length = _number(row["length_m"], "length")
        dz = _number(row["elevation_change_m"], "elevation change", -length, length)
        diameter = _number(row["diameter_m"], "inside diameter")
        if diameter == 0:
            raise ValueError("inside diameter must be positive")
        extra = _number(row.get("equivalent_length_m", 0), "equivalent length")
        arrays["SegmentLengthValue"].append(length + extra)
        arrays["SegmentElevationChangeValue"].append(dz)
        arrays["SegmentInnerDiamValue"].append(diameter)
        arrays["RoughnessValue"].append(_number(row["roughness_m"], "roughness"))
    current = len(op.SegmentLengthValue)
    if current > len(rows):
        raise ValueError("existing pipe has more rows than the specification")
    for i in range(current, len(rows)):
        op.InsertSegment(i)
    for member, values in arrays.items():
        setattr(op, member, tuple(values))
    if adiabatic:
        _adiabatic(op)


def add_adjust(flowsheet, name, adjusted, target, target_value, unit=""):
    """Create an Adjust that varies ``adjusted`` until ``target`` meets its value.

    ``target`` is a COM variable or a spreadsheet cell (its ``CellVariable`` is
    used; R510 rejects the cell object itself). A numeric ``target_value`` in
    ``unit`` is the specified target. Any other ``target_value`` is passed as
    the matching object, which R510 accepts only as a stream or operation that
    differs from the target's owner, not as a variable or cell.
    """
    op = flowsheet.Operations.Add(name, "adjust")
    op.AdjustedVariable = adjusted
    cell_variable = getattr(target, "CellVariable", None)
    op.TargetVariable = target if cell_variable is None else cell_variable
    if isinstance(target_value, (int, float)):
        op.TargetValue.SetValue(_number(target_value, "target value", -math.inf), unit)
    else:
        op.OptionalTargetValueObject = target_value
    return op


def set_sheet_cells(op, cells):
    """Set zero-based column/row cells in a spreadsheet while its solver is held.

    A formula uses the case's displayed units (kPa for pressure in the default
    SI set). An import links a variable into the cell; an export writes a formula
    result to a variable that has no specification (a specified or calculated
    one stops the solver with an inconsistency). ``import_member`` and
    ``export_member`` default to the R510 ``ImportedVariable`` and
    ``ExportedVariable`` members.
    """
    for spec in cells:
        formula = spec.get("formula")
        sources = [key for key in ("formula", "value", "import") if key in spec]
        if len(sources) != 1:
            raise ValueError("specify exactly one cell value, formula or import")
        if formula is not None and not formula.startswith("="):
            raise ValueError("a formula must begin with '='")
        if "export" in spec and formula is None:
            raise ValueError("a spreadsheet export requires a formula")
        cell = op.Cell(spec["column"], spec["row"])
        if "import" in spec:
            setattr(cell, spec.get("import_member", "ImportedVariable"), spec["import"])
        elif formula is None:
            cell.CellValue = spec["value"]
        else:
            cell.CellText = formula
        if "export" in spec:
            setattr(cell, spec.get("export_member", "ExportedVariable"), spec["export"])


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
