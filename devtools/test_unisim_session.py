"""UniSim session guard and writer specification logic, on fake COM objects.

No UniSim, pywin32 or Windows needed: process listing, dispatch, the pop-up
watchdog and process termination are injected.
"""

import os
import stat
import sys
import time

import pytest

sys.path.insert(0, os.path.dirname(__file__))

from unisim_session import (
    UniSimSession,
    UniSimSessionError,
    UniSimTimeout,
    inconsistent_scan,
)
from unisim_writer import ParsedUnit, UniSimWriter

DENIED = Exception("(-2147024891, 'Access is denied.', None, None)")


# ------------------------------------------------------------------ fake COM
class Var:
    def __init__(self, inconsistent=False):
        self.IsInconsistent = inconsistent
        self.erased, self.set_to = False, None

    def SetValue(self, value, unit=None):
        self.set_to = (value, unit)

    def Erase(self):
        self.erased = True


class Stream:
    def __init__(self, name, inconsistent=()):
        self.name = name
        for attr in ("MassFlow", "Pressure", "Temperature"):
            setattr(self, attr, Var(attr in inconsistent))


class Coll:
    def __init__(self, items=(), make=None):
        self.items, self.make = list(items), make

    @property
    def Count(self):
        return len(self.items)

    def Item(self, i):
        return self.items[i]

    def Add(self, *args):
        item = self.make(*args)
        self.items.append(item)
        return item

    def Remove(self, i):
        del self.items[i]


class Solver:
    def __init__(self):
        self.CanSolve, self.IsSolving = False, False


class Flowsheet:
    def __init__(self, streams=(), ops=(), subs=()):
        self.MaterialStreams = Coll(streams, make=lambda name: Stream(name))
        self.Operations, self.Flowsheets = Coll(ops), Coll(subs)
        self.name = "Main"


class Case:
    def __init__(self, path=None):
        self.path, self.Solver, self.Flowsheet, self.closed_with = (
            path,
            Solver(),
            Flowsheet(),
            None,
        )

    def Close(self, save):
        self.closed_with = save


class App:
    def __init__(self):
        self.Visible, self.quit, self.opened = None, False, []
        app = self

        class Cases:
            def Open(self, path):
                app.opened.append(Case(path))
                return app.opened[-1]

            def Add(self):
                app.opened.append(Case())
                return app.opened[-1]

        self.SimulationCases = Cases()

    def Quit(self):
        self.quit = True


class Watchdog:
    def __init__(self, pids):
        self.pids, self.events = pids, [
            {
                "title": "UniSim",
                "text": "Efficiency above 100 %",
                "action": "pressed ok",
            }
        ]

    def since(self, mark):
        return self.events[mark:]

    def stop(self):
        pass


def make_session(pid_sets, **kw):
    app, killed, seq = App(), [], iter(pid_sets)
    last = [pid_sets[-1]]

    def pids():
        last[0] = next(seq, last[0])
        return last[0]

    session = UniSimSession(
        _dispatch=lambda: app,
        _pids=pids,
        _watchdog=Watchdog,
        _kill=killed.append,
        _sleep=lambda s: None,
        **kw
    )
    return session, app, killed


# ------------------------------------------------------------------ session
def test_running_unisim_is_refused_without_being_dispatched():
    session, app, killed = make_session([{11}], wait_closing_s=0.1, poll_closing_s=0.05)
    with pytest.raises(UniSimSessionError, match="already running"):
        session.start()
    assert app.Visible is None and not app.quit and killed == []


def test_unclear_ownership_after_dispatch_is_refused():
    session, app, killed = make_session([set(), {42, 43}])
    with pytest.raises(UniSimSessionError, match="expected one UniSim"):
        session.start()
    assert not app.quit and killed == []


def test_copy_is_opened_closed_without_saving_and_only_own_pid_ended(tmp_path):
    source = tmp_path / "plant.usc"
    source.write_bytes(b"case")
    os.chmod(source, stat.S_IREAD)
    session, app, killed = make_session([set(), {42}])
    try:
        with session:
            case = session.open_copy(source)
            copy = case.path
            assert copy != str(source.resolve())
            assert os.access(copy, os.W_OK)
            session.close_case(case)
            assert case.closed_with is False
    finally:
        os.chmod(source, stat.S_IWRITE | stat.S_IREAD)
    assert app.quit and killed == [42]
    assert session.report["sources_unchanged"] is True
    assert session.report["popups"][0]["text"] == "Efficiency above 100 %"
    assert not os.path.exists(copy)


