---
name: neqsim-plant-data
description: "Connecting NeqSim simulations to plant historian data via tagreader. USE WHEN: reading OSIsoft PI or Aspen IP.21 data, building equipment tag maps, comparing simulated vs measured values, running digital-twin loops, or extracting event windows for water-hammer screening. Covers tagreader API, tag mapping, data quality, mock data, model-vs-plant comparison and valve/pump transient snapshots."
last_verified: "2027-01-01"
---

# Plant Data Integration with Tagreader

Patterns for connecting NeqSim process simulations to real plant data from
OSIsoft PI and Aspen IP.21 historians using the tagreader package.

For P&ID-driven operational studies, also load `neqsim-pid-process-operations`
to map instrument bubbles and valve symbols to logical tag names, infer active
state, and drive steady-state or dynamic NeqSim scenarios.

For water-hammer or liquid-hammer screening, also load `neqsim-water-hammer` and
extract short event windows with inlet pressure, temperature, flow rate, valve
position, pump speed/status, and observed closure/trip timing for MCP
`runWaterHammer`.

## Installation

```bash
pip install tagreader neqsim
```

## Tagreader API Reference

### Listing Available Data Sources

```python
import tagreader

# Discover what historian servers are accessible
pi_sources = tagreader.list_sources("piwebapi")     # OSIsoft PI Web API
aspen_sources = tagreader.list_sources("aspenone")   # Aspen IP.21 REST API
```

For custom historian deployments, supply `url`, `auth`, and optionally
`verify_ssl`:

```python
from requests_ntlm import HttpNtlmAuth
auth = HttpNtlmAuth("domain\\user", "password")
sources = tagreader.list_sources("aspenone",
    url="https://api.mycompany.com/aspenone",
    auth=auth, verify_ssl=False)
```

### Creating and Connecting a Client

```python
# PI Web API
c = tagreader.IMSClient("MY_PI_SOURCE", "piwebapi")
c.connect()

# Aspen IP.21
c = tagreader.IMSClient("MY_ASPEN_SOURCE", "aspenone")
c.connect()

# Custom deployment with explicit auth
c = tagreader.IMSClient(
    datasource="myplant",
    imstype="aspenone",
    url="https://api.mycompany.com/aspenone",
    auth=auth,
    verify_ssl=False,
    tz="US/Central"          # default is "Europe/Oslo"
)
c.connect()
```

**Constructor parameters:**

| Parameter | Required | Description |
|-----------|----------|-------------|
| `datasource` | Yes | Name of the data source (from `list_sources()`) |
| `imstype` | Yes | `"piwebapi"` or `"aspenone"` |
| `tz` | No | Timezone for timestamps. Default: `"Europe/Oslo"` |
| `url` | No | Server URL for custom deployments |
| `verify_ssl` | No | SSL verification. Default: `True` |
| `auth` | No | Auth object. Default is determined by the configured source |
| `cache` | No | Local disk cache for avoiding re-reads |

### Searching for Tags

```python
# Search by tag name (wildcards supported)
results = c.search("*COMP*232*")

# Search by description
results = c.search(desc="*temperature*")

# Both must match
results = c.search(tag="BA:*", desc="*Temperature*")

# With timeout (avoids long-running searches)
results = c.search("*COMP*", timeout=30)
```

> **Gotcha — historian point names rarely equal the P&ID/STID tag number.** A PI
> point is often prefixed and suffixed (e.g. STID `20PIT1111` → historian
> `KRI.20PIT1111/Y/PRIM`, and a valve position as `.../OutPosition/PRIM`). Search
> with **both-side wildcards** `*<tag>*` (a trailing-only `<tag>*` will miss the
> prefix and resolve nothing), then map STID tag → resolved point and **verify the
> resolved count** before `read()`. Also check the per-tag `::status`/quality
> column — a value with bad quality (e.g. status 2) must not be trusted as a
> current-operation input.

> **Block suffixes select what a point returns.** On PI sources the same
> instrument commonly exposes a family of blocks under
> `<PREFIX>.<TAG>/<BLOCK>/PRIM`: `Meas1`/`Meas` = measured value,
> `SPntOut` = setpoint, `ConOut` = controller output, `Manual` = mode,
> `OutControl` = valve output/position demand, `Position` = valve position
> feedback, and `Running`/`Start`/`Stop`/`PowerDemand` = motor status. Pick the
> block deliberately — a "flow" or "power" point may be a status block that
> holds a near-constant code rather than a measurement, so check
> `series.nunique()` before trusting it. Prefix casing can differ between tags on
> the same source, so search case-insensitively instead of hand-building names.
> Site-specific source names, prefixes and suffix families are recorded in the
> enterprise `enterprise-plant-data` skill.

Returns a list of tuples: `[(tag_name, description), ...]`

### Reading Data

```python
tags = ["TAG1.PV", "TAG2.PV"]
start = "01.06.2025 06:00:00"    # dd.mm.yyyy HH:MM:SS
end = "01.06.2025 18:00:00"
interval = 300                     # seconds (5 minutes)

# Interpolated (default) — evenly spaced data points
df = c.read(tags, start, end, interval)

# Time-weighted average per interval
df = c.read(tags, start, end, interval, read_type=tagreader.ReaderType.AVG)

# Minimum value per interval
df = c.read(tags, start, end, interval, read_type=tagreader.ReaderType.MIN)

# Maximum value per interval
df = c.read(tags, start, end, interval, read_type=tagreader.ReaderType.MAX)

# Variance per interval
df = c.read(tags, start, end, interval, read_type=tagreader.ReaderType.VAR)

# Standard deviation per interval
df = c.read(tags, start, end, interval, read_type=tagreader.ReaderType.STD)

# Range (max - min) per interval
df = c.read(tags, start, end, interval, read_type=tagreader.ReaderType.RNG)

# Raw stored values (no interpolation)
df = c.read(tags, start, end, read_type=tagreader.ReaderType.RAW)

# Snapshot (current/latest value, one tag at a time)
df = c.read(["TAG1.PV"], read_type=tagreader.ReaderType.SNAPSHOT)

# Snapshot at specific time
df = c.read(["TAG1.PV"], end_time="01.06.2025 12:00:00",
            read_type=tagreader.ReaderType.SNAPSHOT)
```

