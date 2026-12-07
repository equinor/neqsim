r"""
UniSim Design COM writer — creates .usc files from NeqSim ProcessSystem /
ProcessModel JSON exports.

This is the reverse of ``unisim_reader.py``: it takes the JSON produced by
``ProcessSystem.toJson()`` or ``ProcessModel.toJson()`` and builds a fully
wired UniSim Design simulation via COM automation.

Requirements:
    pip install pywin32  (Windows only — COM automation)
    UniSim Design R490+ installed and licensed

Known Limitations (UniSim COM):
    - On UniSim Design R510, a blank case from ``SimulationCases.Add()`` was
      fully writable (11 streams, 9 operations, a solve and ``SaveAs``) once
      the licence server was reachable; ``SimulationCases.Open`` failed with
      E_ACCESSDENIED (0x80070005) only while it was not. Earlier, a .usc saved
      from a blank case refused ``Operations.Add`` and ``variable.SetValue``.
      The writer raises a clear error when ``Operations.Add`` is refused with
      E_ACCESSDENIED instead of producing an empty case; ``template_path``
      stays available (it is opened as a copy and never modified).
    - Solver pause (solver.CanSolve = False) is refused (E_ACCESSDENIED) on a
      new blank case until its fluid package exists; hydraulic builds retry
      the pause after the fluid package is set up (R510, December 2026).
    - Components can only be added to a fluid package while the solver is
      paused; on a live case ``Components.Add`` returns E_ACCESSDENIED.
    - Temperature.SetValue() works on new streams, but Pressure and MassFlow
      require the ``Calculate()`` fallback (sets value in internal units:
      kPa for pressure, kg/s for mass flow, °C for temperature).
    - Separator Feeds.Add() may fail while the solver is active; connections
      are attempted with retries.
    - ``Operations.Add`` can return an operation with a default name
      (``K-100``) instead of the requested one; the writer warns with the real
      name.
    - A new compressor carries a default 75 % adiabatic efficiency. A
      compressor given an outlet temperature has both default efficiencies
      erased first, otherwise the case is over-specified and does not solve.
    - Before first use, clear the COM type-library cache if you see
      E_ACCESSDENIED errors::

          import shutil, os
          p = os.path.join(os.environ['LOCALAPPDATA'], 'Temp', 'gen_py')
          shutil.rmtree(p, ignore_errors=True)

Process safety (see unisim_session.py): the writer starts its own UniSim
process, never attaches to or quits a UniSim that is already running,
dismisses modal pop-ups (never pressing Yes, each one becomes a warning) and
ends its own process when a build exceeds ``time_limit_s``.

Architecture:
    NeqSimJsonParser  — parses the NeqSim JSON, resolves topology
    UniSimWriter      — creates UniSim objects via COM from parsed model

Usage (from NeqSim JSON string):
    from devtools.unisim_writer import UniSimWriter

    writer = UniSimWriter(visible=True)
    writer.build_from_json(neqsim_json_str, save_path="output.usc")
    writer.close()

Usage (from a running NeqSim ProcessSystem):
    from neqsim import jneqsim
    # ... build and run process ...
    json_str = str(process.toJson())

    from devtools.unisim_writer import UniSimWriter
    writer = UniSimWriter(visible=True)
    writer.build_from_json(json_str, save_path="output.usc")
    writer.close()

Usage (ProcessModel multi-area):
    json_str = str(processModel.toJson())  # {"areas": {"sep": {...}, "comp": {...}}}

    writer = UniSimWriter(visible=True)
    writer.build_from_json(json_str, save_path="platform.usc")
    writer.close()
"""

import json
import logging
import os
import time
from dataclasses import dataclass, field
from typing import Any

if __package__:
    from . import unisim_hydraulics as hydraulics
else:
    import unisim_hydraulics as hydraulics

logger = logging.getLogger(__name__)


def _session_module():
    """Return ``unisim_session``, imported flat (toolkit install or ``devtools``
    on ``sys.path``) or as ``devtools.unisim_session`` from the repo root."""
    try:
        import unisim_session
    except ImportError:
        from devtools import unisim_session
    return unisim_session


# ---------------------------------------------------------------------------
# Reverse mapping dictionaries (NeqSim -> UniSim)
# ---------------------------------------------------------------------------

# NeqSim component name -> UniSim component name
NEQSIM_TO_UNISIM_COMPONENT = {
    "nitrogen": "Nitrogen",
    "CO2": "CO2",
    "methane": "Methane",
    "ethane": "Ethane",
    "propane": "Propane",
    "i-butane": "i-Butane",
    "n-butane": "n-Butane",
    "i-pentane": "i-Pentane",
    "n-pentane": "n-Pentane",
    "n-hexane": "n-Hexane",
    "n-heptane": "n-Heptane",
    "n-octane": "n-Octane",
    "n-nonane": "n-Nonane",
    "nC10": "n-Decane",
    "nC11": "nC11",
    "nC12": "nC12",
    "nC13": "nC13",
    "nC14": "nC14",
    "nC15": "nC15",
    "nC16": "nC16",
    "nC17": "nC17",
    "nC18": "nC18",
    "nC19": "nC19",
    "nC20": "nC20",
    "water": "H2O",
    "MEG": "EGlycol",
    "hydrogen": "Hydrogen",
    "H2S": "H2S",
    "oxygen": "Oxygen",
    "argon": "Argon",
    "helium": "Helium",
    "TEG": "TEGlycol",
    "DEG": "DEGlycol",
    "methanol": "MeOH",
    "ethanol": "Ethanol",
    "COS": "COS",
    "SO2": "SO2",
    "ammonia": "NH3",
    "DEA": "DEAmine",
    "MEA": "MEAmine",
    "MDEA": "MDEAmine",
    "benzene": "Benzene",
    "toluene": "Toluene",
    "cyclohexane": "Cyclohexane",
    "CO": "CO",
    "propene": "Propylene",
    "ethylene": "Ethylene",
    "1-butene": "1-Butene",
    "c2-butene": "cis-2-Butene",
    "t2-butene": "trans-2-Butene",
    "isobutene": "Isobutene",
    "acetic acid": "AceticAcid",
    "c-hexane": "c-Hexane",
}

# Approximate molar mass (g/mol) for common components, used to convert
# mass flow (kg/h) to molar flow (kgmole/s) for the UniSim COM feed spec.
_COMPONENT_MW = {
    "nitrogen": 28.014,
    "CO2": 44.010,
    "methane": 16.043,
    "ethane": 30.070,
    "propane": 44.096,
    "i-butane": 58.123,
    "n-butane": 58.123,
    "i-pentane": 72.150,
    "n-pentane": 72.150,
    "n-hexane": 86.177,
    "n-heptane": 100.204,
    "n-octane": 114.231,
    "n-nonane": 128.258,
    "nC10": 142.285,
    "water": 18.015,
    "hydrogen": 2.016,
    "H2S": 34.081,
    "oxygen": 31.998,
    "argon": 39.948,
    "helium": 4.003,
    "CO": 28.010,
    "methanol": 32.042,
    "ethanol": 46.069,
    "benzene": 78.114,
    "toluene": 92.141,
    "cyclohexane": 84.161,
    "MEG": 62.068,
    "TEG": 150.174,
    "DEG": 106.120,
    "ammonia": 17.031,
    "SO2": 64.066,
    "COS": 60.075,
    "ethylene": 28.054,
    "propene": 42.081,
}

# NeqSim EOS model name -> UniSim property package name
NEQSIM_TO_UNISIM_PROPERTY_PACKAGE = {
    "SRK": "SRK",
    "PR": "Peng-Robinson",
    "CPA": "CPA",
    "GERG2008": "GERG 2008",
    "UMRPRU": "Peng-Robinson",  # closest UniSim equivalent
    "PCSAFT": "SRK",  # fallback — no PC-SAFT in UniSim
}

# NeqSim equipment type -> UniSim TypeName for creation
NEQSIM_TO_UNISIM_OPERATION_TYPE = {
    "Stream": "materialstream",
    "ThrottlingValve": "valveop",
    "Separator": "flashtank",
    "ThreePhaseSeparator": "sep3op",
    "Mixer": "mixerop",
    "Splitter": "teeop",
    "Compressor": "compressor",
    "Cooler": "coolerop",
    "Heater": "heaterop",
    "Pump": "pumpop",
    "Expander": "expandop",
    "HeatExchanger": "heatexop",
    "Recycle": "recycle",
    "AdiabaticPipe": "pipeseg",
    "SpreadsheetBlock": "spreadsheetop",
    "Adjuster": "adjust",
}


# ---------------------------------------------------------------------------
# Parsed model classes
# ---------------------------------------------------------------------------