def test_changed_source_is_reported(tmp_path):
    source = tmp_path / "plant.usc"
    source.write_bytes(b"case")
    session, _, _ = make_session([set(), {42}])
    with session:
        case = session.open_copy(source)
        source.write_bytes(b"changed")
        with pytest.raises(UniSimSessionError, match="source model changed"):
            session.close_case(case)


def test_limit_ends_own_process_and_raises_once():
    session, _, killed = make_session([set(), {42}])
    session.start()
    with pytest.raises(UniSimTimeout, match="slow step exceeded"):
        with session.limit(0.05, "slow step"):
            time.sleep(0.3)
    assert killed[0] == 42
    session.close()  # the timeout was already raised once


def test_close_survives_a_dead_com_proxy():
    session, app, killed = make_session([set(), {42}])
    session.start()

    class DeadApp(App):
        @property
        def Quit(self):  # on a dead proxy the lookup itself fails
            raise Exception("The RPC server is unavailable.")

    app.__class__ = DeadApp
    session.close()
    assert killed == [42] and session.app is None and session.watchdog is None


def test_watchdog_never_presses_yes_and_only_sees_own_dialogs(monkeypatch):
    import types

    import unisim_session

    # hwnd: (class, text, pid, children)
    windows = {
        1: ("#32770", "Save?", 42, [11, 12]),
        11: ("Button", "&Yes", 42, []),
        12: ("Button", "&No", 42, []),
        2: ("#32770", "Other", 99, [21]),
        21: ("Button", "OK", 99, []),
        3: ("#32770", "Overwrite?", 42, [31]),
        31: ("Button", "Yes", 42, []),
    }
    posted = []
    gui = types.SimpleNamespace(
        EnumWindows=lambda cb, acc: [cb(h, acc) for h in (1, 2, 3)],
        EnumChildWindows=lambda h, cb, acc: [cb(c, acc) for c in windows[h][3]],
        IsWindowVisible=lambda h: True,
        GetClassName=lambda h: windows[h][0],
        GetWindowText=lambda h: windows[h][1],
        PostMessage=lambda h, msg, *a: posted.append((h, msg)),
    )
    monkeypatch.setitem(sys.modules, "win32gui", gui)
    monkeypatch.setitem(
        sys.modules,
        "win32con",
        types.SimpleNamespace(BM_CLICK="click", WM_CLOSE="close"),
    )
    monkeypatch.setitem(
        sys.modules,
        "win32process",
        types.SimpleNamespace(GetWindowThreadProcessId=lambda h: (0, windows[h][2])),
    )
    assert unisim_session._dialogs({42}) == [1, 3]
    assert unisim_session.dismiss(1)["action"] == "pressed no"
    assert unisim_session.dismiss(3)["action"] == "WM_CLOSE"
    assert posted == [(12, "click"), (3, "close")]


def test_reader_closes_its_session_after_a_timeout(tmp_path):
    from unisim_reader import UniSimReader

    source = tmp_path / "plant.usc"
    source.write_bytes(b"case")
    session, app, _ = make_session([set(), {42}])
    opens = []

    def slow_open(path):
        opens.append(path)
        time.sleep(0.3)
        raise Exception("The RPC server is unavailable.")

    app.SimulationCases.Open = slow_open
    reader = UniSimReader(time_limit_s=0.05)
    reader._session = session.start()
    with pytest.raises(UniSimTimeout, match="reading plant.usc exceeded"):
        reader.read(str(source), export_e300=False)
    assert len(opens) == 1 and reader._session is None


def test_inconsistent_scan_names_streams_and_tee_splits():
    tee = type(
        "Tee",
        (),
        {
            "name": "TEE-1",
            "TypeName": "teeop",
            "Splits": Var(inconsistent=(False, True)),
        },
    )()
    other_tee = type(
        "Tee",
        (),
        {
            "name": "TEE-2",
            "TypeName": "teeop",
            "Splits": Var(inconsistent=(False, False)),
        },
    )()
    sub = Flowsheet(streams=[Stream("s3", inconsistent=("Pressure",))])
    sub.name = "TPL1"
    fs = Flowsheet(
        streams=[Stream("s1", inconsistent=("Temperature",)), Stream("s2")],
        ops=[tee, other_tee],
        subs=[sub],
    )
    assert inconsistent_scan(fs) == [
        {"object": "Main/s1", "variable": "Temperature"},
        {"object": "Main/TEE-1", "variable": "Splits"},
        {"object": "Main/TPL1/s3", "variable": "Pressure"},
    ]