**Read parameters:**

| Parameter | Required | Description |
|-----------|----------|-------------|
| `tags` | Yes | List of tag names (no wildcards) |
| `start_time` | Yes* | Start of period (*not needed for SNAPSHOT) |
| `end_time` | Yes* | End of period (*optional for SNAPSHOT) |
| `ts` | No | Interval in seconds. Default: 60 |
| `read_type` | No | `ReaderType.INT` (default), `AVG`, `MIN`, `MAX`, `VAR`, `STD`, `RNG`, `RAW`, `SNAPSHOT` |
| `get_status` | No | Include data quality column. Default: `False` |

**Returns:** `pandas.DataFrame` with `DatetimeIndex` and one column per tag.

### Saving Data to CSV (MANDATORY for Task Workflows)

**All plant data read via tagreader MUST be saved as CSV inside the task folder.**
This creates a reproducible data snapshot so analysis can be rerun without
live historian access, and keeps the task self-contained.

```python
import os, pathlib

# ── Resolve task directory (same pattern as notebooks) ──
NOTEBOOK_DIR = pathlib.Path(globals().get(
    "__vsc_ipynb_file__", os.path.abspath("step2_analysis/notebook.ipynb")
)).resolve().parent
TASK_DIR = NOTEBOOK_DIR.parent
REFS_DIR = TASK_DIR / "step1_scope_and_research" / "references"
REFS_DIR.mkdir(parents=True, exist_ok=True)

# ── Read from historian ──
tags = list(TAG_MAP.values())
start = "01.06.2025 06:00:00"
end   = "01.06.2025 18:00:00"
df = c.read(tags, start, end, 300)  # 5-min interpolated

# ── Save raw plant data as CSV ──
csv_path = REFS_DIR / "plant_data_raw.csv"
df.to_csv(str(csv_path))
print(f"Saved {len(df)} rows × {len(df.columns)} tags → {csv_path}")

# ── Save tag mapping alongside the data ──
import json
tag_map_path = REFS_DIR / "tag_mapping.json"
with open(str(tag_map_path), "w") as f:
    json.dump(TAG_MAP, f, indent=2)
print(f"Tag mapping saved → {tag_map_path}")
```

**Loading saved CSV for offline analysis** (no historian needed):

```python
import pandas as pd, json, pathlib

REFS_DIR = TASK_DIR / "step1_scope_and_research" / "references"

# Load data + tag map
df_plant = pd.read_csv(str(REFS_DIR / "plant_data_raw.csv"),
                        index_col=0, parse_dates=True)
with open(str(REFS_DIR / "tag_mapping.json")) as f:
    TAG_MAP = json.load(f)

print(f"Loaded {len(df_plant)} rows, tags: {list(TAG_MAP.keys())}")
```

**CSV naming conventions** — use descriptive filenames with date range:

| Filename | Content |
|----------|---------|
| `plant_data_raw.csv` | Raw historian data (all tags, full period) |
| `plant_data_20250601_20250615.csv` | Date-scoped raw data |
| `plant_data_hourly_avg.csv` | Aggregated hourly averages |
| `plant_data_cleaned.csv` | After quality filtering (values outside the tag limits set to NaN, stopped periods kept, `running` column added) |
| `tag_mapping.json` | Logical name → historian tag mapping |
| `digital_twin_results.csv` | Simulated vs plant comparison output |

### Data Quality

```python
df = c.read(tags, start, end, 60, get_status=True)
# Adds extra columns: TAG1.PV_status, TAG2.PV_status
```

| Status Code | Meaning |
|-------------|---------|
| 0 | Good |
| 1 | Suspect |
| 2 | Bad |
| 4 | Good/Modified |
| 5 | Suspect/Modified |
| 6 | Bad/Modified |

### Aspen IP.21 Tag Maps

For IP.21 tags with maps (controller outputs, setpoints, etc.):

```python
# Tag with map: "tag;map"
df = c.read(["109-HIC005;CS A_AUTO"], start, end, 60)
```

### Time Format

Tagreader accepts multiple timestamp formats via `pandas.Timestamp`:

```
"02.09.2025 23:00:00"      # dd.mm.yyyy HH:MM:SS  (European)
"05-Jan-2025 08:00:00"     # dd-Mon-yyyy HH:MM:SS
"05/01/25 11:30am"          # US short format
"2025-06-01T08:00:00"      # ISO format
datetime(2025, 6, 1, 8)    # Python datetime objects
```

## Tag Mapping Pattern

Map logical process parameters to historian tag names:

```python
TAG_MAP = {
    # Inlet separator
    'inlet_pressure':       'PLANT-20PT0201.PV',
    'inlet_temperature':    'PLANT-20TT0201.PV',

    # Compressor A
    'compA_suction_P':      'PLANT-35PT0101A.PV',
    'compA_discharge_P':    'PLANT-35PT0101B.PV',
    'compA_suction_T':      'PLANT-35TT0101A.PV',
    'compA_discharge_T':    'PLANT-35TT0101B.PV',
    'compA_flow':           'PLANT-35FT0101.PV',
    'compA_power':          'PLANT-35JI0101.PV',
    'compA_speed':          'PLANT-35SI0101.PV',

    # Export
    'export_pressure':      'PLANT-27PT0301.PV',
    'export_flow':          'PLANT-27FT0301.PV',
}
```

### Helper to Extract Values by Parameter Name