@dataclass
class ParsedStream:
    """A feed stream extracted from the JSON."""

    name: str
    temperature_K: float | None = None
    pressure_bara: float | None = None
    flow_rate_kghr: float | None = None


@dataclass
class ParsedUnit:
    """A process equipment unit extracted from the JSON."""

    name: str
    type_name: str  # NeqSim type (e.g. "Compressor", "Separator")
    inlet: str | None = None  # single inlet ref (dot-notation)
    inlets: list[str] | None = None  # multi-inlet refs
    properties: dict[str, Any] = field(default_factory=dict)
    # Resolved connectivity
    feed_stream_names: list[str] = field(default_factory=list)
    product_stream_names: list[str] = field(default_factory=list)


@dataclass
class ParsedFluid:
    """Fluid definition from the JSON."""

    model: str = "SRK"
    temperature_K: float = 298.15
    pressure_bara: float = 1.0
    mixing_rule: str = "classic"
    components: dict[str, float] = field(default_factory=dict)
    multi_phase_check: bool = False


@dataclass
class ParsedProcessSystem:
    """A complete parsed process system."""

    name: str = "Main"
    fluid: ParsedFluid | None = None
    feed_streams: list[ParsedStream] = field(default_factory=list)
    units: list[ParsedUnit] = field(default_factory=list)
    hydraulic_balance: dict[str, Any] | None = None


# ---------------------------------------------------------------------------
# JSON Parser
# ---------------------------------------------------------------------------


class NeqSimJsonParser:
    """Parses NeqSim JSON (from ProcessSystem.toJson / ProcessModel.toJson)
    into structured data suitable for UniSim COM creation.
    """

    def __init__(self):
        self._warnings: list[str] = []

    @property
    def warnings(self) -> list[str]:
        return self._warnings

    def parse(self, json_str: str) -> list[ParsedProcessSystem]:
        """Parse a JSON string into one or more process systems.

        Handles both single-area (ProcessSystem) and multi-area (ProcessModel)
        JSON formats.

        Returns:
            List of ParsedProcessSystem objects.
        """
        data = json.loads(json_str)
        systems = []

        if "areas" in data:
            # ProcessModel format: {"areas": {"name1": {...}, "name2": {...}}}
            for area_name, area_data in data["areas"].items():
                ps = self._parse_single_system(area_data, area_name)
                systems.append(ps)
        elif "fluid" in data and "process" in data:
            # Single ProcessSystem format
            ps = self._parse_single_system(data, "Main")
            systems.append(ps)
        else:
            self._warnings.append(
                "Unrecognized JSON format — expected 'areas' or 'fluid'+'process' keys"
            )

        return systems

    def _parse_single_system(self, data: dict, name: str) -> ParsedProcessSystem:
        """Parse a single process system JSON object."""
        ps = ParsedProcessSystem(
            name=name, hydraulic_balance=data.get("hydraulicBalance")
        )

        # Fluid
        fluid_data = data.get("fluid", {})
        ps.fluid = ParsedFluid(
            model=fluid_data.get("model", "SRK"),
            temperature_K=fluid_data.get("temperature", 298.15),
            pressure_bara=fluid_data.get("pressure", 1.0),
            mixing_rule=fluid_data.get("mixingRule", "classic"),
            components=fluid_data.get("components", {}),
            multi_phase_check=fluid_data.get("multiPhaseCheck", False),
        )

        # Process units
        process_arr = data.get("process", [])
        for entry in process_arr:
            type_name = entry.get("type", "")
            unit_name = entry.get("name", "")

            if type_name == "Stream":
                # Feed stream
                stream = ParsedStream(name=unit_name)
                props = entry.get("properties", {})

                # Temperature: either bare number (Kelvin) or [value, unit] array
                temp = props.get("temperature")
                if isinstance(temp, list):
                    val, unit = temp[0], temp[1] if len(temp) > 1 else "K"
                    if unit == "C":
                        stream.temperature_K = val + 273.15
                    else:
                        stream.temperature_K = val
                elif isinstance(temp, (int, float)):
                    stream.temperature_K = temp

                # Pressure
                pres = props.get("pressure")
                if isinstance(pres, list):
                    val, unit = pres[0], pres[1] if len(pres) > 1 else "bara"
                    stream.pressure_bara = val  # assume bara
                elif isinstance(pres, (int, float)):
                    stream.pressure_bara = pres

                # Flow rate
                flow = props.get("flowRate")
                if isinstance(flow, list):
                    stream.flow_rate_kghr = flow[0]
                elif isinstance(flow, (int, float)):
                    stream.flow_rate_kghr = flow

                ps.feed_streams.append(stream)
            else:
                # Equipment
                unit = ParsedUnit(
                    name=unit_name,
                    type_name=type_name,
                    inlet=entry.get("inlet"),
                    inlets=entry.get("inlets"),
                    properties=entry.get("properties", {}),
                )
                ps.units.append(unit)

        # Resolve connectivity: build internal stream names
        self._resolve_connectivity(ps)

        return ps

    def _resolve_connectivity(self, ps: ParsedProcessSystem):
        """Resolve dot-notation inlet references to feed/product stream names.

        For each equipment unit, determine which internal stream names connect
        it to upstream equipment. This builds the feed_stream_names and
        product_stream_names lists used by the UniSim writer to wire
        operations together.
        """

        # Assign product stream names to each unit based on its type
        for unit in ps.units:
            t = unit.type_name
            if t in ("Separator", "ThreePhaseSeparator"):
                if t == "ThreePhaseSeparator":
                    unit.product_stream_names = [
                        f"{unit.name}_gasOut",
                        f"{unit.name}_oilOut",
                        f"{unit.name}_waterOut",
                    ]
                else:
                    unit.product_stream_names = [
                        f"{unit.name}_gasOut",
                        f"{unit.name}_liquidOut",
                    ]
            elif t == "Splitter":
                n_splits = unit.properties.get("splitNumber", 2)
                if isinstance(unit.properties.get("splitFactors"), list):
                    n_splits = len(unit.properties["splitFactors"])
                unit.product_stream_names = [
                    f"{unit.name}_split{i}" for i in range(n_splits)
                ]
            elif t in ("SpreadsheetBlock", "Adjuster"):
                unit.product_stream_names = []
            elif t == "HeatExchanger":
                unit.product_stream_names = [
                    f"{unit.name}_hx0",
                    f"{unit.name}_hx1",
                ]
            else:
                # Single outlet
                unit.product_stream_names = [f"{unit.name}_outlet"]

        # Also track feed stream names as products
        feed_stream_product_map = {}
        for fs in ps.feed_streams:
            feed_stream_product_map[fs.name] = fs.name

        # Build a resolution map: dot-notation ref -> internal stream name
        ref_to_stream = {}
        for fs in ps.feed_streams:
            ref_to_stream[fs.name] = fs.name

        for unit in ps.units:
            t = unit.type_name
            # Bare unit name (no port) resolves to the first product stream.
            if unit.product_stream_names:
                ref_to_stream[unit.name] = unit.product_stream_names[0]
            if t == "ThreePhaseSeparator":
                ref_to_stream[f"{unit.name}.gasOut"] = unit.product_stream_names[0]
                ref_to_stream[f"{unit.name}.oilOut"] = unit.product_stream_names[1]
                ref_to_stream[f"{unit.name}.waterOut"] = unit.product_stream_names[2]
            elif t == "Separator":
                ref_to_stream[f"{unit.name}.gasOut"] = unit.product_stream_names[0]
                ref_to_stream[f"{unit.name}.liquidOut"] = unit.product_stream_names[1]
            elif t == "Splitter":
                for i, sn in enumerate(unit.product_stream_names):
                    ref_to_stream[f"{unit.name}.split{i}"] = sn
            elif t == "HeatExchanger":
                ref_to_stream[f"{unit.name}.outlet"] = unit.product_stream_names[0]
                ref_to_stream[f"{unit.name}.outlet1"] = unit.product_stream_names[1]
                ref_to_stream[f"{unit.name}.hx0"] = unit.product_stream_names[0]
                ref_to_stream[f"{unit.name}.hx1"] = unit.product_stream_names[1]
            elif unit.product_stream_names:
                ref_to_stream[f"{unit.name}.outlet"] = unit.product_stream_names[0]

        # Resolve feed_stream_names for each unit
        for unit in ps.units:
            if unit.inlets:
                for ref in unit.inlets:
                    resolved = ref_to_stream.get(ref, ref)
                    unit.feed_stream_names.append(resolved)
            elif unit.inlet:
                resolved = ref_to_stream.get(unit.inlet, unit.inlet)
                unit.feed_stream_names.append(resolved)


# ---------------------------------------------------------------------------
# UniSim COM Writer
# ---------------------------------------------------------------------------


