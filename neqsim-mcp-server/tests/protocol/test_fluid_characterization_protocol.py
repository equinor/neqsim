"""Focused packaged-MCP qualification for bounded fluid characterization."""

import json
import math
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
VOLVE = Path("examples/volve-single-flash.json")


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
            stderr=None,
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
                        "name": "neqsim-fluid-characterization-contract-test",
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


def volve_request():
    return json.loads(VOLVE.read_text(encoding="utf-8"))


def invoke(client, request):
    return client.call("characterizeFluid", {"reportJson": json.dumps(request)})


def test_discovery_boundary(client):
    tools = {tool.get("name"): tool for tool in client.list_tools()}
    description = tools.get("characterizeFluid", {}).get("description", "")
    require(
        "one PR or SRK laboratory bottle" in description
        and "bounded two-target" in description
        and "same-bottle holdout residuals" in description
        and "do not establish general fluid accuracy" in description
        and "accountable engineering approval" in description,
        "fluid-characterization discovery boundary drifted",
        tools.get("characterizeFluid"),
    )


def test_public_bottle_and_holdouts(client):
    request = volve_request()
    response = invoke(client, request)
    data = payload(response)
    after = data.get("after", {})
    errors = data.get("afterErrorPct", {})
    require(
        response.get("status") == "success"
        and response.get("validation", {}).get("valid") is True
        and abs(data.get("effectiveGmol", 0.0) - 317.08) <= 0.05
        and abs(data.get("methanePlusKij", 0.0) - 0.02851) <= 0.0001
        and abs(after.get("pbBara", 0.0) - 273.8) <= 0.01
        and abs(after.get("gor", 0.0) - 159.1) <= 0.01
        and abs(after.get("bo", 0.0) - 1.505) <= 0.03
        and abs(after.get("pbDensityKgM3", 0.0) - 701.0) <= 15.0
        and abs(after.get("stockDensityKgM3", 0.0) - 883.0) <= 9.0
        and abs(after.get("gasGravity", 0.0) - 0.885) <= 0.01
        and abs(errors.get("pbBara", 1.0)) <= 0.01
        and abs(errors.get("gor", 1.0)) <= 0.01
        and "CNAMES" in data.get("e300", "")
        and "RTEMP" in data.get("e300", ""),
        "public Volve bottle or same-bottle holdout evidence drifted",
        response,
    )
    check_phase_residuals(request, data)


def check_phase_residuals(request, data):
    """Recombine the lumped plus fraction and check every laboratory residual."""
    plus = request["plus"]["name"]
    for phase, observed in request["flashLabMolPct"].items():
        predicted = data["after"][phase]
        errors = data["flashErrorPercentagePoints"][phase]
        require(errors.keys() == observed.keys(), f"Incomplete {phase} residuals")
        require(
            all(math.isfinite(x) and x >= 0 for x in predicted.values())
            and abs(math.fsum(predicted.values()) - 100) < 1e-6,
            f"Invalid {phase} composition",
        )
        remaining = predicted.copy()
        for name, measured in observed.items():
            if name == plus:
                continue
            key = name if name in remaining else name + "_PC"
            expected = remaining.pop(key) - measured
            require(abs(errors[name] - expected) < 1e-8, f"Incorrect {phase} {name} residual")
        require(len(remaining) == request["groups"], f"Unexpected {phase} plus split")
        expected = math.fsum(remaining.values()) - observed[plus]
        require(abs(errors[plus] - expected) < 1e-8, f"Incorrect {phase} {plus} residual")


def test_deterministic_replay(client):
    request = volve_request()
    responses = [invoke(client, request) for _ in range(2)]
    for response in responses:
        require(response.get("status") == "success", "Replay failed", response)
    first, second = [payload(response).copy() for response in responses]
    first_deck = first.pop("e300")
    second_deck = second.pop("e300")
    first_deck = "\n".join(
        line for line in first_deck.splitlines() if not line.startswith("-- Generated by NeqSim on ")
    )
    second_deck = "\n".join(
        line for line in second_deck.splitlines() if not line.startswith("-- Generated by NeqSim on ")
    )
    require(
        first == second and "CNAMES" in first_deck and first_deck == second_deck,
        "characterization response is not deterministic apart from the E300 generation timestamp",
    )


def test_fail_closed_input(client):
    request = volve_request()
    request["plus"]["molPct"] = 20.0
    response = invoke(client, request)
    require(
        response.get("status") == "error"
        and response.get("validation", {}).get("valid") is False
        and "100 mol%" in json.dumps(response),
        "invalid composition did not fail closed",
        response,
    )


def test_inventory_promotion(client):
    capabilities = payload(client.call("getCapabilities", {}))
    inventory = capabilities.get("phase0EvidenceInventory", {})
    limitations = inventory.get("knownLimitations", {})
    record = limitations.get("coverageRecords", {}).get("characterizeFluid", {})
    require(
        inventory.get("inventoryVersion") == "1.53"
        and limitations.get("contractTestedToolCount") == 54
        and limitations.get("confirmedGapToolCount") == 0
        and limitations.get("contractPromotionCandidateCount") == 0
        and record.get("coverageStatus") == "CONTRACT_TESTED"
        and record.get("benchmarkApplicability")
        == "BOUNDED_PUBLIC_VOLVE_SINGLE_BOTTLE_AND_E300_REPLAY_EVIDENCE"
        and record.get("contractEvidenceCount") == 8
        and "neqsim-mcp-server/tests/protocol/test_fluid_characterization_protocol.py"
        in record.get("contractEvidenceSources", [])
        and "other fluids" in record.get("evidenceBoundary", "")
        and limitations.get("scientificValidationComplete") is False,
        "fluid-characterization inventory promotion drifted",
        limitations,
    )


def main():
    client = McpClient()
    tests = [
        ("discovery boundary", test_discovery_boundary),
        ("public bottle and holdouts", test_public_bottle_and_holdouts),
        ("deterministic replay", test_deterministic_replay),
        ("fail-closed input", test_fail_closed_input),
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
