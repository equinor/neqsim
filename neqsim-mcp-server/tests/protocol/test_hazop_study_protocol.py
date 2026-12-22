"""Focused packaged-MCP qualification for bounded HAZOP-study preparation."""

import json
import subprocess
import sys
import time
from pathlib import Path

TESTS_ROOT = Path(__file__).resolve().parents[1]
if str(TESTS_ROOT) not in sys.path:
    sys.path.insert(0, str(TESTS_ROOT))

from support.mcp_test_client import require

JAR = "target/neqsim-mcp-server-1.0.0-SNAPSHOT-runner.jar"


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
                        "name": "neqsim-hazop-study-contract-test",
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


def definition():
    return {
        "studyId": "HAZOP-PROTOCOL",
        "runSimulations": False,
        "failureModes": ["BLOCKED_OUTLET"],
        "fluid": {
            "model": "SRK",
            "temperature": 298.15,
            "pressure": 50.0,
            "mixingRule": "classic",
            "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
        },
        "process": [
            {
                "type": "Stream",
                "name": "feed",
                "properties": {"flowRate": [10000.0, "kg/hr"]},
            },
            {"type": "Separator", "name": "HP Sep", "inlet": "feed"},
        ],
        "nodes": [
            {
                "nodeId": "HP-SEP",
                "designIntent": "Separate inlet gas and liquid",
                "equipment": ["HP Sep"],
                "safeguards": ["PSHH trip"],
                "evidenceRefs": ["synthetic protocol fixture"],
            }
        ],
    }


def run_study(client, request):
    return client.call("runHAZOP", {"hazopJson": json.dumps(request)})


def test_discovery_boundary(client):
    tool = next(item for item in client.list_tools() if item.get("name") == "runHAZOP")
    description = tool.get("description", "")
    require(
        "first-pass preparation" in description
        and "hazard or scenario completeness" in description
        and "standards conformance" in description
        and "safe operating limits" in description
        and "accountable HAZOP/process-safety approval" in description,
        "HAZOP study discovery boundary drifted",
        tool,
    )


def test_canonical_worksheet(client):
    response = run_study(client, definition())
    data = payload(response)
    summary = data.get("summary", {})
    gates = data.get("qualityGates", {})
    require(
        response.get("status") == "success"
        and response.get("tool") == "runHAZOP"
        and response.get("qualityGate", {}).get("verdict") == "passed"
        and data.get("studyId") == "HAZOP-PROTOCOL"
        and any(
            row.get("nodeId") == "HP-SEP"
            and row.get("failureMode") == "BLOCKED_OUTLET"
            and row.get("simulation", {}).get("status") == "not_run"
            for row in data.get("hazopRows", [])
        )
        and response.get("validation", {}).get("valid") is True
        and summary.get("nodeCount") == 1
        and summary.get("hazopRowCount", 0) >= 1
        and summary.get("simulationRunCount") == 0
        and gates.get("humanReviewRequired") is True
        and gates.get("hasDocumentEvidence") is True
        and "IEC 61882" in data.get("standard", "")
        and "competent HAZOP team" in gates.get("reviewNote", "")
        and "chaired HAZOP review" in data.get("reportMarkdown", ""),
        "canonical HAZOP worksheet contract failed",
        response,
    )


def test_deterministic_replay(client):
    request = definition()
    require(
        run_study(client, request) == run_study(client, request),
        "HAZOP study response is not deterministic with scenario execution disabled",
    )


def test_fail_closed_input(client):
    for hazop_json in ("", "not-json", "{}"):
        response = client.call("runHAZOP", {"hazopJson": hazop_json})
        data = payload(response)
        require(
            (response.get("status") == "error" or data.get("status") == "error")
            and response.get("validation", {}).get("valid") is False,
            "invalid HAZOP study input did not fail closed",
            response,
        )


def test_inventory_promotion(client):
    capabilities = payload(client.call("getCapabilities", {}))
    inventory = capabilities.get("phase0EvidenceInventory", {})
    limitations = inventory.get("knownLimitations", {})
    record = limitations.get("coverageRecords", {}).get("runHAZOP", {})
    require(
        inventory.get("inventoryVersion") == "1.52"
        and limitations.get("contractTestedToolCount") == 53
        and limitations.get("confirmedGapToolCount") == 1
        and limitations.get("contractPromotionCandidateCount") == 0
        and record.get("coverageStatus") == "CONTRACT_TESTED"
        and record.get("contractEvidenceCount") == 6
        and "neqsim-mcp-server/tests/protocol/test_hazop_study_protocol.py"
        in record.get("contractEvidenceSources", []),
        "HAZOP study inventory promotion drifted",
        limitations,
    )


def main():
    client = McpClient()
    tests = [
        ("discovery boundary", test_discovery_boundary),
        ("canonical worksheet", test_canonical_worksheet),
        ("deterministic replay", test_deterministic_replay),
        ("fail-closed input", test_fail_closed_input),
        ("inventory promotion", test_inventory_promotion),
    ]
    try:
        client.start()
        for label, test in tests:
            test(client)
            print("PASS:", label)
    finally:
        client.close()
    print(f"\n{len(tests)}/{len(tests)} HAZOP-study contract scenarios passed.")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("FAIL:", error, file=sys.stderr)
        sys.exit(1)