class UniSimWriter:
    """Creates a UniSim Design simulation from NeqSim JSON via COM.

    The writer:
    1. Starts its own UniSim Design process (never a running one)
    2. Creates a new simulation case (or opens a copy of a template)
    3. Sets up a fluid package with the correct property package and components
    4. Creates material streams with T, P, flow, and composition
    5. Creates operations (equipment) and wires feeds/products
    6. Optionally saves the .usc file

    For multi-area ProcessModel JSON, each area becomes a sub-flowsheet
    in UniSim.
    """

    # COM sleep durations (seconds) for stability
    COM_DELAY_SHORT = 0.3
    COM_DELAY_MEDIUM = 1.0
    COM_DELAY_LONG = 2.0
    # Retry limits for solver-contended writes
    MAX_RETRIES = 5
    RETRY_DELAY = 1.0

    def __init__(
        self,
        visible: bool = True,
        template_path: str | None = None,
        clear_template: bool = False,
        time_limit_s: float | None = 1800.0,
        preserve_template_basis: bool = False,
    ):
        """Initialize the writer.

        Args:
            visible: If True, show the UniSim GUI window (recommended for
                     debugging). If False, run headless.
            template_path: Optional .usc to start from. It is opened as a
                           temporary copy, so the file itself is never
                           modified. If None, a new blank case is created.
            clear_template: If True, delete all existing operations and
                            streams from the template before building.
            preserve_template_basis: Clear the copied template flowsheet and preserve
                the assigned component list and EOS. Requires template_path.
            time_limit_s: Wall-clock limit for one build, solves included.
                          When reached, the writer's own UniSim process is
                          ended and ``UniSimTimeout`` is raised. ``None``
                          disables it.
        """
        self._app = None
        self._case = None
        self._solver_held = False
        self._hydraulic_build = False
        self._session = None
        self._visible = visible
        self._template_path = template_path
        if preserve_template_basis and not template_path:
            raise ValueError("preserve_template_basis requires template_path")
        self._preserve_basis = preserve_template_basis
        self._clear_template = clear_template or preserve_template_basis
        self.time_limit_s = time_limit_s
        self._warnings: list[str] = []
        # Track created COM objects by name for wiring
        self._stream_objects: dict[str, Any] = {}
        self._operation_objects: dict[str, Any] = {}
        # Fluid package component names (set during _setup_fluid_package)
        self._fp_component_names: list[str] = []

    @property
    def warnings(self) -> list[str]:
        return self._warnings

    def _ensure_app(self):
        """Start the writer's own UniSim process if it is not running.

        Also clears the gencache type-library cache for UniSim to
        prevent stale early-bound wrappers from causing E_ACCESSDENIED.
        A UniSim that is already running is never attached to or quit.
        """
        if self._session is None:
            self._session = _session_module().UniSimSession(visible=self._visible)
        if self._session.app is None:
            # Clear gencache to avoid stale type-library wrappers
            self._clear_gencache()
            logger.info("Starting own UniSim Design process via COM...")
            self._session.start()
            time.sleep(self.COM_DELAY_LONG)
            logger.info("UniSim started (PID %s).", self._session.pid)
        self._app = self._session.app

    @staticmethod
    def _clear_gencache():
        """Remove UniSim type-library cache (prevents E_ACCESSDENIED)."""
        import shutil

        gen_py = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Temp", "gen_py")
        if os.path.isdir(gen_py):
            for item in os.listdir(gen_py):
                # UniSim type-library GUID prefix
                if "707BF17F" in item:
                    shutil.rmtree(os.path.join(gen_py, item), ignore_errors=True)
                    logger.debug("Cleared UniSim gencache: %s", item)

    def _open_or_create_case(self):
        """Open a copy of the template .usc file or create a new blank case.

        Returns:
            COM reference to the simulation case.
        """
        if self._template_path and os.path.isfile(self._template_path):
            abs_tp = os.path.abspath(self._template_path)
            logger.info("Opening a copy of template: %s", abs_tp)
            case = self._session.open_copy(abs_tp)
            time.sleep(self.COM_DELAY_LONG + 2)
            return case
        if self._template_path:
            if self._preserve_basis:
                raise FileNotFoundError(self._template_path)
            self._warnings.append(
                f"Template '{self._template_path}' not found — building in a "
                f"new blank case"
            )

        # Fallback: create a new blank case
        logger.info("Creating new blank case via SimulationCases.Add()…")
        case = self._session.new_case()
        time.sleep(self.COM_DELAY_LONG + 2)
        return case

    def _clear_flowsheet(self):
        """Delete every operation and stream from the opened template.

        Operations are removed before streams so that stream deletion is not
        blocked by a live connection.
        """
        try:
            flowsheet = self._case.Flowsheet
        except Exception as e:
            self._warnings.append(f"Could not access flowsheet to clear: {e}")
            return

        removed = 0
        for collection_name in ("Operations", "MaterialStreams", "EnergyStreams"):
            try:
                collection = getattr(flowsheet, collection_name)
                count = collection.Count
            except Exception:
                continue
            if count == 0:
                continue
            try:
                collection.RemoveAll()
                removed += count
                continue
            except Exception as e:
                self._warnings.append(
                    f"Could not RemoveAll() from {collection_name}; "
                    f"falling back to iterative removal: {e}"
                )
            # Iterate backwards — the collection re-indexes on remove
            for i in range(count - 1, -1, -1):
                try:
                    collection.Remove(i)
                    removed += 1
                except Exception as e:
                    self._warnings.append(
                        f"Could not remove {collection_name}[{i}] "
                        f"from template: {e}"
                    )
        time.sleep(self.COM_DELAY_MEDIUM)
        logger.info("Cleared template: removed %d existing objects", removed)

    def _pause_solver(self):
        """Attempt to pause the UniSim solver.

        Returns:
            The solver COM object, or None if it could not be paused.
        """
        try:
            solver = self._case.Solver
            solver.CanSolve = False
            time.sleep(self.COM_DELAY_MEDIUM)
            logger.info("Solver paused.")
            return solver
        except Exception as e:
            self._warnings.append(
                "Could not pause solver (building with solver active): %s" % e
            )
            return None

    def _require_held_solver(self) -> None:
        """Hold the solver for edits that must not solve half-specified.

        A new blank case starts in the basis environment, where R510 refuses
        ``CanSolve = False`` with E_ACCESSDENIED; after the fluid package is set
        up the same call succeeds, so the pause is retried here.
        """
        try:
            solver = self._case.Solver
            if solver.CanSolve:
                solver.CanSolve = False
            held = not solver.CanSolve
        except Exception as exc:  # noqa: BLE001 - COM raises com_error
            raise RuntimeError(
                "cannot edit hydraulic specifications while the UniSim solver is enabled"
            ) from exc
        if not held:
            raise RuntimeError(
                "cannot edit hydraulic specifications while the UniSim solver is enabled"
            )
        self._solver_held = True
        self._session.wait_idle(self._case)

    @staticmethod
    def _set_variable(variable, value, unit_str, name_hint=""):
        """Set a UniSim process variable, with Calculate() fallback.

        The COM variable model has two paths:
        1. ``SetValue(value, unit)`` — works when ``CanModify`` is True.
        2. ``Calculate(value)`` — always works but uses internal units
           (kPa for pressure, °C for temperature, kg/s for mass flow).

        Args:
            variable: COM variable object (e.g. ``ms.Temperature``).
            value:    The engineering value to set.
            unit_str: Unit string for **SetValue** (e.g. 'C', 'bar', 'kg/h').
            name_hint: For logging only.

        Returns:
            True if the value was set, False otherwise.
        """
        # Attempt SetValue first
        try:
            variable.SetValue(value, unit_str)
            return True
        except Exception:
            pass

        # Fallback: use Calculate() with internal-unit conversion
        try:
            internal = UniSimWriter._to_internal_unit(value, unit_str)
            if internal is not None:
                variable.Calculate(internal)
                return True
        except Exception:
            pass

        return False

    @staticmethod
    def _to_internal_unit(value, unit_str):
        """Convert *value* in *unit_str* to UniSim internal units.

        Internal units: pressure = kPa, temperature = °C, mass flow = kg/s,
        molar flow = kgmole/h, energy = kJ/h.
        """
        u = unit_str.lower().strip()
        if u in ("c", "°c", "degc"):
            return value  # already °C
        if u in ("k", "kelvin"):
            return value - 273.15
        if u in ("bar", "bara"):
            return value * 100.0  # bar → kPa
        if u in ("kpa",):
            return value
        if u in ("pa",):
            return value / 1000.0
        if u in ("psi", "psia"):
            return value * 6.89476
        if u in ("kg/h", "kg/hr"):
            return value / 3600.0  # kg/h → kg/s
        if u in ("kg/s",):
            return value
        return None  # unknown unit — skip Calculate fallback

    @staticmethod
    def _value_and_unit(prop, default_unit: str) -> tuple[float | None, str]:
        """Normalize a JSON property into ``(value, unit)``.

        The NeqSim JSON builder accepts both a bare number and a
        ``[value, "unit"]`` pair, so the writer must handle both.

        Args:
            prop: Bare number or ``[value, unit]`` list from the JSON.
            default_unit: Unit assumed when the JSON carries only a number.

        Returns:
            Tuple of (value, unit); value is None if *prop* is not numeric.
        """
        value, unit_str = None, default_unit
        if isinstance(prop, (list, tuple)) and prop:
            value = prop[0]
            if len(prop) > 1 and isinstance(prop[1], str):
                unit_str = prop[1]
        elif isinstance(prop, (int, float)):
            value = prop
        if not isinstance(value, (int, float)):
            return None, unit_str
        # UniSim SetValue expects 'bar', not 'bara'
        if unit_str.lower() in ("bara", "barg", "bar"):
            unit_str = "bar"
        return float(value), unit_str

    def _set_product_pressure(self, op, prop, name_hint: str):
        """Set the discharge pressure of an operation via its product stream.

        Args:
            op: COM operation object.
            prop: JSON ``outletPressure`` value (number or ``[value, unit]``).
            name_hint: For logging only.
        """
        value, unit_str = self._value_and_unit(prop, "bara")
        if value is None:
            return
        try:
            product = op.ProductStream
        except Exception:
            return
        if product is None:
            return
        if not self._set_variable(product.Pressure, value, unit_str, name_hint):
            self._warnings.append(f"Could not set pressure on '{name_hint}'")

    @staticmethod
    def _set_efficiency(op, attribute: str, percent: float) -> bool:
        """Set a dimensionless UniSim efficiency in percent.

        Args:
            op: COM operation object.
            attribute: Variable name, e.g. ``CompPolytropicEff``.
            percent: Efficiency in percent (0-100).

        Returns:
            True if the value was accepted.
        """
        try:
            setattr(op, attribute + "Value", percent)
            return True
        except Exception:
            pass
        try:
            getattr(op, attribute).SetValue(percent)
            return True
        except Exception:
            pass
        try:
            getattr(op, attribute).Calculate(percent)
            return True
        except Exception:
            return False

    @staticmethod
    def _estimate_molar_mass(fluid: "ParsedFluid") -> float | None:
        """Estimate mixture molar mass (g/mol) from composition.

        Returns None if any component MW is unknown.
        """
        if not fluid or not fluid.components:
            return None
        mw_mix = 0.0
        for comp, frac in fluid.components.items():
            mw = _COMPONENT_MW.get(comp)
            if mw is None:
                return None  # unknown component — can't compute
            mw_mix += frac * mw
        return mw_mix if mw_mix > 0 else None

    def close(self, error: bool = False):
        """Close the cases, quit and end the writer's own UniSim process.

        Args:
            error: True when an exception is already being raised; suppresses
                the session's own timeout and source-changed errors.
        """
        session, self._session, self._app = self._session, None, None
        if session is not None:
            session.close(error=error)

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc_val, exc_tb):
        self.close(error=exc_type is not None)

    def build_from_json(self, json_str: str, save_path: str | None = None) -> Any:
        """Build a UniSim simulation from NeqSim JSON.

        Args:
            json_str: JSON string from ProcessSystem.toJson() or
                      ProcessModel.toJson().
            save_path: Optional path to save the .usc file. If None,
                       the case remains open in UniSim without saving.

        Returns:
            The UniSim case COM object.
        """
        parser = NeqSimJsonParser()
        systems = parser.parse(json_str)
        self._warnings.extend(parser.warnings)

        if not systems:
            raise ValueError("No process systems found in JSON")
        if (
            save_path
            and self._template_path
            and self._same_file(save_path, self._template_path)
        ):
            raise ValueError(
                "save_path is the template file; save the built case to a "
                "new path (the template is only ever read as a copy)"
            )

        if self._session is None:
            self._session = _session_module().UniSimSession(visible=self._visible)
        session = self._session
        popup_mark = len(session.popups)
        try:
            # Startup (Visible, first COM calls) counts against the limit too.
            with session.limit(self.time_limit_s, "building the UniSim case"):
                self._ensure_app()
                self._build(systems, save_path)
        except _session_module().UniSimTimeout:
            self.close(error=True)  # finished; the next build starts a new one
            raise
        finally:
            for popup in session.popups[popup_mark:]:
                self._warnings.append(
                    f"UniSim pop-up dismissed ({popup.get('action')}): "
                    f"{popup.get('title')}: {popup.get('text')}"
                )
        return self._case

    @staticmethod
    def _same_file(path_a: str, path_b: str) -> bool:
        """True when both paths name one file, including through junctions,
        symlinks and hard links."""
        try:
            return os.path.samefile(path_a, path_b)
        except OSError:  # save_path does not exist yet
            return os.path.normcase(os.path.realpath(path_a)) == os.path.normcase(
                os.path.realpath(path_b)
            )

    def _build(
        self, systems: list["ParsedProcessSystem"], save_path: str | None
    ) -> None:
        """Body of ``build_from_json`` once the own UniSim process runs."""
        # COM objects of an earlier build belong to another case (or a
        # UniSim process a time limit ended); never wire against them.
        self._stream_objects.clear()
        self._operation_objects.clear()
        self._fp_component_names = []
        # Create or open a simulation case
        self._case = self._open_or_create_case()

        solver = self._pause_solver()
        self._solver_held = solver is not None
        self._hydraulic_build = any(
            ps.hydraulic_balance
            or any(
                "hydraulics" in unit.properties
                or unit.type_name in ("SpreadsheetBlock", "Adjuster")
                for unit in ps.units
            )
            for ps in systems
        )
        if self._preserve_basis:
            self._require_held_solver()

        if self._clear_template:
            self._clear_flowsheet()
            if self._preserve_basis:
                for name in (
                    "Operations",
                    "MaterialStreams",
                    "EnergyStreams",
                    "Flowsheets",
                ):
                    if getattr(self._case.Flowsheet, name).Count:
                        raise RuntimeError(f"could not empty template {name}")

        if len(systems) == 1:
            # Single system — build in main flowsheet
            self._build_system_in_flowsheet(
                systems[0], self._case.Flowsheet, self._case.BasisManager
            )
        else:
            # Multi-area: build first system in main flowsheet for fluid
            # package, then add sub-flowsheets for each area
            # UniSim requires a fluid package on the main flowsheet first
            self._setup_fluid_package(systems[0].fluid, self._case.BasisManager)
            if self._hydraulic_build:
                self._require_held_solver()
            for ps in systems:
                self._build_area_as_subflowsheet(ps)

        # Enable solver and re-apply flow rates on feed streams.
        # Flow rates set with Calculate() while the solver is paused may
        # not persist because UniSim needs a converged composition first.
        # After enabling the solver, re-setting the flow allows UniSim to
        # propagate it through the flowsheet.
        if self._solver_held:
            self._solve("first solve")

        # Re-set feed stream flow rates via MolarFlow.Calculate.
        # MolarFlow (internal unit: kgmole/s) is the most reliable way
        # to set flow in UniSim COM — MassFlow.Calculate persists on the
        # feed but doesn't propagate to downstream equipment.
        for ps in systems:
            mw = self._estimate_molar_mass(ps.fluid)
            for feed in ps.feed_streams:
                if feed.flow_rate_kghr is not None:
                    ms = self._stream_objects.get(feed.name)
                    if ms is None:
                        continue
                    # Try MolarFlow first (converts kg/h -> kgmole/s)
                    flow_set = False
                    if mw and mw > 0:
                        kgmol_s = feed.flow_rate_kghr / 3600.0 / mw
                        try:
                            ms.MolarFlow.Calculate(kgmol_s)
                            flow_set = True
                            time.sleep(self.COM_DELAY_MEDIUM)
                            logger.info(
                                "Set flow on %s: %.0f kg/h " "(%.3f kgmol/s, MW=%.1f)",
                                feed.name,
                                feed.flow_rate_kghr,
                                kgmol_s,
                                mw,
                            )
                        except Exception:
                            pass
                    # Fallback: MassFlow
                    if not flow_set:
                        if not self._set_variable(
                            ms.MassFlow, feed.flow_rate_kghr, "kg/h", f"{feed.name}.F"
                        ):
                            self._warnings.append(
                                f"Could not set flow on '{feed.name}'"
                            )

        # Wait for the solve the flow changes started, then report objects
        # UniSim could not solve (otherwise only visible as -32767 values).
        self._solve("solve after setting feed flows")
        for ps in systems:
            if ps.hydraulic_balance:
                prefix = f"{ps.name}_" if len(systems) > 1 and ps.name != "Main" else ""
                self._balance(ps.hydraulic_balance, prefix)
        self._check_solve_status()

        # Save if requested
        if save_path:
            abs_path = os.path.abspath(save_path)
            try:
                self._case.SaveAs(abs_path)
                logger.info("Saved UniSim case: %s", abs_path)
            except Exception as e:
                self._warnings.append(f"Could not save: {e}")

    def _solve(self, what: str) -> None:
        """Run the solver and wait until it is idle (the build time limit
        ends a solve that never finishes)."""
        try:
            self._session.solve(self._case, seconds=self.time_limit_s or 1800.0)
        except _session_module().UniSimTimeout:
            raise
        except Exception as e:  # noqa: BLE001 - COM raises com_error
            self._warnings.append(f"Could not run the solver ({what}): {e}")

    def _check_solve_status(self) -> None:
        """Turn UniSim's inconsistent variables into warnings that name the
        object."""
        try:
            status = self._session.solve_status(self._case)
        except Exception as e:  # noqa: BLE001
            self._warnings.append(f"Could not read the solve status: {e}")
            return
        for item in status["inconsistent"]:
            self._warnings.append(
                f"UniSim flags {item['object']} {item['variable']} as "
                f"inconsistent (two specifications fight)"
            )

    def build_from_process_system(
        self, process_system, save_path: str | None = None
    ) -> Any:
        """Build a UniSim simulation from a live NeqSim ProcessSystem object.

        Args:
            process_system: A NeqSim ProcessSystem (Java object via jpype/jneqsim).
            save_path: Optional path to save the .usc file.

        Returns:
            The UniSim case COM object.
        """
        json_str = str(process_system.toJson())
        return self.build_from_json(json_str, save_path)

    def build_from_process_model(
        self, process_model, save_path: str | None = None
    ) -> Any:
        """Build a UniSim simulation from a live NeqSim ProcessModel object.

        Args:
            process_model: A NeqSim ProcessModel (Java object via jpype/jneqsim).
            save_path: Optional path to save the .usc file.

        Returns:
            The UniSim case COM object.
        """
        json_str = str(process_model.toJson())
        return self.build_from_json(json_str, save_path)

    # -----------------------------------------------------------------
    # Internal: build a system in a flowsheet
    # -----------------------------------------------------------------

    def _build_system_in_flowsheet(
        self, ps: ParsedProcessSystem, flowsheet, basis_manager
    ):
        """Build an entire process system into a UniSim flowsheet."""
        # 1. Fluid package
        self._setup_fluid_package(ps.fluid, basis_manager)
        if self._hydraulic_build:
            self._require_held_solver()

        # 2. Feed streams
        for feed in ps.feed_streams:
            self._create_material_stream(flowsheet, feed, ps.fluid)

        # 3. Equipment (in order — JSON is already topologically sorted)
        for unit in ps.units:
            self._create_operation(flowsheet, unit, ps)

    def _variable(self, ref, prefix=""):
        """Find a stream/operation COM variable or a spreadsheet cell by explicit reference."""
        if "stream" in ref:
            obj = self._stream_objects[prefix + ref["stream"]]
        else:
            obj = self._operation_objects[prefix + ref["operation"]]
        if "cell" in ref:
            obj = obj.Cell(*ref["cell"])
        if "moniker" in ref:
            return hydraulics.backdoor_variable(obj, ref["moniker"])
        return getattr(obj, ref["member"]) if "member" in ref else obj

    def _balance(self, spec, prefix):
        flows = [(self._variable(ref, prefix), ref["unit"]) for ref in spec["flows"]]
        pairs = [
            (
                self._variable(pair["left"], prefix),
                self._variable(pair["right"], prefix),
                pair["unit"],
            )
            for pair in spec["pressures"]
        ]
        if len(flows) != len(pairs):
            raise ValueError(
                "hydraulicBalance needs one pressure pair per adjusted flow"
            )

        def write(values):
            for (var, unit), value in zip(flows, values):
                var.SetValue(float(value), unit)

        def read():
            values = []
            for left, right, unit in pairs:
                low, high = left.GetValue(unit), right.GetValue(unit)
                if low == -32767 or high == -32767:
                    raise RuntimeError("hydraulic balance read an unsolved pressure")
                values.append(low - high)
            return values

        return hydraulics.newton_flows(
            self._session,
            self._case,
            [ref["initial"] for ref in spec["flows"]],
            write,
            read,
            **spec.get("options", {}),
        )

    def _build_area_as_subflowsheet(self, ps: ParsedProcessSystem):
        """Build a process area as a UniSim sub-flowsheet.

        Note: UniSim sub-flowsheets share the parent's fluid package,
        so we only create streams and operations here.
        """
        main_fs = self._case.Flowsheet

        # For multi-area, we build everything in the main flowsheet
        # with name prefixes to avoid collisions, since creating
        # sub-flowsheets via COM is non-trivial.
        prefix = f"{ps.name}_" if ps.name != "Main" else ""

        for feed in ps.feed_streams:
            prefixed_feed = ParsedStream(
                name=prefix + feed.name,
                temperature_K=feed.temperature_K,
                pressure_bara=feed.pressure_bara,
                flow_rate_kghr=feed.flow_rate_kghr,
            )
            self._create_material_stream(main_fs, prefixed_feed, ps.fluid)

        for unit in ps.units:
            # Create a copy with prefixed names for multi-area
            prefixed_unit = ParsedUnit(
                name=prefix + unit.name,
                type_name=unit.type_name,
                inlet=unit.inlet,
                inlets=unit.inlets,
                properties=dict(unit.properties),
                feed_stream_names=[prefix + s for s in unit.feed_stream_names],
                product_stream_names=[prefix + s for s in unit.product_stream_names],
            )
            self._create_operation(main_fs, prefixed_unit, ps, prefix)

    # -----------------------------------------------------------------
    # Fluid package
    # -----------------------------------------------------------------

    def _setup_fluid_package(self, fluid: ParsedFluid, basis_manager):
        """Create and configure a UniSim fluid package.

        If the case already has a fluid package (e.g. from a template),
        the existing package is reused and only missing components are added.
        """
        if self._preserve_basis:
            packages = basis_manager.FluidPackages
            if packages.Count != 1:
                raise ValueError(
                    "preserving the basis requires exactly one template fluid package"
                )
            components = packages.Item(0).Components
            self._fp_component_names = [
                components.Item(i).name for i in range(components.Count)
            ]
            missing = [
                n
                for n in fluid.components
                if NEQSIM_TO_UNISIM_COMPONENT.get(n, n) not in self._fp_component_names
            ]
            if missing:
                raise ValueError(f"template fluid package lacks components: {missing}")
            return
        pp_name = NEQSIM_TO_UNISIM_PROPERTY_PACKAGE.get(fluid.model, "SRK")

        # Fluid-package edits are only permitted inside a basis change.
        in_basis_change = self._start_basis_change(basis_manager)

        # Get or create a fluid package.
        fp = None
        try:
            count = basis_manager.FluidPackages.Count
        except Exception:
            count = 0

        if count > 0:
            fp = basis_manager.FluidPackages.Item(0)
            logger.info("Using existing fluid package (count=%d)", count)
        else:
            try:
                fp = basis_manager.FluidPackages.Add("Basis-1")
                time.sleep(self.COM_DELAY_SHORT)
                logger.info("Created new fluid package 'Basis-1'")
            except Exception as e:
                self._warnings.append(f"Could not create fluid package: {e}")
                if in_basis_change:
                    self._end_basis_change(basis_manager)
                return

        # Set property package (skip if already correct or fails)
        try:
            fp.PropertyPackageName = pp_name
            time.sleep(self.COM_DELAY_SHORT)
            logger.info(f"Set property package: {pp_name}")
        except Exception as e:
            # May fail if already set or solver is active — not critical
            logger.debug(
                f"Property package set skipped (may already be '{pp_name}'): {e}"
            )

        # Drop the template's own components so the package holds only the
        # NeqSim model's components.
        if self._clear_template and count > 0:
            try:
                fp.Components.RemoveAll()
                time.sleep(self.COM_DELAY_MEDIUM)
                logger.info("Cleared template fluid-package components")
            except Exception as e:
                self._warnings.append(f"Could not clear template components: {e}")

        # Catalogue existing components so we don't re-add them
        existing_components = set()
        try:
            for i in range(fp.Components.Count):
                existing_components.add(fp.Components.Item(i).name)
        except Exception:
            pass
        logger.debug(
            "Existing components in fluid package: %d", len(existing_components)
        )

        wanted = []
        for neqsim_name in fluid.components:
            unisim_name = NEQSIM_TO_UNISIM_COMPONENT.get(neqsim_name)
            if unisim_name is None:
                self._warnings.append(
                    f"Component '{neqsim_name}' has no UniSim mapping — skipped"
                )
                continue
            if unisim_name not in existing_components:
                wanted.append(unisim_name)

        for unisim_name in wanted:
            try:
                fp.Components.Add(unisim_name)
                time.sleep(self.COM_DELAY_SHORT)
                existing_components.add(unisim_name)
                logger.debug(f"Added component: {unisim_name}")
            except Exception as e:
                self._warnings.append(f"Could not add component '{unisim_name}': {e}")
        if in_basis_change:
            self._end_basis_change(basis_manager)

        # Store component name list for composition mapping
        time.sleep(self.COM_DELAY_MEDIUM)  # let solver settle
        self._fp_component_names = []
        try:
            n = fp.Components.Count
            for i in range(n):
                self._fp_component_names.append(fp.Components.Item(i).name)
        except Exception as e:
            logger.warning("Could not enumerate components: %s", e)
        logger.info("Fluid package components: %d", len(self._fp_component_names))

    def _start_basis_change(self, basis_manager) -> bool:
        """Enter the UniSim basis environment so components can be edited.

        Args:
            basis_manager: COM ``BasisManager`` object.

        Returns:
            True if a basis change was started and must be ended.
        """
        for method in ("StartBasisChangeInvisibly", "StartBasisChange"):
            try:
                getattr(basis_manager, method)()
                time.sleep(self.COM_DELAY_MEDIUM)
                logger.debug("Basis change started via %s", method)
                return True
            except Exception:
                continue
        self._warnings.append(
            "Could not start a basis change — components may not be added"
        )
        return False

    def _end_basis_change(self, basis_manager):
        """Leave the UniSim basis environment and return to the flowsheet."""
        for method in ("EndBasisChangeInvisibly", "EndBasisChange"):
            try:
                getattr(basis_manager, method)()
                time.sleep(self.COM_DELAY_LONG)
                logger.debug("Basis change ended via %s", method)
                return
            except Exception:
                continue
        self._warnings.append(
            "Could not end the basis change — flowsheet writes may be denied"
        )

    # -----------------------------------------------------------------
    # Material streams
    # -----------------------------------------------------------------

    def _create_material_stream(
        self, flowsheet, feed: ParsedStream, fluid: ParsedFluid
    ):
        """Create a material stream in the flowsheet."""
        try:
            ms = flowsheet.MaterialStreams.Add(feed.name)
            time.sleep(self.COM_DELAY_SHORT)
        except Exception as e:
            self._warnings.append(f"Could not create stream '{feed.name}': {e}")
            return

        # Set temperature (UniSim expects °C)
        if feed.temperature_K is not None:
            t_c = feed.temperature_K - 273.15
            if not self._set_variable(ms.Temperature, t_c, "C", f"{feed.name}.T"):
                self._warnings.append(f"Could not set temperature on '{feed.name}'")

        # Set pressure (bar → kPa via Calculate fallback)
        if feed.pressure_bara is not None:
            if not self._set_variable(
                ms.Pressure, feed.pressure_bara, "bar", f"{feed.name}.P"
            ):
                self._warnings.append(f"Could not set pressure on '{feed.name}'")

        # Set flow rate (kg/h → kg/s via Calculate fallback)
        if feed.flow_rate_kghr is not None:
            if not self._set_variable(
                ms.MassFlow, feed.flow_rate_kghr, "kg/h", f"{feed.name}.F"
            ):
                self._warnings.append(f"Could not set flow rate on '{feed.name}'")

        # Set composition from fluid definition
        if fluid and fluid.components:
            self._set_stream_composition(ms, fluid)

        self._stream_objects[feed.name] = ms
        logger.info(f"Created stream: {feed.name}")

    def _set_stream_composition(self, ms, fluid: ParsedFluid):
        """Set molar composition on a material stream.

        Uses the fluid package component order (cached in
        ``self._fp_component_names``) to build the composition array.
        Components not present in the NeqSim model get fraction = 0.
        """
        try:
            # Resolve the input names in the forward direction so aliases and
            # exact template pseudocomponent names retain their mole fractions.
            fractions_by_name = {}
            for name, fraction in fluid.components.items():
                mapped = NEQSIM_TO_UNISIM_COMPONENT.get(name, name)
                fractions_by_name[mapped] = (
                    fractions_by_name.get(mapped, 0.0) + fraction
                )

            # Use stored fluid-package component order if available
            comp_order = self._fp_component_names if self._fp_component_names else None
            if not comp_order:
                # Fallback: read from stream itself
                comp_order = []
                try:
                    for i in range(ms.ComponentMolarFraction.Count):
                        comp_order.append(ms.ComponentMolarFraction.Names[i])
                except Exception:
                    pass

            if comp_order:
                fracs = [fractions_by_name.get(name, 0.0) for name in comp_order]
            else:
                # Last resort: assume order matches NeqSim
                fracs = list(fluid.components.values())

            if fracs:
                ms.ComponentMolarFraction.Values = fracs
                logger.debug("Set composition: %d components", len(fracs))

        except Exception as e:
            self._warnings.append(f"Could not set composition on stream: {e}")

    # -----------------------------------------------------------------
    # Internal stream creation (for wiring between operations)
    # -----------------------------------------------------------------

    def _ensure_internal_stream(self, flowsheet, stream_name: str):
        """Ensure an internal stream exists (create if needed).

        Internal streams are the intermediate streams between equipment
        units. UniSim auto-creates them when wiring operations, but we
        may need to pre-create them for certain wiring patterns.
        """
        if stream_name in self._stream_objects:
            return self._stream_objects[stream_name]

        try:
            ms = flowsheet.MaterialStreams.Add(stream_name)
            time.sleep(self.COM_DELAY_SHORT)
            self._stream_objects[stream_name] = ms
            return ms
        except Exception as e:
            self._warnings.append(
                f"Could not create internal stream '{stream_name}': {e}"
            )
            return None

    # -----------------------------------------------------------------
    # Operations (equipment)
    # -----------------------------------------------------------------

    def _create_operation(
        self, flowsheet, unit: ParsedUnit, ps: ParsedProcessSystem, prefix=""
    ):
        """Create a UniSim operation and wire its streams."""
        unisim_type = NEQSIM_TO_UNISIM_OPERATION_TYPE.get(unit.type_name)
        if unisim_type is None:
            self._warnings.append(
                f"Equipment type '{unit.type_name}' ({unit.name}) "
                f"has no UniSim mapping — skipped"
            )
            return

        if unit.type_name == "Adjuster":
            props = unit.properties
            if not all(key in props for key in ("adjusted", "target", "targetValue")):
                self._warnings.append(
                    f"Adjuster '{unit.name}' needs UniSim variable references; skipped"
                )
                return
            target_value = props["targetValue"]
            unit_str = ""
            if isinstance(target_value, (list, tuple)):
                target_value, unit_str = target_value
            elif isinstance(target_value, dict):
                target_value = self._variable(target_value, prefix)
            op = hydraulics.add_adjust(
                flowsheet,
                unit.name,
                self._variable(props["adjusted"], prefix),
                self._variable(props["target"], prefix),
                target_value,
                unit_str,
            )
            self._operation_objects[unit.name] = op
            return

        # Create the operation
        try:
            op = flowsheet.Operations.Add(unit.name, unisim_type)
            time.sleep(self.COM_DELAY_SHORT)
        except Exception as e:
            if _session_module().is_access_denied(e):
                source = "the template" if self._template_path else "the new blank case"
                raise RuntimeError(
                    f"UniSim refuses to add operations to {source} "
                    f"(E_ACCESSDENIED). Check that the UniSim licence server "
                    f"is reachable, then retry; if it is, pass template_path= "
                    f"a case saved from a normal licensed UniSim session. "
                    f"COM error: {e}"
                ) from e
            if "hydraulics" in unit.properties or unit.type_name == "SpreadsheetBlock":
                raise RuntimeError(
                    f"could not create hydraulic operation '{unit.name}'"
                ) from e
            self._warnings.append(
                f"Could not create operation '{unit.name}' "
                f"(type={unisim_type}): {e}"
            )
            return

        try:
            actual = str(op.name)
        except Exception:  # noqa: BLE001
            actual = unit.name
        if actual != unit.name:
            self._warnings.append(
                f"UniSim created operation '{unit.name}' as '{actual}'; look "
                f"it up as '{actual}' in the saved case"
            )
        self._operation_objects[unit.name] = op

        if unit.type_name == "SpreadsheetBlock":
            cells = [dict(c) for c in unit.properties.get("cells", [])]
            for cell in cells:
                for key in ("import", "export"):
                    if key in cell:
                        cell[key] = self._variable(cell[key], prefix)
            hydraulics.set_sheet_cells(op, cells)
            return

        # Wire feeds
        self._wire_feeds(flowsheet, op, unit)

        # Wire products (create output streams)
        self._wire_products(flowsheet, op, unit)

        # Attach an energy stream so the duty balance can close
        self._wire_energy_stream(flowsheet, op, unit)

        # Set equipment-specific properties
        self._set_operation_properties(op, unit)

        logger.info(
            f"Created operation: {unit.name} ({unit.type_name} -> {unisim_type})"
        )

    def _wire_feeds(self, flowsheet, op, unit: ParsedUnit):
        """Connect feed streams to an operation."""
        for i, feed_name in enumerate(unit.feed_stream_names):
            feed_stream = self._stream_objects.get(feed_name)
            if feed_stream is None:
                feed_stream = self._ensure_internal_stream(flowsheet, feed_name)
            if feed_stream is None:
                self._warnings.append(
                    f"Feed stream '{feed_name}' not found for '{unit.name}'"
                )
                continue

            connected = False
            type_name = unit.type_name

            # Strategy 1: FeedStream = stream_object (single-inlet equipment)
            if type_name not in ("Mixer", "HeatExchanger"):
                try:
                    op.FeedStream = feed_stream
                    time.sleep(self.COM_DELAY_SHORT)
                    connected = True
                except Exception:
                    pass

            # Strategy 2: Feeds.Add(name) (multi-inlet / separator)
            if not connected:
                try:
                    op.Feeds.Add(feed_stream.name)
                    time.sleep(self.COM_DELAY_SHORT)
                    connected = True
                except Exception:
                    pass

            # Strategy 3: Feeds.Add(object)
            if not connected:
                try:
                    op.Feeds.Add(feed_stream)
                    time.sleep(self.COM_DELAY_SHORT)
                    connected = True
                except Exception:
                    pass

            # Strategy 4: Feed property (some separator variants)
            if not connected:
                try:
                    op.Feed = feed_stream
                    time.sleep(self.COM_DELAY_SHORT)
                    connected = True
                except Exception:
                    pass

            if not connected:
                self._warnings.append(
                    f"Could not wire feed '{feed_name}' to '{unit.name}' "
                    f"(tried FeedStream, Feeds.Add, Feed)"
                )

    def _wire_products(self, flowsheet, op, unit: ParsedUnit):
        """Create and connect product streams to an operation."""
        type_name = unit.type_name

        for i, prod_name in enumerate(unit.product_stream_names):
            prod_stream = self._ensure_internal_stream(flowsheet, prod_name)
            if prod_stream is None:
                continue

            try:
                if type_name in ("Separator",):
                    if i == 0:
                        op.VapourProduct = prod_stream
                    elif i == 1:
                        op.LiquidProduct = prod_stream
                elif type_name == "ThreePhaseSeparator":
                    if i == 0:
                        op.VapourProduct = prod_stream
                    elif i == 1:
                        op.LiquidProduct = prod_stream
                    elif i == 2:
                        op.WaterProduct = prod_stream
                elif type_name == "Splitter":
                    # Splitter uses Products[] array
                    op.Products.Add(prod_stream.name)
                elif type_name == "Mixer":
                    # Mixer has single Product
                    op.Product = prod_stream
                elif type_name == "HeatExchanger":
                    # HX products wired by index
                    if i == 0:
                        try:
                            op.ShellSideProduct = prod_stream
                        except Exception:
                            op.Products.Add(prod_stream.name)
                    elif i == 1:
                        try:
                            op.TubeSideProduct = prod_stream
                        except Exception:
                            op.Products.Add(prod_stream.name)
                else:
                    # Single-outlet: use ProductStream
                    op.ProductStream = prod_stream
                time.sleep(self.COM_DELAY_SHORT)
            except Exception as e:
                self._warnings.append(
                    f"Could not wire product '{prod_name}' from " f"'{unit.name}': {e}"
                )

    # Equipment that needs an attached energy stream before UniSim can close
    # its duty balance (without one, discharge temperature and power stay
    # unsolved and read back as the -32767 empty sentinel).
    ENERGY_STREAM_TYPES = ("Compressor", "Pump", "Expander", "Cooler", "Heater")

    def _wire_energy_stream(self, flowsheet, op, unit: ParsedUnit):
        """Create and attach an energy stream to a duty-consuming operation."""
        if unit.type_name not in self.ENERGY_STREAM_TYPES:
            return

        stream_name = f"{unit.name}_duty"
        try:
            energy_stream = flowsheet.EnergyStreams.Add(stream_name)
            time.sleep(self.COM_DELAY_SHORT)
        except Exception as e:
            self._warnings.append(
                f"Could not create energy stream '{stream_name}': {e}"
            )
            return

        for value in (energy_stream, stream_name):
            for attribute in ("EnergyStream", "Energy"):
                try:
                    setattr(op, attribute, value)
                    time.sleep(self.COM_DELAY_SHORT)
                    return
                except Exception:
                    continue
        self._warnings.append(f"Could not attach energy stream to '{unit.name}'")

    def _set_operation_properties(self, op, unit: ParsedUnit):
        """Set equipment-specific properties on a UniSim operation."""
        props = unit.properties
        type_name = unit.type_name

        if "hydraulics" in props:
            spec = props["hydraulics"]
            if type_name == "Pump":
                hydraulics.add_pump_curves(op, case=self._case, **spec)
            elif type_name == "ThrottlingValve":
                hydraulics.set_valve_cv(op, case=self._case, **spec)
            elif type_name == "AdiabaticPipe":
                hydraulics.add_pipe_rows(
                    op, spec["rows"], adiabatic=spec.get("adiabatic", True)
                )
            else:
                raise ValueError(f"unsupported hydraulic operation: {type_name}")
            return

        try:
            if type_name == "Compressor":
                self._set_compressor_properties(op, unit)

            elif type_name == "ThrottlingValve":
                if "outletPressure" in props:
                    self._set_product_pressure(
                        op, props["outletPressure"], f"{unit.name}.Pout"
                    )

            elif type_name in ("Cooler", "Heater"):
                # Outlet temperature
                out_temp = props.get("outletTemperature") or props.get("outTemperature")
                if out_temp is not None:
                    try:
                        ps = op.ProductStream
                        if ps is not None:
                            if isinstance(out_temp, list):
                                val = out_temp[0]
                                unit_str = out_temp[1] if len(out_temp) > 1 else "C"
                            else:
                                # Assume Kelvin from JSON
                                val = out_temp - 273.15
                                unit_str = "C"
                            self._set_variable(
                                ps.Temperature, val, unit_str, f"{unit.name}.Tout"
                            )
                    except Exception:
                        pass
                # Outlet pressure (equivalent to a fixed pressure drop)
                if "outletPressure" in props:
                    self._set_product_pressure(
                        op, props["outletPressure"], f"{unit.name}.Pout"
                    )
                # Pressure drop
                if "pressureDrop" in props:
                    dp, dp_unit = self._value_and_unit(props["pressureDrop"], "bar")
                    if dp is not None:
                        try:
                            op.PressureDrop.SetValue(dp, dp_unit)
                        except Exception as e:
                            self._warnings.append(
                                f"Could not set pressure drop for {unit.name}: {e}"
                            )

            elif type_name == "Pump" or type_name == "Expander":
                if "outletPressure" in props:
                    self._set_product_pressure(
                        op, props["outletPressure"], f"{unit.name}.Pout"
                    )
                if "isentropicEfficiency" in props:
                    # NeqSim stores a fraction; UniSim reads this value in percent.
                    eff, _ = self._value_and_unit(props["isentropicEfficiency"], "-")
                    if eff is not None and eff <= 1.0:
                        eff *= 100.0
                    if eff is None or not self._set_efficiency(
                        op, "AdiabaticEfficiency", eff
                    ):
                        self._warnings.append(
                            f"Could not set AdiabaticEfficiency on '{unit.name}'"
                        )

            elif type_name == "Splitter":
                # Split factors
                if "splitFactors" in props:
                    # UniSim tee uses flow fractions — set on product streams
                    # This is typically handled by UniSim's tee specification
                    self._warnings.append(
                        f"Split factors for '{unit.name}' were not applied; "
                        f"configure them manually in UniSim"
                    )

            elif type_name == "AdiabaticPipe":
                if "length" in props:
                    try:
                        op.Length.SetValue(props["length"], "m")
                    except Exception:
                        pass
                if "diameter" in props:
                    try:
                        op.Diameter.SetValue(props["diameter"], "m")
                    except Exception:
                        pass

        except Exception as e:
            self._warnings.append(f"Error setting properties on '{unit.name}': {e}")

    #: UniSim compressor efficiency variables (percent), cleared before an
    #: outlet-temperature specification.
    COMPRESSOR_EFFICIENCIES = ("CompAdiabaticEff", "CompPolytropicEff")

    def _set_compressor_properties(self, op, unit: ParsedUnit) -> None:
        """Specify a compressor by outlet pressure and either an efficiency or
        an outlet temperature.

        A new UniSim compressor carries a default 75 % adiabatic efficiency.
        With an outlet temperature (NeqSim ``setOutTemperature``: efficiency
        calculated) the default must be erased first, otherwise the
        compressor is over-specified and the case does not solve; UniSim then
        calculates both efficiencies.
        """
        props = unit.properties
        out_temp = props.get("outTemperature", props.get("outletTemperature"))
        eff_key = (
            "polytropicEfficiency"
            if "polytropicEfficiency" in props
            else "isentropicEfficiency"
        )

        if out_temp is not None:
            for attribute in self.COMPRESSOR_EFFICIENCIES:
                try:
                    getattr(op, attribute).Erase()
                except Exception as e:  # noqa: BLE001
                    self._warnings.append(
                        f"Could not erase {attribute} on '{unit.name}' — the "
                        f"outlet temperature may over-specify it: {e}"
                    )

        # Outlet pressure via product stream
        if "outletPressure" in props:
            self._set_product_pressure(op, props["outletPressure"], f"{unit.name}.Pout")

        if out_temp is not None:
            value, unit_str = self._value_and_unit(out_temp, "K")
            if value is not None and unit_str.upper() == "K":
                value, unit_str = value - 273.15, "C"
            product = None
            try:
                product = op.ProductStream
            except Exception:  # noqa: BLE001
                pass
            if (
                value is None
                or product is None
                or not self._set_variable(
                    product.Temperature, value, unit_str, f"{unit.name}.Tout"
                )
            ):
                self._warnings.append(
                    f"Could not set outlet temperature on '{unit.name}'"
                )
            if eff_key in props:
                self._warnings.append(
                    f"'{unit.name}' has both an outlet temperature and "
                    f"{eff_key}; the efficiency was not written (UniSim "
                    f"calculates it from the outlet temperature)"
                )
            return

        # Efficiency — UniSim wants percent, NeqSim JSON uses either
        # a fraction (0.78) or percent (78.0)
        eff, _ = self._value_and_unit(props.get(eff_key), "-")
        if eff is None:
            self._warnings.append(
                f"No efficiency or outlet temperature for compressor "
                f"'{unit.name}' in the JSON: UniSim's default 75 % adiabatic "
                f"efficiency applies"
            )
            return
        if eff <= 1.0:
            eff *= 100.0
        # UniSim CompressOp names: CompPolytropicEff /
        # CompAdiabaticEff (NOT PolytropicEfficiency)
        target = (
            "CompPolytropicEff"
            if eff_key == "polytropicEfficiency"
            else "CompAdiabaticEff"
        )
        if not self._set_efficiency(op, target, eff):
            self._warnings.append(f"Could not set {target} on '{unit.name}'")

    # -----------------------------------------------------------------
    # Convenience: build from file
    # -----------------------------------------------------------------

    def build_from_json_file(self, json_path: str, save_path: str | None = None) -> Any:
        """Build a UniSim simulation from a JSON file.

        Args:
            json_path: Path to a .json file containing NeqSim JSON.
            save_path: Optional path to save the .usc file.

        Returns:
            The UniSim case COM object.
        """
        with open(json_path, "r", encoding="utf-8") as f:
            json_str = f.read()
        return self.build_from_json(json_str, save_path)

    # -----------------------------------------------------------------
    # Reporting
    # -----------------------------------------------------------------

    def get_build_report(self) -> str:
        """Get a summary of the build including any warnings."""
        lines = [
            "UniSim Writer Build Report",
            "=" * 40,
            f"Streams created: {len(self._stream_objects)}",
            f"Operations created: {len(self._operation_objects)}",
            f"Warnings: {len(self._warnings)}",
        ]
        if self._warnings:
            lines.append("")
            lines.append("Warnings:")
            for w in self._warnings:
                lines.append(f"  - {w}")
        return "\n".join(lines)