```python
import math

def get_plant_value(df, tag_map, param_name, aggregation='mean'):
    """Get a plant value by logical parameter name.

    Args:
        df: DataFrame from tagreader
        tag_map: Dictionary mapping logical names to tag names
        param_name: Logical parameter name (key in tag_map)
        aggregation: 'mean', 'last', 'median', 'min', 'max'

    Returns:
        float value or float('nan') if no data
    """
    tag = tag_map[param_name]
    if tag not in df.columns:
        return float('nan')
    series = df[tag].dropna()
    if len(series) == 0:
        return float('nan')
    if aggregation == 'mean':
        return float(series.mean())
    elif aggregation == 'last':
        return float(series.iloc[-1])
    elif aggregation == 'median':
        return float(series.median())
    elif aggregation == 'min':
        return float(series.min())
    elif aggregation == 'max':
        return float(series.max())
    return float(series.mean())
```

## Naming Conventions for Plant Tags

Common ISA/ISO-style tag naming patterns:

| Prefix | Meaning | Example |
|--------|---------|--------|
| `PT` | Pressure Transmitter | `PLANT-35PT0101A.PV` |
| `TT` | Temperature Transmitter | `PLANT-35TT0101A.PV` |
| `FT` | Flow Transmitter | `PLANT-35FT0101.PV` |
| `LT` | Level Transmitter | `PLANT-20LT0201.PV` |
| `AT` | Analytical Transmitter | `PLANT-20AT0301.PV` |
| `SI` | Speed Indicator | `PLANT-35SI0101.PV` |
| `JI` | Power/Energy Indicator | `PLANT-35JI0101.PV` |
| `.PV` | Process Value (current reading) | — |
| `.SP` | Setpoint | — |
| `.OP` | Output (controller) | — |

Tag structure: `SOURCE-SYSTEMNUMBER_TAGTYPE_SEQUENCE.ATTRIBUTE`

## Active State from P&ID and Historian Tags

Do not infer active equipment or train state from one tag alone. Combine P&ID
topology with independent historian indicators:

| Indicator | Active evidence | Inactive evidence |
|-----------|-----------------|-------------------|
| Flow | above meter noise threshold | zero or near-zero flow |
| Valve position | inlet and outlet path open | inlet or outlet path closed |
| Pressure | follows connected process pressure | static, isolated, or decaying pressure |
| Temperature | process-like trend | ambient or stagnant trend |
| Level | credible level with movement | frozen, bad quality, or maintenance state |
| Rotating equipment | run status, speed, or power | stopped or zero power |

Store the logical P&ID tag map separately from private historian tag names. Save
the task-local binding in `step1_scope_and_research/references/tag_mapping.json`.

## Mock Data for Demo/Testing

When historian access is unavailable, generate realistic mock data:

```python
import numpy as np
import pandas as pd

def generate_mock_plant_data(tag_map, start="2025-06-01 06:00",
                              end="2025-06-01 18:00", freq='5min', seed=42):
    """Generate realistic mock plant data for testing without historian access.

    Returns DataFrame with same structure as tagreader output.
    """
    timestamps = pd.date_range(start, end, freq=freq)
    np.random.seed(seed)
    n = len(timestamps)

    # Default realistic operating ranges for common parameters
    defaults = {
        'inlet_pressure':     (30.0, 0.3),    # bara
        'inlet_temperature':  (48.0, 1.0),    # degC
        'comp_suction_P':     (29.0, 0.2),    # bara
        'comp_discharge_P':   (90.0, 1.0),    # bara
        'comp_suction_T':     (15.0, 0.5),    # degC
        'comp_discharge_T':   (95.0, 2.0),    # degC
        'comp_flow':          (50000, 2000),   # kg/hr or Am3/hr
        'comp_power':         (8.5, 0.3),      # MW
        'comp_speed':         (9500, 100),     # RPM
        'export_pressure':    (88.0, 1.0),     # bara
        'export_flow':        (100000, 5000),  # kg/hr
    }

    data = {}
    for param, tag in tag_map.items():
        # Find best matching default
        for key, (mean, std) in defaults.items():
            if key in param.lower() or param.lower() in key:
                data[tag] = np.random.normal(mean, std, n)
                break
        else:
            # Fallback: generic positive signal
            data[tag] = np.random.normal(50.0, 2.0, n)

    return pd.DataFrame(data, index=timestamps)
```

## Connecting Plant Data to NeqSim Models

### Recommended: bind tags once with `OperationalTagMap` (history + live)

Instead of hand-wiring `setPressure`/`setTemperature` per unit (Patterns 1–4 below,
still fine for quick one-offs), bind every instrument **once** to the model and let
NeqSim apply field data for you. This is the pattern that scales to a full plant and
makes history and live data identical to work with.

**One tag map = the single source of truth.** Each binding links four things:

| Field | Purpose | Example |
|-------|---------|---------|
| `logical_tag` | stable, public name used in code/reports | `27PT1001` |
| `historian_tag` | private PI/IP.21 tag (task-local / enterprise only) | `27PT1001.PV` |
| `automation_address` | NeqSim `ProcessAutomation` address it drives/reads | `27-KA001 export compressor.outletStream.pressure` |
| `role` | `INPUT` (drive the model), `BENCHMARK` (compare), `VIRTUAL` (derived) | `BENCHMARK` |
| `unit`, `pid_reference`, `description` | UOM + traceability | `bara`, `C074-…`, `Export discharge P` |

Store it as a task-local `tag_map.json` (keep historian tag names out of community repos):

```json
{
  "source": {"ims": "aspenone", "server": "KRISTIN_IP21"},
  "bindings": [
    {"logical_tag": "20FT0001", "historian_tag": "20FT0001.PV",
     "automation_address": "feed.flowRate", "unit": "kg/hr", "role": "INPUT",
     "pid_reference": "C074-…", "description": "Total feed rate"},
    {"logical_tag": "27PT1001", "historian_tag": "27PT1001.PV",
     "automation_address": "27-KA001 export compressor.outletStream.pressure",
     "unit": "bara", "role": "BENCHMARK", "description": "Export discharge P"},
    {"logical_tag": "27JT1001", "historian_tag": "27JT1001.PV",
     "automation_address": "27-KA001 export compressor.power",
     "unit": "MW", "role": "BENCHMARK", "description": "Export compressor shaft power"}
  ]
}
```

Load it into a NeqSim `OperationalTagMap` and apply a row of field data in one call:

