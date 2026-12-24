"""Focused packaged-MCP qualification for bounded canonical flowsheet studies."""

import json
import subprocess
import sys
import time
from pathlib import Path

TESTS_ROOT = Path(__file__).resolve().parents[1]
if str(TESTS_ROOT) not in sys.path:
    sys.path.insert(0, str(TESTS_ROOT))

from support.mcp_test_client import require
from test_artifact_version_contract import mcp_runner_jar

JAR = str(mcp_runner_jar())


class McpClient:
    def __init__(self):
        self.proc = None
        self.message_id = 0

    def send(self, message):
        self.proc.stdin.write(json.dumps(message) + "\n")
        self.proc.stdin.flush()

    def receive(self):
        line = self.proc.stdout.readline()
        require(line, "MCP server closed stdout unexpectedly")
        return json.loads(line)

    def start(self):
        self.proc = subprocess.Popen(
            ["java", "-jar", JAR],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        self.message_id += 1
        self.send(
            {
                "jsonrpc": "2.0",
                "id": self.message_id,
                "method": "initialize",
                "params": {
                    "protocolVersion": "2025-11-25",
                    "capabilities": {},
                    "clientInfo": {
                        "name": "neqsim-flowsheet-study-contract-test",
                        "version": "1.0",
                    },
                },
            }
        )
        require("result" in self.receive(), "MCP initialize failed")
        self.send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        time.sleep(0.2)

    def call(self, name, arguments):
        self.message_id += 1
        self.send(
            {
                "jsonrpc": "2.0",
                "id": self.message_id,
                "method": "tools/call",
                "params": {"name": name, "arguments": arguments},
            }
        )
        response = self.receive()
        content = response.get("result", {}).get("content", [])
        require(content, "MCP call returned no content", response)
        return json.loads(content[0].get("text", "{}"))

    def list_tools(self):
        self.message_id += 1
        self.send(
            {
                "jsonrpc": "2.0",
                "id": self.message_id,
                "method": "tools/list",
                "params": {},
            }
        )
        return self.receive().get("result", {}).get("tools", [])

    def close(self):
        if self.proc is None:
            return
        self.proc.stdin.close()
        try:
            self.proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.proc.terminate()
            self.proc.wait(timeout=10)


def payload(response):
    data = response.get("data") if isinstance(response, dict) else None
    return data if isinstance(data, dict) else response


def model():
    return {
        "fluid": {
            "model": "SRK",
            "temperature": 298.15,
            "pressure": 20.0,
            "mixingRule": "classic",
            "components": {"methane": 0.95, "CO2": 0.05},
        },
        "process": [
            {
                "type": "Stream",
                "name": "feed",
                "properties": {"flowRate": [1000.0, "kg/hr"]},
            },
            {
                "type": "Compressor",
                "name": "K",
                "inlet": "feed",
                "properties": {"outletPressure": [40.0, "bara"]},
            },
        ],
    }


def product_request():
    return {
        "model": model(),
        "constraints": [{"path": "feed", "method": "CO2_molPct", "max": 5.1}],
    }


def optimization_request():
    request = product_request()
    request["variables"] = [
        {"path": "K.outletPressure", "min": 30.0, "max": 40.0, "points": 2}
    ]
    request["objective"] = [{"path": "K", "method": "shaftKW", "weight": 1.0}]
    return request


def invoke(client, tool, request):
    return client.call(tool, {"studyJson": json.dumps(request)})


def test_discovery_boundaries(client):
    tools = {tool.get("name"): tool for tool in client.list_tools()}
    product = tools.get("checkProductSpecs", {}).get("description", "")
    optimization = tools.get("runOptimization", {}).get("description", "")
    require(
        "canonical single-area process model" in product
        and "does not validate model or property accuracy" in product
        and "safe operating limits" in product
        and "accountable engineering approval" in product,
        "product-specification discovery boundary drifted",
        tools.get("checkProductSpecs"),
    )
    require(
        "Maximum 256 trials" in optimization
        and "does not establish a local or global optimum" in optimization
        and "plant control" in optimization
        and "accountable approval" in optimization,
        "optimization discovery boundary drifted",
        tools.get("runOptimization"),
    )


def test_deterministic_product_screening(client):
    request = product_request()
    first = invoke(client, "checkProductSpecs", request)
    second = invoke(client, "checkProductSpecs", request)
    data = payload(first)
    second_data = payload(second)
    history = data.get("history", [])
    reading = history[0].get("readings", [{}])[0] if history else {}
    require(
        data == second_data
        and first.get("status") == "success"
        and second.get("status") == "success"
        and first.get("validation", {}).get("valid") is True
        and second.get("validation", {}).get("valid") is True
        and len(history) == 1
        and history[0].get("feasible") is True
        and abs(reading.get("value", 0.0) - 5.0) < 1.0e-9
        and abs(reading.get("maxSlack", 0.0) - 0.1) < 1.0e-9,
        "deterministic product screening contract failed",
        first,
    )


def test_bounded_grid_optimization(client):
    response = invoke(client, "runOptimization", optimization_request())
    data = payload(response)
    history = data.get("history", [])
    best = data.get("best", {})
    settings = best.get("settings", {}).get("K.outletPressure", [])
    require(
        response.get("status") == "success"
        and response.get("validation", {}).get("valid") is True
        and len(history) == 2
        and settings[:1] == [30.0]
        and history[0].get("feasible") is True
        and history[1].get("objective", 0.0) > history[0].get("objective", 0.0)
        and "variable bound" in data.get("warning", ""),
        "bounded grid optimization contract failed",
        response,
    )


def test_fail_closed_inputs(client):
    no_checks = {"model": model()}
    oversized = optimization_request()
    oversized["variables"][0]["points"] = 257
    misspelled = product_request()
    misspelled["constraints"][0]["maximum"] = misspelled["constraints"][0].pop("max")
    wrong_unit = optimization_request()
    wrong_unit["constraints"][0]["unit"] = "ppm"
    for tool, request in (
        ("checkProductSpecs", no_checks),
        ("runOptimization", oversized),
        ("checkProductSpecs", misspelled),
        ("runOptimization", misspelled),
        ("runOptimization", wrong_unit),
    ):
        response = invoke(client, tool, request)
        require(
            response.get("status") == "error"
            and response.get("validation", {}).get("valid") is False,
            f"{tool} invalid input did not fail closed",
            response,
        )


def test_inventory_promotion(client):
    capabilities = payload(client.call("getCapabilities", {}))
    inventory = capabilities.get("phase0EvidenceInventory", {})
    limitations = inventory.get("knownLimitations", {})
    records = limitations.get("coverageRecords", {})
    product = records.get("checkProductSpecs", {})
    optimization = records.get("runOptimization", {})
    characterization = records.get("characterizeFluid", {})
    require(
        inventory.get("inventoryVersion") == "1.53"
        and limitations.get("contractTestedToolCount") == 54
        and limitations.get("confirmedGapToolCount") == 0
        and limitations.get("contractPromotionCandidateCount") == 0
        and product.get("coverageStatus") == "CONTRACT_TESTED"
        and optimization.get("coverageStatus") == "CONTRACT_TESTED"
        and product.get("contractEvidenceCount") == 6
        and optimization.get("contractEvidenceCount") == 6
        and "neqsim-mcp-server/tests/protocol/test_flowsheet_study_protocol.py"
        in product.get("contractEvidenceSources", [])
        and "neqsim-mcp-server/tests/protocol/test_flowsheet_study_protocol.py"
        in optimization.get("contractEvidenceSources", [])
        and characterization.get("coverageStatus") == "CONTRACT_TESTED",
        "flowsheet-study inventory promotion drifted",
        limitations,
    )


def main():
    client = McpClient()
    tests = [
        ("discovery boundaries", test_discovery_boundaries),
        ("deterministic product screening", test_deterministic_product_screening),
        ("bounded grid optimization", test_bounded_grid_optimization),
        ("fail-closed inputs", test_fail_closed_inputs),
        ("inventory promotion", test_inventory_promotion),
    ]
    try:
        client.start()
        for name, test in tests:
            test(client)
            print(f"PASS: {name}")
    finally:
        client.close()


if __name__ == "__main__":
    main()