# ------------------------------------------------------------------ writer
class Compressor:
    def __init__(self, name="K-100"):
        self.name = name
        self.CompAdiabaticEff, self.CompPolytropicEff = Var(), Var()
        self.ProductStream = Stream("out")

    def __setattr__(self, key, value):
        if key == "CompPolytropicEffValue":
            self.CompPolytropicEff.set_to = (value, None)
            return
        object.__setattr__(self, key, value)


def test_compressor_outlet_temperature_erases_default_efficiencies():
    writer, op = UniSimWriter(), Compressor()
    writer._set_operation_properties(
        op,
        ParsedUnit(
            "K1",
            "Compressor",
            properties={
                "outletPressure": 117.0,
                "outTemperature": 373.15,
                "polytropicEfficiency": 0.75,
            },
        ),
    )
    assert op.CompAdiabaticEff.erased and op.CompPolytropicEff.erased
    assert op.ProductStream.Pressure.set_to == (117.0, "bar")
    assert op.ProductStream.Temperature.set_to == (pytest.approx(100.0), "C")
    assert op.CompPolytropicEff.set_to is None
    assert any("efficiency was not written" in w for w in writer.warnings)


def test_compressor_without_efficiency_warns_about_unisim_default():
    writer, op = UniSimWriter(), Compressor()
    writer._set_operation_properties(
        op, ParsedUnit("K1", "Compressor", properties={"outletPressure": 117.0})
    )
    assert not op.CompAdiabaticEff.erased
    assert any("default 75 %" in w for w in writer.warnings)


def test_splitter_reports_that_split_factors_need_manual_configuration():
    writer = UniSimWriter()
    writer._set_operation_properties(
        object(),
        ParsedUnit("TEE-1", "Splitter", properties={"splitFactors": [0.4, 0.6]}),
    )
    assert writer.warnings == [
        "Split factors for 'TEE-1' were not applied; configure them manually in UniSim"
    ]


def test_renamed_operation_is_reported_and_denied_add_raises():
    writer = UniSimWriter()
    fs = Flowsheet()
    fs.Operations.make = lambda name, kind: type("Op", (), {"name": "VLV-100"})()
    writer._create_operation(fs, ParsedUnit("valve1", "ThrottlingValve"), None)
    assert "as 'VLV-100'" in writer.warnings[0]

    def refuse(name, kind):
        raise DENIED

    fs.Operations.make = refuse
    with pytest.raises(RuntimeError, match="licence server"):
        writer._create_operation(fs, ParsedUnit("valve2", "ThrottlingValve"), None)


def test_licence_error_requires_current_dialog_and_preserves_com_error(tmp_path):
    from unisim_session import UniSimLicenceError

    source = tmp_path / "case.usc"
    source.write_bytes(b"case")
    with make_session([set(), {42}])[0] as session:
        event = {"text": "Could not get the UniSim Design Application license"}
        session.watchdog.events.append(event)

        def denied(_):
            raise DENIED

        session.app.SimulationCases.Open = denied
        with pytest.raises(Exception) as generic:
            session.open_copy(source)
        assert generic.value is DENIED

        def no_license(_):
            session.watchdog.events.append(event)
            raise DENIED

        session.app.SimulationCases.Open = no_license
        with pytest.raises(UniSimLicenceError, match="Application license"):
            session.check_licence(source)
        assert source.read_bytes() == b"case"