```python
OperationalTagMap = jneqsim.process.operations.OperationalTagMap
OperationalTagBinding = jneqsim.process.operations.OperationalTagBinding
InstrumentTagRole = jneqsim.process.measurementdevice.InstrumentTagRole  # NOTE: measurementdevice pkg, not operations
import json

with open("tag_map.json") as f:
    spec = json.load(f)

tagmap = OperationalTagMap()
for b in spec["bindings"]:
    binding = (OperationalTagBinding.builder(b["logical_tag"])
               .historianTag(b.get("historian_tag", ""))
               .automationAddress(b.get("automation_address", ""))
               .unit(b.get("unit", ""))
               .role(getattr(InstrumentTagRole, b.get("role", "VIRTUAL")))
               .pidReference(b.get("pid_reference", ""))
               .description(b.get("description", ""))
               .build())
    tagmap.addBinding(binding)

# --- one call drives all INPUT tags into the model, stores BENCHMARK values ---
def apply_row(row):
    field = {b["logical_tag"]: float(row[b["historian_tag"]])
             for b in spec["bindings"] if b["historian_tag"] in row
             and row[b["historian_tag"]] == row[b["historian_tag"]]}  # drop NaN
    tagmap.applyFieldData(process, field)   # INPUT → automation addresses
    process.run()
```

`applyFieldData` writes every `INPUT` binding through
`ProcessAutomation.setVariableValue(address, value, unit)` and stores `BENCHMARK`
values on the matching measurement device — so the *only* difference between
**history** and **live** is which tagreader read fills `row`:

```python
# HISTORY: one read of a period, then step through rows
df = c.read(hist_tags, start, end, 60, read_type=tagreader.ReaderType.AVG)
for _, row in df.iterrows():
    apply_row(row); record_benchmark_deltas(process, tagmap)

# LIVE: poll the latest snapshot on a timer (same apply_row, same model)
while running:
    row = c.read(hist_tags, "*-1m", "*", 60).iloc[-1]
    apply_row(row); publish(process)   # e.g. push back to Seeq / dashboard
```

**Why this is best to work with:** the model carries stable automation addresses, the
tag map is the only place historian tags live, roles make "which tags drive vs
validate" explicit, and one `applyFieldData` call replaces dozens of per-unit setters.
Build the map skeleton from the STID instrument index (logical tag + P&ID + automation
address) during model build; the plant-data agent fills in the historian tags.

**Gotchas (verified against a full multi-area model):**
- `InstrumentTagRole` is in `neqsim.process.measurementdevice`, **not**
  `neqsim.process.operations`. `OperationalTagMap` / `OperationalTagBinding` are in
  `neqsim.process.operations`.
- An `INPUT` binding must target a **settable INPUT-type** automation variable, or
  `run()` overwrites it. Discover the real input address with
  `auto.getVariableList(unitName)` and keep only variables whose `getType()` is
  `INPUT`. Example: a cooler set-point is `"<Cooler>.outletTemperature"` (settable
  INPUT) — **not** `"<Cooler>.outletStream.temperature"` (that is the computed OUTPUT,
  good only as a `BENCHMARK` read).
- A standalone product stream (arrival, export gas, condensate) is usually the
  outlet of a unit, not a registered unit itself — address it through its parent as
  `"<ParentUnit>.outletStream.<property>"`.
- Validate every address up front with `auto.validateAddress(addr)` (returns `null`
  when OK) so a bad tag is a warning, not a crash. `SimulationVariable` exposes
  `getAddress()`, `getType()`, `getDescription()` (no `getUnit()`).

**Replaying a whole time series:** use
`neqsim.process.operations.replay.ProcessReplay` instead of an ad-hoc loop. Build it with
`ProcessReplay.fromTagMap(process, tagMap)` (INPUT bindings drive, BENCHMARK bindings are
compared) or `ReplayBinding.input/output(...)`, run it on a `ReplayTimeSeries` (columns =
historian tags; `ReplayTimeSeries.fromCsv(path)` reads a tagreader export with time in the first
column) and read per-step status, residual bias/RMS per window, baseline-standardised residuals,
CUSUM change points and CSV/JSON export from the `ReplayResult`. Bad rows are recorded, never
thrown; warm start (default) carries state between rows, `setWarmStart(false)` copies the model
per row. Guide: `docs/process/process_replay.md`.

A runnable generator + round-trip verifier for a real plant (auto-discovers the
addresses, writes `tag_map.json`, proves `applyFieldData` drives the model) is in the
Kristin task: `generate_tag_map.py` + `verify_tag_map.py`.

### Pattern 1: Update Model with Period-Average Plant Data

```python
from neqsim import jneqsim

# After reading plant data with tagreader...
p_suction = get_plant_value(df_plant, TAG_MAP, 'comp_suction_P')
t_suction = get_plant_value(df_plant, TAG_MAP, 'comp_suction_T')

# Update NeqSim model with plant boundary conditions
inlet_stream = process.getUnit("Feed Stream")
inlet_stream.setPressure(float(p_suction), "bara")
inlet_stream.setTemperature(float(t_suction), "C")
process.run()
```

### Pattern 2: Comparison Table (Simulated vs Plant)

```python
import pandas as pd

comparison = []
for param, plant_val, sim_val, unit in [
    ('Suction P', plant_suction_P, sim_suction_P, 'bara'),
    ('Discharge P', plant_discharge_P, sim_discharge_P, 'bara'),
    ('Discharge T', plant_discharge_T, sim_discharge_T, '°C'),
    ('Power', plant_power, sim_power, 'MW'),
]:
    if not math.isnan(plant_val):
        delta = sim_val - plant_val
        delta_pct = delta / abs(plant_val) * 100 if abs(plant_val) > 0.01 else 0
        comparison.append({
            'Parameter': f'{param} ({unit})',
            'Plant': round(plant_val, 2),
            'Simulated': round(sim_val, 2),
            'Delta': round(delta, 2),
            'Delta %': round(delta_pct, 1),
        })

df_cmp = pd.DataFrame(comparison)
print(df_cmp.to_string(index=False))
```

