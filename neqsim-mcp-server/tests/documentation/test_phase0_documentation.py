"""Check that current Phase 0 documentation matches canonical source accounting."""

import ast
import re
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[3]
SOURCE_PATH = (
    REPOSITORY_ROOT / "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/McpEvidenceInventory.java"
)
PROTOCOL_PATH = REPOSITORY_ROOT / "neqsim-mcp-server/tests/protocol/test_mcp_server.py"
SURFACE_PATH = REPOSITORY_ROOT / "neqsim-mcp-server/docs/SURFACE_INVENTORY.md"
FOUNDATION_PATH = REPOSITORY_ROOT / "neqsim-mcp-server/docs/FOUNDATION_TRACEABILITY.md"
API_PATH = REPOSITORY_ROOT / "neqsim-mcp-server/docs/API_REFERENCE.md"
PLUGIN_PATH = (
    REPOSITORY_ROOT / "neqsim-mcp-server/docs/evidence/PLUGIN_EXECUTION_CONTRACT.md"
)
MCP_MODULE_ROOT = REPOSITORY_ROOT / "neqsim-mcp-server"
PROTOCOL_TEST_ROOT = MCP_MODULE_ROOT / "tests/protocol"
SUPPORT_HELPER_PATH = MCP_MODULE_ROOT / "tests/support/mcp_test_client.py"


def require(text, expected, path):
    """Require one current-state phrase in a source or documentation file."""
    if expected not in text:
        raise AssertionError(
            f"{path}: missing expected current-state text: {expected!r}"
        )


def require_groups(text, pattern, expected, path, label):
    """Require a parsed current-state summary to match canonical accounting."""
    match = re.search(pattern, text, re.MULTILINE)
    if match is None:
        raise AssertionError(f"{path}: missing {label}")
    if match.groups() != expected:
        raise AssertionError(
            f"{path}: stale {label}: {match.groups()!r}; expected {expected!r}"
        )


root_level_tests = sorted(MCP_MODULE_ROOT.glob("test_*.py"))
if root_level_tests:
    raise AssertionError(
        "MCP Python tests must live under tests/protocol or tests/documentation: "
        + ", ".join(str(path) for path in root_level_tests)
    )
require(
    SUPPORT_HELPER_PATH.read_text(encoding="utf-8"), "def require(", SUPPORT_HELPER_PATH
)

source = SOURCE_PATH.read_text(encoding="utf-8")
# Check Java source accounting before the expensive core/server build as well.
java_test_root = REPOSITORY_ROOT / "neqsim-mcp-server/src/test/java/neqsim/mcp"
java_test_class_count = sum(
    1 for path in java_test_root.rglob("*Test.java") if path.is_file()
)
require(
    source,
    f"int JAVA_TEST_CLASS_COUNT = {java_test_class_count};",
    SOURCE_PATH,
)
# Recount the harness before packaging so newly added scenarios cannot leave
# the published evidence inventory and its documentation silently out of date.
protocol_tree = ast.parse(PROTOCOL_PATH.read_text(encoding="utf-8"))
protocol_scenario_count = sum(
    isinstance(node, ast.FunctionDef) and node.name.startswith("test_")
    for node in protocol_tree.body
)
require(
    source,
    f"int PROTOCOL_SCENARIO_COUNT = {protocol_scenario_count};",
    SOURCE_PATH,
)
require(source, 'inventory.addProperty("inventoryVersion", "1.53")', SOURCE_PATH)
require(
    source,
    "All 74 tools have coverage records. 54 are CONTRACT_TESTED and none remain "
    "CONFIRMED_GAP; scientific validation remains incomplete",
    SOURCE_PATH,
)
require(source, 'case "runSIL":', SOURCE_PATH)
require(source, 'case "compareProcesses":', SOURCE_PATH)
require(source, 'case "runBarrierRegister":', SOURCE_PATH)
require(source, 'case "runRelief":', SOURCE_PATH)
require(source, 'case "runOperationalStudy":', SOURCE_PATH)
require(source, 'case "runProcessLoop":', SOURCE_PATH)
require(source, 'case "characterizeFluid":', SOURCE_PATH)
require(source, 'case "checkProductSpecs":', SOURCE_PATH)
require(source, 'case "runOptimization":', SOURCE_PATH)
require(source, 'case "designUtilities":', SOURCE_PATH)
require(source, 'case "runChemistry":', SOURCE_PATH)
require(source, 'case "runFlareNetwork":', SOURCE_PATH)
require(source, 'case "runHAZOP":', SOURCE_PATH)
require(source, 'case "runHazopScenario":', SOURCE_PATH)
require(source, 'case "runSafetySystemPerformance":', SOURCE_PATH)
require(source, 'case "runOpenDrainReview":', SOURCE_PATH)
require(source, 'case "runNorsokS001Clause10Review":', SOURCE_PATH)