def test_licence_probe_reopens_saved_blank_and_detects_delayed_refusal(
    tmp_path, monkeypatch
):
    from pathlib import Path

    from unisim_session import UniSimLicenceError

    monkeypatch.setattr(
        Case,
        "SaveAs",
        lambda self, path: Path(path).write_bytes(b"blank"),
        raising=False,
    )
    with make_session([set(), {42}])[0] as session:
        session.check_licence(observation_s=0)
        blank, reopened = session.app.opened
        assert blank.closed_with is False and reopened.closed_with is False
        assert (
            reopened.path.endswith("licence-probe.usc")
            and not Path(reopened.path).exists()
        )

        def delayed(_):
            session.watchdog.events.append(
                {"text": "Could not get the UniSim Design Application licence"}
            )

        session._sleep = delayed
        with pytest.raises(UniSimLicenceError):
            session.check_licence()
        work = tmp_path / "result.usc"
        work.write_bytes(b"result")
        opened = session.open_work_file(work)
    assert opened.path == str(work) and opened.closed_with is False and work.exists()


def test_hold_restores_owned_solver_after_edit_and_acquisition_failure():
    class FlakySolver(Solver):
        def __init__(self):
            self.CanSolve = True
            self.reads = 0

        @property
        def IsSolving(self):
            self.reads += 1
            if self.reads == 1:
                raise OSError("COM read failed")
            return False

    with make_session([set(), {42}])[0] as session:
        case = session.new_case()
        with session.hold(case):
            assert not case.Solver.CanSolve
        assert not case.Solver.CanSolve
        case.Solver.CanSolve = True
        with pytest.raises(ValueError, match="bad edit"):
            with session.hold(case):
                with session.hold(case):
                    assert not case.Solver.CanSolve
                raise ValueError("bad edit")
        assert case.Solver.CanSolve

        case.Solver = FlakySolver()
        with pytest.raises(OSError, match="COM read"):
            with session.hold(case):
                pytest.fail("entered before acquiring hold")
        assert case.Solver.CanSolve


def test_wait_idle_ends_stalled_process():
    session, _, killed = make_session([set(), {42}])
    session.start()
    case = session.new_case()
    case.Solver.IsSolving = True
    with pytest.raises(UniSimTimeout):
        session.wait_idle(case, seconds=0.03, poll_s=0.002)
    assert killed == [42]
    session.close()


def test_pressure_driven_writer_uses_reported_monikers_without_pout():
    from types import SimpleNamespace

    class Operation:
        def __init__(self):
            self.writes = {}

        def BackDoorVariable(self, name):
            return SimpleNamespace(
                Variable=SimpleNamespace(
                    SetValue=lambda value, unit: self.writes.update(
                        {name: (value, unit)}
                    )
                )
            )

    writer, op = UniSimWriter(), Operation()
    spec = {
        "speed_rpm": 1100,
        "speed_moniker": "curveSpeed.{curve}",
        "efficiency_moniker": "eff.{curve}.{point}",
        "curves": [
            {
                "speed_rpm": 1500,
                "flow_m3h": [0, 100],
                "head_m": [15, 10],
                "efficiency_percent": [0, 80],
            }
        ],
    }
    writer._set_operation_properties(
        op,
        ParsedUnit(
            "pump", "Pump", properties={"hydraulics": spec, "outletPressure": 10}
        ),
    )
    assert op.writes["PumpCurve.500.0:LiqVolFlow.100.1"] == (100, "m3/h")
    assert op.writes["PumpCurve.500.0:Length.100.0"] == (15, "m")
    assert op.writes["curveSpeed.0"] == (1500, "rpm")
    assert op.writes[":Frequency.500"] == (1100, "rpm")
    assert op.writes["eff.0.1"] == (80, "%")
    assert op.writes[":Boolean.509"] == (1, "")
    assert not writer.warnings
    op.writes.clear()
    val = {
        "cv": 1200,
        "opening_percent": 70,
        "cv_moniker": "cv",
        "opening_moniker": "opening",
        "table_selection": ["userTable", 2],
        "table": [[0, 0], [70, 40], [100, 100]],
    }
    writer._set_operation_properties(
        op,
        ParsedUnit(
            "valve",
            "ThrottlingValve",
            properties={"hydraulics": val, "outletPressure": 10},
        ),
    )
    assert op.writes["ValveCurve.500:Percent.101.1"] == (40, "%")
    assert op.writes["opening"] == (70, "%")
    assert op.writes[":Selection.410"] == (1, "")
    assert not writer.warnings