### Pattern 3: Digital Twin Loop (Time-Stepping)

```python
import math

results = []
inlet_stream = process.getUnit("Feed Stream")
comp = process.getUnit("Compressor")

for i in range(0, len(df_plant), 1):
    row = df_plant.iloc[i]
    ts = df_plant.index[i]

    # Read plant inputs
    p_in = float(row[TAG_MAP['comp_suction_P']])
    t_in = float(row[TAG_MAP['comp_suction_T']])

    # Skip bad data
    if math.isnan(p_in) or p_in <= 0 or math.isnan(t_in) or t_in < -50:
        continue

    # Update model
    inlet_stream.setPressure(p_in, "bara")
    inlet_stream.setTemperature(t_in, "C")

    try:
        process.run()
        results.append({
            'timestamp': ts,
            'plant_power_MW': float(row[TAG_MAP['comp_power']]),
            'sim_power_MW': float(comp.getPower('MW')),
            'plant_discharge_T': float(row[TAG_MAP['comp_discharge_T']]),
            'sim_discharge_T': float(comp.getOutletStream().getTemperature('C')),
        })
    except Exception as e:
        pass  # Log and skip failed timesteps

df_results = pd.DataFrame(results)
```

### Pattern 4: Skip Every N-th Row for Speed

```python
STEP = 5  # Process every 5th row for faster prototyping
for i in range(0, len(df_plant), STEP):
    # ... same loop body ...
```

## Visualization Patterns

### Time-Series: Simulated vs Plant

```python
import matplotlib.pyplot as plt

fig, ax = plt.subplots(figsize=(14, 5))
ax.plot(df_results['timestamp'], df_results['plant_power_MW'],
        'b.-', label='Plant (actual)', alpha=0.8)
ax.plot(df_results['timestamp'], df_results['sim_power_MW'],
        'r.-', label='NeqSim (simulated)', alpha=0.8)
ax.set_ylabel('Power (MW)')
ax.set_xlabel('Time')
ax.set_title('Digital Twin: Simulated vs Plant Compressor Power')
ax.legend()
ax.grid(True, alpha=0.3)
plt.tight_layout()
```

### Parity Plot

```python
fig, ax = plt.subplots(figsize=(6, 6))
ax.scatter(df_results['plant_discharge_T'],
           df_results['sim_discharge_T'], alpha=0.5, s=20)
lims = [min(ax.get_xlim()[0], ax.get_ylim()[0]),
        max(ax.get_xlim()[1], ax.get_ylim()[1])]
ax.plot(lims, lims, 'k--', linewidth=1, label='Perfect match')
ax.set_xlabel('Plant Discharge T (°C)')
ax.set_ylabel('Simulated Discharge T (°C)')
ax.set_title('Parity Plot')
ax.set_aspect('equal')
ax.legend()
ax.grid(True, alpha=0.3)
```

### Model Accuracy Statistics

```python
error = (df_results['sim_power_MW'] - df_results['plant_power_MW']).abs()
print(f"Mean Absolute Error: {error.mean():.3f} MW")
print(f"Max Error:           {error.max():.3f} MW")
print(f"MAPE:                {error.mean() / df_results['plant_power_MW'].mean() * 100:.1f}%")
print(f"RMSE:                {((df_results['sim_power_MW'] - df_results['plant_power_MW'])**2).mean()**0.5:.3f} MW")
```

## Data Quality Best Practices

1. **Filter bad data with limits per tag** before feeding to NeqSim. Never use one rule
   for all tags: zero power, flow or speed is a stopped machine, and a Celsius temperature
   below zero is ordinary. Zero is impossible only for an absolute pressure (`bara`).
   Use `clean_plant_data` below.

2. **Mark machine states and frozen signals, do not delete them.** `clean_plant_data` adds a
   `running` column and returns suspect frozen samples separately. Take performance averages
   over `running == 1`, and report the stopped time beside them.

3. **Use `get_status=True`** to get data quality flags and filter out bad/suspect data:
   ```python
   df = c.read(tags, start, end, 60, get_status=True)
   # Keep only good data (status 0)
   for tag in tags:
       status_col = f"{tag}_status"
       if status_col in df.columns:
           df.loc[df[status_col] != 0, tag] = np.nan
   ```

4. **Handle NaN in every loop** — plant data always has gaps:
   ```python
   if math.isnan(p_in) or p_in <= 0:
       p_in = DESIGN_INLET_P  # fallback to design value
   ```

### Cleaning Function

Set `TAG_LIMITS` and `RUNNING_ABOVE` from the instrument ranges, in the unit of each tag. The
numbers below are examples for the compressor tag map.