# ---------------------------------------------------------------------------
# Standalone validation (no COM needed)
# ---------------------------------------------------------------------------


def validate_json_for_unisim(json_str: str) -> dict[str, Any]:
    """Validate that a NeqSim JSON can be converted to UniSim.

    Checks component mappings, EOS mappings, and operation type mappings
    without requiring UniSim to be installed.

    Args:
        json_str: JSON string from ProcessSystem.toJson() or
                  ProcessModel.toJson().

    Returns:
        Dict with 'valid' (bool), 'warnings' (list), 'summary' (dict).
    """
    parser = NeqSimJsonParser()
    systems = parser.parse(json_str)

    warnings = list(parser.warnings)
    summary = {
        "n_systems": len(systems),
        "systems": [],
    }

    for ps in systems:
        sys_info = {
            "name": ps.name,
            "n_feeds": len(ps.feed_streams),
            "n_units": len(ps.units),
            "eos": ps.fluid.model if ps.fluid else "Unknown",
        }

        # Check EOS mapping
        if ps.fluid:
            unisim_pp = NEQSIM_TO_UNISIM_PROPERTY_PACKAGE.get(ps.fluid.model)
            if unisim_pp is None:
                warnings.append(f"EOS '{ps.fluid.model}' has no UniSim mapping")
            sys_info["unisim_property_package"] = unisim_pp or "Unknown"

            # Check component mappings
            unmapped = []
            for comp in ps.fluid.components:
                if comp not in NEQSIM_TO_UNISIM_COMPONENT:
                    unmapped.append(comp)
            if unmapped:
                warnings.append(f"Unmapped components: {', '.join(unmapped)}")
            sys_info["unmapped_components"] = unmapped

        # Check operation type mappings
        unmapped_ops = []
        for unit in ps.units:
            if unit.type_name not in NEQSIM_TO_UNISIM_OPERATION_TYPE:
                unmapped_ops.append(f"{unit.name} ({unit.type_name})")
        if unmapped_ops:
            warnings.append(f"Unmapped operation types: {', '.join(unmapped_ops)}")
        sys_info["unmapped_operations"] = unmapped_ops

        summary["systems"].append(sys_info)

    return {
        "valid": len(warnings) == 0,
        "warnings": warnings,
        "summary": summary,
    }