def test_pipe_rows_validate_before_modifying_com_and_reuse_initial_row():
    from types import SimpleNamespace

    from unisim_hydraulics import add_pipe_rows

    inserted = []
    pipe = SimpleNamespace(SegmentLengthValue=(0,), InsertSegment=inserted.append)
    row = {
        "length_m": 10,
        "diameter_m": 0.4,
        "elevation_change_m": 8,
        "roughness_m": 4.5e-5,
        "fitting": 1,
    }
    with pytest.raises(ValueError, match="elevation"):
        add_pipe_rows(pipe, [row, dict(row, elevation_change_m=-11)])
    assert not inserted and pipe.SegmentLengthValue == (0,)
    add_pipe_rows(
        pipe, [row, dict(row, elevation_change_m=-5, diameter_m=0.2, fitting=8)]
    )
    assert inserted == [1] and pipe.SegmentElevationChangeValue == (8, -5)
    assert pipe.SegmentInnerDiamValue == (0.4, 0.2) and pipe.SegmentFittingsValue == (
        1,
        8,
    )


def test_template_package_reuse_keeps_pseudos_and_composition_order():
    from types import SimpleNamespace

    from unisim_writer import ParsedFluid

    writer = UniSimWriter(template_path="basis.usc", preserve_template_basis=True)
    comps = Coll([SimpleNamespace(name="Pseudo1"), SimpleNamespace(name="Methane")])
    fp = SimpleNamespace(Components=comps, PropertyPackageName="custom EOS")
    basis = SimpleNamespace(FluidPackages=Coll([fp]))
    fluid = ParsedFluid(components={"methane": 0.2, "Pseudo1": 0.8})
    writer._setup_fluid_package(fluid, basis)
    stream = SimpleNamespace(ComponentMolarFraction=SimpleNamespace())
    writer._set_stream_composition(stream, fluid)
    assert stream.ComponentMolarFraction.Values == [0.8, 0.2]
    assert fp.PropertyPackageName == "custom EOS"
    with pytest.raises(ValueError, match="lacks components"):
        writer._setup_fluid_package(ParsedFluid(components={"water": 1}), basis)


def test_outer_flow_balance_writes_only_under_hold_and_rechecks_final_case():
    import numpy as np

    from unisim_hydraulics import newton_flows

    with make_session([set(), {42}])[0] as session:
        case = session.new_case()
        case.Solver.CanSolve = True
        trials = []

        def write(x):
            assert not case.Solver.CanSolve
            trials.append(x)

        def read():
            assert case.Solver.CanSolve
            q1, q2 = trials[-1]
            return [q1 + 2 * q2 - 7, 3 * q1 + q2 - 11]

        result = newton_flows(session, case, [0.0, 0.0], write, read)
        assert np.allclose(result, [3, 2]) and list(trials[-1]) == result
        with pytest.raises(RuntimeError, match="maximum pressure residual"):
            newton_flows(session, case, [1.0, 2.0], write, lambda: [1.0, 1.0])


def test_sheet_and_adjust_share_the_referenced_cell_without_material_outlets():
    import json
    from types import SimpleNamespace

    from unisim_writer import NeqSimJsonParser

    sheet_cell = SimpleNamespace()
    fs = Flowsheet()
    fs.Operations.make = lambda name, kind: SimpleNamespace(
        name=name, Cell=lambda col, row: sheet_cell
    )
    writer = UniSimWriter()
    writer.COM_DELAY_SHORT = 0
    stream = Stream("Feed")
    writer._stream_objects["Feed"] = stream
    cell_ref = {"operation": "Sheet", "cell": [0, 0]}
    process = [
        {
            "type": "SpreadsheetBlock",
            "name": "Sheet",
            "properties": {
                "cells": [
                    {
                        "column": 0,
                        "row": 0,
                        "formula": "=A2*2",
                        "export": {"stream": "Feed", "member": "Pressure"},
                        "export_member": "Link",
                    }
                ]
            },
        },
        {
            "type": "Adjuster",
            "name": "Adjust",
            "properties": {
                "adjusted": {"stream": "Feed", "member": "MassFlow"},
                "target": cell_ref,
                "targetValue": {"stream": "Feed", "member": "Pressure"},
            },
        },
    ]
    (ps,) = NeqSimJsonParser().parse(json.dumps({"process": process, "fluid": {}}))
    for unit in ps.units:
        assert unit.product_stream_names == []
        writer._create_operation(fs, unit, ps)
    assert sheet_cell.Link is stream.Pressure and sheet_cell.CellText == "=A2*2"
    adjust = writer._operation_objects["Adjust"]
    assert adjust.TargetVariable is sheet_cell
    assert adjust.AdjustedVariable is stream.MassFlow