```python
import numpy as np
import pandas as pd

# Lowest and highest credible reading of each tag, both included.
TAG_LIMITS = {
    'comp_suction_P':   (0.01, 150.0),     # bara: zero absolute pressure is impossible
    'comp_discharge_P': (0.01, 300.0),     # bara
    'comp_suction_T':   (-50.0, 300.0),    # degC: below zero is ordinary
    'comp_discharge_T': (-50.0, 300.0),    # degC
    'comp_flow':        (-500.0, 200000.0),  # kg/hr: zero is a stop, and a meter
    'comp_power':       (-0.1, 20.0),        # MW     at standstill can read a
    'comp_speed':       (-20.0, 15000.0),    # RPM    little below zero
}
# The machine runs when these readings are above the value, and is stopped otherwise.
RUNNING_ABOVE = {'comp_power': 0.1, 'comp_speed': 500.0}


def clean_plant_data(df_raw, tag_map, limits, running_above, frozen_samples=12):
    """Remove impossible readings, and mark (not remove) stops and frozen signals.

    Args:
        df_raw: DataFrame from tagreader, one column per historian tag
        tag_map: Dictionary mapping logical names to historian tags
        limits: Logical name -> (lowest, highest) credible reading
        running_above: Logical name -> reading above which the machine runs
        frozen_samples: Equal readings in a row that make a signal suspect

    Returns:
        (df_clean, frozen): the cleaned data with a 'running' column (1 running,
        0 stopped, NaN unknown), and a True/False table of suspect frozen samples
    """
    tags = {name: tag for name, tag in tag_map.items() if tag in df_raw.columns}
    missing = sorted(set(tags) - set(limits))
    if missing:
        raise ValueError(f"No limits given for: {missing}")
    if frozen_samples < 2:
        raise ValueError("frozen_samples must be at least 2")

    # Historians can return text such as "Bad Input"; it becomes NaN here.
    df_clean = df_raw.copy()
    for name, tag in tags.items():
        values = pd.to_numeric(df_raw[tag], errors='coerce')
        df_clean[tag] = values.where(values.between(*limits[name]))

    # Every indicator with a reading votes 1 (running) or 0 (stopped). If they disagree,
    # the mean lies between 0 and 1 and the state is unknown.
    votes = pd.DataFrame({
        name: (df_clean[tags[name]] > threshold).astype(float).where(df_clean[tags[name]].notna())
        for name, threshold in running_above.items() if name in tags
    }, index=df_clean.index, dtype=float)
    running = votes.mean(axis=1)
    running = running.where(running.isin([0.0, 1.0]))

    # A new run starts where the reading changes or valid readings are interrupted.
    # Counting each contiguous run tests its first samples too, which a rolling window
    # leaves untested. A run is suspect only if the machine was not stopped all the time.
    frozen = pd.DataFrame(False, index=df_clean.index, columns=list(tags.values()))
    for tag in tags.values():
        values = df_clean[tag]
        changed = values.diff().abs() > 1e-9 * values.abs()
        interrupted = values.isna() | values.shift().isna()
        run_id = (changed | interrupted).cumsum().to_numpy()
        long_run = values.groupby(run_id).transform('count') >= frozen_samples
        in_service = (values.notna() & (running != 0)).groupby(run_id).transform('any')
        frozen[tag] = values.notna() & long_run & in_service

    df_clean['running'] = running
    return df_clean, frozen


def print_cleaning_report(df_raw, df_clean, frozen, tag_map):
    """Show what the cleaning did to each tag, so that a wrong limit is seen."""
    for name, tag in tag_map.items():
        if tag not in df_raw.columns:
            print(f"{name} ({tag}): NOT IN THE DATA")
            continue
        raw, kept = df_raw[tag].notna().sum(), df_clean[tag].notna().sum()
        print(f"{name} ({tag}): {raw} readings, {raw - kept} outside the limits, "
              f"{frozen[tag].sum()} suspect frozen")
        if kept < 0.5 * raw:
            print("  WARNING: more than half removed. Check the limits and the unit.")
    state = df_clean['running']
    print(f"Running {(state == 1).sum()}, stopped {(state == 0).sum()}, "
          f"unknown {state.isna().sum()} of {len(state)} samples")
```

- **Frozen is a suspicion.** Historian compression also repeats a steady value. A missing or invalid
  sample interrupts the run; separated readings are not evidence of a continuous freeze. Compare with a
  second instrument before removing it with `df_clean.mask(frozen)`. Mark the tag as
  unqualified if you cannot decide.
- **Unknown state:** the indicators disagree, or none has a reading. Do not count it as stopped.
- **Averages:** use `df_clean[df_clean['running'] == 1]` for performance, for example in
  `get_plant_value`. The mean over all samples includes the stops.
- **Gauge pressure** (`barg`) needs its own limits: 0 barg is an ordinary reading.

## Deployment Workflow (NeqSimLive)

After local validation, the model can go live:

```
Step 1-4: Local Development
  ├── Build NeqSim model
  ├── Read historian data via tagreader
  ├── Compare model vs plant
  └── Tune model parameters

Step 5: NeqSimAPI or another deployment target
    └── Deploy model as a REST endpoint in the user's environment

Step 6: Live Digital Twin
  ├── Sigma: auto-connects PI/Aspen tags to NeqSimAPI
  ├── IOC CalcEngine: alternative connector
  └── Results written back to PI/Aspen/Omnia

Step 7: What-If / Prediction
  ├── Run calibrated model with future scenarios
  ├── Predict capacity at declining reservoir pressure
  └── Generate VFP tables for reservoir simulation
```

## Document Repository -> Tagreader -> CSV -> NeqSim Pipeline

When engineering tasks involve real plant equipment, the full data integration
pipeline flows from engineering document retrieval through historian data to NeqSim
simulation. All outputs go inside the task folder.

```
Documents (tag search)  ->  Tagreader (historian read)  ->  CSV snapshot  ->  NeqSim
        ↓                      ↓                            ↓                            ↓
  references/           references/                   references/                  step2_analysis/
  ├── *.pdf             ├── plant_data_raw.csv        ├── plant_data_cleaned.csv   └── notebook.ipynb
  └── manifest.json     └── tag_mapping.json          └── digital_twin_results.csv
```

### End-to-End Example