# ---------------------------------------------------------------------------
# CLI entry point
# ---------------------------------------------------------------------------


def main():
    """Command-line interface for the UniSim writer."""
    import argparse

    arg_parser = argparse.ArgumentParser(
        description="Convert NeqSim JSON to UniSim Design .usc file"
    )
    arg_parser.add_argument("input", help="Path to NeqSim JSON file")
    arg_parser.add_argument(
        "-o", "--output", help="Path for output .usc file", default=None
    )
    arg_parser.add_argument(
        "--validate-only",
        action="store_true",
        help="Only validate JSON — do not create UniSim file",
    )
    arg_parser.add_argument(
        "--template",
        default=None,
        help="Path to a .usc to start from (opened as a copy; optional)",
    )
    arg_parser.add_argument(
        "--preserve-template-basis",
        action="store_true",
        help="Clear the copied template flowsheet and reuse its fluid package exactly",
    )
    arg_parser.add_argument(
        "--hidden",
        action="store_true",
        help="Run UniSim without its window and end it after the build",
    )
    arg_parser.add_argument(
        "--time-limit-s",
        type=float,
        default=1800.0,
        help="End the own UniSim process if the build takes longer "
        "(default 1800; 0 disables)",
    )
    args = arg_parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(levelname)s: %(message)s")

    with open(args.input, "r", encoding="utf-8") as f:
        json_str = f.read()

    if args.validate_only:
        result = validate_json_for_unisim(json_str)
        print(json.dumps(result, indent=2))
        return

    output_path = args.output
    if output_path is None:
        base = os.path.splitext(args.input)[0]
        output_path = base + ".usc"

    visible = not args.hidden

    writer = UniSimWriter(
        visible=visible,
        template_path=args.template,
        preserve_template_basis=args.preserve_template_basis,
        time_limit_s=args.time_limit_s or None,
    )
    try:
        writer.build_from_json(json_str, save_path=output_path)
        print(writer.get_build_report())
    finally:
        if not visible:
            writer.close()
        else:
            print("\nUniSim is still open. Close manually when done.")


if __name__ == "__main__":
    main()