# Every protocol harness, including the primary harness itself, must freeze
# the current inventory. Otherwise CI can pass the focused checks and only
# discover stale accounting at the final comprehensive regression.
expected_inventory = {
    "javaTestClassCount": java_test_class_count,
    "inventoryVersion": "1.53",
    "contractTestedToolCount": 54,
    "confirmedGapToolCount": 0,
}
for focused_path in [PROTOCOL_PATH] + sorted(
    PROTOCOL_PATH.parent.glob("test_*_protocol.py")
):
    focused_tree = ast.parse(focused_path.read_text(encoding="utf-8"))
    for node in ast.walk(focused_tree):
        if not isinstance(node, ast.Compare) or len(node.ops) != 1:
            continue
        call = node.left
        if (
            not isinstance(node.ops[0], ast.Eq)
            or not isinstance(call, ast.Call)
            or not isinstance(call.func, ast.Attribute)
            or call.func.attr != "get"
            or not call.args
            or not isinstance(call.args[0], ast.Constant)
        ):
            continue
        field = call.args[0].value
        if field not in expected_inventory:
            continue
        actual = ast.literal_eval(node.comparators[0])
        if actual != expected_inventory[field]:
            raise AssertionError(
                f"{focused_path}:{node.lineno}: stale {field} expectation "
                f"{actual!r}; expected {expected_inventory[field]!r}"
            )

surface = SURFACE_PATH.read_text(encoding="utf-8")
require(surface, f"| MCP Java test classes | {java_test_class_count} |", SURFACE_PATH)
require(surface, f"{java_test_class_count} JUnit test classes", SURFACE_PATH)
require_groups(
    surface,
    r"as the primary harness: version `([^`]+)`, (\d+) contract-tested tools "
    r"and (\d+) confirmed\ngaps?\.",
    ("1.53", "54", "0"),
    SURFACE_PATH,
    "focused-harness inventory summary",
)
require_groups(
    surface,
    r"\| Trust coverage records \| 74 = 20 explicit benchmark \+ "
    r"(\d+) bounded contract-tested software contracts \+ (\d+) confirmed gaps? \|",
    ("54", "0"),
    SURFACE_PATH,
    "trust-coverage table row",
)
require_groups(
    surface,
    r"No candidate is queued in inventory ([0-9.]+);",
    ("1.53",),
    SURFACE_PATH,
    "promotion-candidate version",
)
require_groups(
    surface,
    r"now reconciles inventory ([0-9.]+) with 20/(\d+)/(\d+) coverage accounting",
    ("1.53", "54", "0"),
    SURFACE_PATH,
    "API-inspection reconciliation",
)
require(
    surface,
    "among its fifty-four bounded software contracts and requires no confirmed gap.",
    SURFACE_PATH,
)
require(
    surface, f"| MCP protocol scenarios | {protocol_scenario_count} |", SURFACE_PATH
)
require(surface, f"{protocol_scenario_count} named scenarios", SURFACE_PATH)
require(
    surface,
    "scientifically validated: no record remains\n"
    "`CONFIRMED_GAP`, all fifty-four generic records are `CONTRACT_TESTED`",
    SURFACE_PATH,
)

foundation = FOUNDATION_PATH.read_text(encoding="utf-8")
contract_line = next(
    (
        line
        for line in foundation.splitlines()
        if line.startswith("- Fifty-four bounded software contracts")
    ),
    None,
)
if contract_line is None:
    raise AssertionError(f"{FOUNDATION_PATH}: missing current 54-contract summary")
contract_tools = re.findall(r"`([A-Za-z][A-Za-z0-9]+)`", contract_line)
if (
    len(contract_tools) != 54
    or "runSIL" not in contract_tools
    or "runBarrierRegister" not in contract_tools
    or "runRelief" not in contract_tools
    or "runOperationalStudy" not in contract_tools
    or "compareProcesses" not in contract_tools
    or "runProcessLoop" not in contract_tools
    or "characterizeFluid" not in contract_tools
    or "checkProductSpecs" not in contract_tools
    or "runOptimization" not in contract_tools
    or "designUtilities" not in contract_tools
    or "runChemistry" not in contract_tools
    or "runFlareNetwork" not in contract_tools
    or "runHAZOP" not in contract_tools
    or "runHazopScenario" not in contract_tools
    or "runSafetySystemPerformance" not in contract_tools
    or "runOpenDrainReview" not in contract_tools
    or "runNorsokS001Clause10Review" not in contract_tools
):
    raise AssertionError(
        f"{FOUNDATION_PATH}: expected 54 named contracts including runSIL, runBarrierRegister, runRelief, runOperationalStudy, compareProcesses, runProcessLoop, characterizeFluid, checkProductSpecs, runOptimization, designUtilities, runChemistry, runFlareNetwork, runHAZOP, and runHazopScenario, "
        f"found {len(contract_tools)}"
    )
require(foundation, "- No tool remains `CONFIRMED_GAP`", FOUNDATION_PATH)

api_reference = API_PATH.read_text(encoding="utf-8")
require(
    api_reference,
    "all 74 tools\nhave coverage records, but only 20 have tool-specific trust pages; all "
    "54 generic-fallback tools have\nbounded `CONTRACT_TESTED` evidence and none "
    "remain `CONFIRMED_GAP`",
    API_PATH,
)

plugin_contract = PLUGIN_PATH.read_text(encoding="utf-8")
require(
    plugin_contract,
    "Current inventory `1.53 / 20 explicit + 54 contract-tested + 0\n" "confirmed gaps`",
    PLUGIN_PATH,
)

print(
    "Phase 0 documentation accounting is consistent: 1.53 / 20 + 54 + 0; "
    f"{protocol_scenario_count} primary protocol scenarios"
)