```python
import os, json, pathlib
import pandas as pd
import numpy as np
from neqsim import jneqsim

# ── 0. Resolve task paths ──
NOTEBOOK_DIR = pathlib.Path(globals().get(
    "__vsc_ipynb_file__", os.path.abspath("step2_analysis/notebook.ipynb")
)).resolve().parent
TASK_DIR = NOTEBOOK_DIR.parent
REFS_DIR = TASK_DIR / "step1_scope_and_research" / "references"
FIGURES_DIR = TASK_DIR / "figures"
REFS_DIR.mkdir(parents=True, exist_ok=True)
FIGURES_DIR.mkdir(exist_ok=True)

# ── 1. Document repository: retrieve documents for equipment tags ──
# (Run from terminal before notebook, or use a private retrieval backend)
# Use the project's private document retrieval command or place documents
# directly in REFS_DIR before running the notebook.

# ── 2. TAG MAP: define logical names → historian tags ──
TAG_MAP = {
    'comp_suction_P':    'PLANT-35PT0101A.PV',
    'comp_discharge_P':  'PLANT-35PT0101B.PV',
    'comp_suction_T':    'PLANT-35TT0101A.PV',
    'comp_discharge_T':  'PLANT-35TT0101B.PV',
    'comp_flow':         'PLANT-35FT0101.PV',
    'comp_power':        'PLANT-35JI0101.PV',
    'comp_speed':        'PLANT-35SI0101.PV',
}

# Save tag mapping
with open(str(REFS_DIR / "tag_mapping.json"), "w") as f:
    json.dump(TAG_MAP, f, indent=2)

# ── 3. TAGREADER: read historian data ──
import tagreader
c = tagreader.IMSClient("MY_PI_SOURCE", "piwebapi")
c.connect()

tags = list(TAG_MAP.values())
start = "01.06.2025 06:00:00"
end   = "15.06.2025 06:00:00"
df_raw = c.read(tags, start, end, 300)  # 5-min interpolated

# ── 4. CSV: save raw data (reproducible snapshot) ──
csv_raw = REFS_DIR / "plant_data_raw.csv"
df_raw.to_csv(str(csv_raw))
print(f"Raw data: {len(df_raw)} rows → {csv_raw}")

# ── 5. CLEAN: filter bad data, save cleaned CSV ──
# Copy TAG_LIMITS, RUNNING_ABOVE, clean_plant_data and print_cleaning_report from
# "Cleaning Function" above into the notebook first, and set the limits for your tags.
df_clean, frozen = clean_plant_data(df_raw, TAG_MAP, TAG_LIMITS, RUNNING_ABOVE)
print_cleaning_report(df_raw, df_clean, frozen, TAG_MAP)

df_clean = df_clean.dropna(how='all')
csv_clean = REFS_DIR / "plant_data_cleaned.csv"
df_clean.to_csv(str(csv_clean))
print(f"Cleaned data: {len(df_clean)} rows → {csv_clean}")

# ── 6. NEQSIM: build model and compare against plant ──
SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
Stream = jneqsim.process.equipment.stream.Stream
Compressor = jneqsim.process.equipment.compressor.Compressor
ProcessSystem = jneqsim.process.processmodel.ProcessSystem

fluid = SystemSrkEos(273.15 + 25.0, 30.0)
fluid.addComponent("methane", 0.90)
fluid.addComponent("ethane", 0.05)
fluid.addComponent("propane", 0.03)
fluid.addComponent("CO2", 0.02)
fluid.setMixingRule("classic")

feed = Stream("Feed", fluid)
comp = Compressor("Compressor", feed)
comp.setOutletPressure(90.0)
process = ProcessSystem()
process.add(feed)
process.add(comp)

# Digital twin loop: compare model vs plant
results = []
for i in range(0, len(df_clean), 6):  # every 30 min
    row = df_clean.iloc[i]
    if row['running'] != 1:
        continue  # a stopped machine has no performance to compare
    p_in = float(row.get(TAG_MAP['comp_suction_P'], np.nan))
    t_in = float(row.get(TAG_MAP['comp_suction_T'], np.nan))
    if np.isnan(p_in) or np.isnan(t_in) or p_in <= 0:
        continue
    feed.setPressure(p_in, "bara")
    feed.setTemperature(t_in, "C")
    try:
        process.run()
        results.append({
            'timestamp': df_clean.index[i],
            'plant_power_MW': float(row.get(TAG_MAP['comp_power'], np.nan)),
            'sim_power_MW': float(comp.getPower('MW')),
            'plant_discharge_T_C': float(row.get(TAG_MAP['comp_discharge_T'], np.nan)),
            'sim_discharge_T_C': float(comp.getOutletStream().getTemperature('C')),
        })
    except Exception:
        pass

# ── 7. CSV: save comparison results ──
df_results = pd.DataFrame(results)
csv_results = REFS_DIR / "digital_twin_results.csv"
df_results.to_csv(str(csv_results), index=False)
print(f"Digital twin results: {len(df_results)} points → {csv_results}")
```

### What Gets Saved Where

| File | Location | Content | Purpose |
|------|----------|---------|---------|
| `*.pdf` | `references/` | Engineering drawings and datasheets | Vendor data extraction |
| `document_retrieval_manifest.json` | `references/` | Document retrieval traceability | Provenance |
| `tag_mapping.json` | `references/` | Logical name → PI/IP.21 tag | Reproducibility |
| `plant_data_raw.csv` | `references/` | Raw historian snapshot | Offline rerun |
| `plant_data_cleaned.csv` | `references/` | Quality-filtered data with a `running` column | Analysis input |
| `digital_twin_results.csv` | `references/` | Simulated vs measured | Model validation |
| `*.png` | `figures/` | Converted PDF pages + plots | Report figures |

### Rerunning Without Historian Access

Once CSVs are saved, analysis can be repeated without network/historian:

```python
# Load saved data — no tagreader or historian needed
df_plant = pd.read_csv(str(REFS_DIR / "plant_data_cleaned.csv"),
                        index_col=0, parse_dates=True)
with open(str(REFS_DIR / "tag_mapping.json")) as f:
    TAG_MAP = json.load(f)

# Continue with NeqSim model...
```

This makes the task fully **self-contained and portable** — zip the task
folder and anyone can reproduce the analysis.

## Common Pitfalls