def test_offline_names_read_typed_members_and_rdf_indices(tmp_path):
    from types import SimpleNamespace

    from unisim_names import rdf_monikers, type_members

    info = SimpleNamespace(
        GetTypeAttr=lambda: SimpleNamespace(cFuncs=1, cVars=1),
        GetFuncDesc=lambda i: SimpleNamespace(memid=99, invkind=1),
        GetNames=lambda mid: ("InsertSegment", "index"),
        GetVarDesc=lambda i: SimpleNamespace(memid=100),
        GetDocumentation=lambda mid: ("SegmentLengthValue",),
    )
    lib = SimpleNamespace(
        GetTypeInfoCount=lambda: 1,
        GetTypeInfo=lambda i: info,
        GetDocumentation=lambda i: ("PipeSegment",),
    )
    assert type_members(lib)["PipeSegment"] == [
        {"name": "InsertSegment", "parameters": ["index"], "id": 99, "invoke_kind": 1},
        {"name": "SegmentLengthValue", "id": 100},
    ]
    (tmp_path / "Pump.RDF").write_text(
        '<data name="PumpCurve.500.[]:LiqVolFlow.100.[]" option=":Boolean.509" />',
        encoding="utf-16",
    )
    assert rdf_monikers(tmp_path)["Pump.RDF"] == [
        ":Boolean.509",
        "PumpCurve.500.[]:LiqVolFlow.100.[]",
    ]


def test_reader_preserves_licence_exception(tmp_path):
    from unisim_reader import UniSimReader
    from unisim_session import UniSimLicenceError

    probe = tmp_path / "case.usc"
    probe.write_bytes(b"dummy")
    reader = UniSimReader()
    with make_session([set(), {42}])[0] as session:
        reader._session = session

        def denied(_):
            session.watchdog.events.append(
                {"text": "Could not get the UniSim Design Application license"}
            )
            raise DENIED

        session.app.SimulationCases.Open = denied
        with pytest.raises(UniSimLicenceError):
            reader._open_case(str(probe))


def test_sheet_import_requires_one_source_and_native_binding():
    from types import SimpleNamespace

    from unisim_hydraulics import set_sheet_cells

    cell = SimpleNamespace()
    sheet = SimpleNamespace(Cell=lambda col, row: cell)
    source = object()
    spec = {"column": 1, "row": 0, "import": source, "import_member": "Input"}
    set_sheet_cells(sheet, [spec])
    assert cell.Input is source
    with pytest.raises(ValueError, match="exactly one"):
        set_sheet_cells(sheet, [dict(spec, formula="=2")])


@pytest.mark.skipif(
    not os.environ.get("NEQSIM_UNISIM_HYDRAULIC_FIXTURE"),
    reason="requires a licensed Windows UniSim and local hydraulic fixture",
)
def test_live_r510_hydraulic_save_reopen(tmp_path):
    """Build from JSON and compare reopened engineering values on the licensed runner."""
    import json
    from pathlib import Path

    fixture_path = Path(os.environ["NEQSIM_UNISIM_HYDRAULIC_FIXTURE"]).resolve()
    fixture = json.loads(fixture_path.read_text(encoding="utf-8"))
    refs = fixture["expected"]
    assert refs, "provide independent stream pressures or flows"
    template = fixture.get("template")
    if template:
        template = str(fixture_path.parent / template)
    outfile = tmp_path / "hydraulics.usc"
    with UniSimWriter(
        visible=False, template_path=template, preserve_template_basis=bool(template)
    ) as writer:
        writer.build_from_json(json.dumps(fixture["model"]), str(outfile))
    assert outfile.is_file()
    with UniSimSession(visible=False) as session:
        with session.limit(120, "checking reopened hydraulic model"):
            case = session.open_work_file(outfile)
            session.solve(case)
            assert not session.solve_status(case)["inconsistent"]
            for ref in refs:
                stream = case.Flowsheet.MaterialStreams.Item(ref["stream"])
                actual = getattr(stream, ref["member"]).GetValue(ref["unit"])
                assert (
                    actual != -32767 and abs(actual - ref["value"]) <= ref["atol"]
                ), ref