| Pitfall | Solution |
|---------|----------|
| `ModuleNotFoundError: tagreader` | `pip install tagreader` |
| SSL verification errors | `verify_ssl=False` or add corporate root certs |
| Empty DataFrame returned | Check tag names (case-sensitive), time range, and data source |
| `NaN` or missing columns | Tag may not exist on that source; use `c.search()` to verify |
| Auth failures | Ensure Kerberos ticket is valid (`klist`), or supply custom auth |
| Timezone confusion | Specify `tz` parameter in `IMSClient` constructor |
| Java type errors when passing plant values to NeqSim | Always use `float(value)` — Python numpy types don't auto-convert |
| Cold temperatures or stops missing after cleaning | A `<= 0` filter was used on every tag. Use `clean_plant_data` with limits per tag and compare the number of readings before and after |
| Model diverges with noisy plant data | Filter outliers and validate inputs before each `process.run()` |
| Long read (hundreds of days of hourly data, several tags) returns an empty frame or `n=0` for some tags | The request timed out silently. Read in 60-90 day chunks per tag group, concat, and assert per-tag `n > 0` before using the column; do not treat `n=0` as "no data" |
| A tag looks valid but never moves (`series.nunique() == 1`, e.g. a pressure stuck at one value) | Flag as suspect; corroborate with independent instrumentation or historian status before exclusion. If unresolved, mark the tag unqualified and record the data gap. |
| Historian flow tag disagrees with the allocated/fiscal rate by a constant factor (e.g. 1/3.6) | Unit/basis difference (Sm3/h vs m3/h, per-train, uncorrected). Use the tag only for shares/ratios and take absolute rates from allocation (PDM); record the factor as a data gap |
| A tag number looks like a process temperature but the value does not match the process (e.g. TT-592A/B/C read as heating-medium supply, actually motor winding temperature) | Read what the tag measures from the instrument documents first (SAS signal list or instrument index, package P&ID); never infer meaning from a value range or a tag-number pattern. Check any old P&ID design table against the current datasheet and the historian (a 60/70 C hot-side table was from the replaced R22 plant; the loop is at 30-40 C) and close a model-vs-plant comparison on at least two independent sides before calling the mapping verified |

## Root Cause Analysis Integration

Tagreader data feeds directly into the `neqsim.process.diagnostics.RootCauseAnalyzer`
for automated equipment diagnosis. See `neqsim-root-cause-analysis` skill for
the full framework.

**When the symptom / cause is unknown**, do not stop at reading tags — chain
`neqsim-plant-data → neqsim-autonomous-investigation → neqsim-root-cause-analysis`.
Pull *all* relevant tags (not just the one named), hand the whole tag map to
`RootCauseAnalyzer.analyzeAutonomous()` (or the MCP `runRootCauseAnalysis` with
`symptom` omitted / `"AUTO"`), and let it detect anomalies, discover lead-lag
relationships, and rank causes on its own. See the `neqsim-autonomous-investigation`
skill for the observe -> hypothesize -> test loop.

### Tagreader to RCA Workflow

```python
import tagreader
import pandas as pd
import json

# 1. Tag mapping from P&ID / STID (parameter name → historian tag)
tag_map = {
    "VT-101.PV": "vibration_mm_s",
    "TT-101.PV": "discharge_temp_C",
    "PT-101.PV": "suction_pressure_bara",
    "FT-101.PV": "mass_flow_kg_hr",
    "JI-101.PV": "power_kW",
}

# 2. Pull data from historian
c = tagreader.IMSClient("plant-server", "piwebapi")
df = c.read(list(tag_map.keys()), "2025-06-01", "2025-06-15")
df = df.rename(columns=tag_map)

# 3. Save to task folder for reproducibility
csv_path = TASK_DIR / "step1_scope_and_research" / "references" / "historian_export.csv"
df.to_csv(str(csv_path), index=True)

# 4. Convert to CSV string for RCA input
historian_csv = df.reset_index().to_csv(index=False)

# 5. Build RCA input JSON
rca_input = {
    "processJson": json.dumps(process_json),
    "equipmentName": "Compressor-1",
    "symptom": "HIGH_VIBRATION",
    "historianCsv": historian_csv,
    "simulationEnabled": True,
    "designLimits": {
        "vibration_mm_s": [None, 7.1],
        "discharge_temp_C": [None, 180.0],
    },
    "stidData": {
        "tagreaderSource": "PI Web API: " + ", ".join(tag_map.keys()),
        "sourceReference": "DS-K-101 rev.C",
    },
}

# 6. Run RCA
RootCauseRunner = ns.JClass("neqsim.mcp.runners.RootCauseRunner")
result = json.loads(str(RootCauseRunner.run(json.dumps(rca_input))))
```

### Key Points

- **Tag mapping** links plant tags to the parameter names used in hypothesis
  fingerprints (e.g., `vibration`, `bearingTemperature`, `lubeOilPressure`)
- **CSV format**: first column is timestamp (seconds or datetime), remaining
  columns are parameter names — this is what `EvidenceCollector.loadFromCsv()` expects
- **Source traceability**: include `tagreaderSource` in `stidData` so the RCA
  report links each evidence item to the original historian tag
- **Reproducibility**: always save the historian export CSV to
  `step1_scope_and_research/references/` so the analysis can be rerun offline

## Identified Dynamics from Plant Data (TimeSeriesAnalysis)

A steady NeqSim model has no time constants, and a historian trend has no thermodynamics. `neqsim-dynamic-model-identification` (community skill; equinor/TimeSeriesAnalysis through pythonnet) joins them:

- **Identification:** gain, time constant and delay, PID tuning and closed-loop disturbance from historian windows, with a usability verdict per result. Read raw windows with excitation; hourly averages do not resolve loop dynamics.
- **Exception-stored data:** set `hold` on raw tags from exception-stored historians (a gap means "unchanged within the deadband") and on setpoints.
- **Physics residuals:** `neqsim_bridge.automation_evaluator` reuses the `automation_address` values of the `OperationalTagMap`. `physics_residuals` compares each `BENCHMARK` tag with NeqSim at the same observed inputs. `two_residual_diagnosis` separates equipment change from instrument fault using two independent tags.
- **Gain check:** `steady_gains` and `compare_gains` check identified gains against the model; a mismatch points to tag, unit or flow-basis errors first.

Worked example: [NeqSim x TimeSeriesAnalysis notebook](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/advanced_analytics/neqsim_timeseriesanalysis_large_process.ipynb).

## Coupled production restart holdout

Use the [event measurement workflow](../../../examples/production-decision/README.md#comparing-a-held-out-restart-event) for measured manifold and separator pressure, arrival temperature, levels and riser phase rates. Record rate averaging windows and align point observations to the end of the physical step. Declare origin, instrument tag, units, source and a tolerance for every observation. Review the coverage as well as the error: an unpaired pressure or arrival-temperature sample cannot support model qualification.
