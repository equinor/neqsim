"""Packaged-MCP qualification: server instructions and tool annotations for clients.

Clients use tool annotations to decide which calls need user confirmation (read-only tools can
run without a prompt) and put the server instructions into the model context once.
"""

import json
import subprocess
import sys
from pathlib import Path

TESTS_ROOT = Path(__file__).resolve().parents[1]
if str(TESTS_ROOT) not in sys.path:
    sys.path.insert(0, str(TESTS_ROOT))

from support.mcp_test_client import require
from test_artifact_version_contract import mcp_runner_jar

JAR = str(mcp_runner_jar())

STATE_CHANGING = {
    "manageIndustrialProfile",
    "manageSecurity",
    "manageSession",
    "manageState",
    "manageValidationProfile",
    "manageModel",
    "runPlugin",
    "streamSimulation",
    "saveSimulationState",
    "composeMultiServerWorkflow",
    "setSimulationVariable",
    "runOperationalStudy",
    "solveTask",
    "composeWorkflow",
}
DESTRUCTIVE = {
    "manageIndustrialProfile",
    "manageSecurity",
    "manageSession",
    "manageState",
    "manageValidationProfile",
    "manageModel",
    "composeMultiServerWorkflow",
    "runPlugin",
    "streamSimulation",
}
OPEN_WORLD = {
    "runOptimization",
    "checkProductSpecs",
    "runProcess",
    "validateInput",
    "manageState",
    "runPlugin",
    "solveTask",
    "composeWorkflow",
}


def main():
    proc = subprocess.Popen(
        ["java", "-jar", JAR],
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
        text=True,
    )

    def request(message_id, method, params):
        proc.stdin.write(
            json.dumps(
                {"jsonrpc": "2.0", "id": message_id, "method": method, "params": params}
            )
            + "\n"
        )
        proc.stdin.flush()
        while True:
            line = proc.stdout.readline()
            require(line, "MCP server closed stdout unexpectedly")
            message = json.loads(line)
            if message.get("id") == message_id:
                return message.get("result", {})

    try:
        init = request(
            1,
            "initialize",
            {
                "protocolVersion": "2025-11-25",
                "capabilities": {},
                "clientInfo": {"name": "neqsim-hints-test", "version": "1.0"},
            },
        )
        instructions = init.get("instructions", "")
        require(
            all(
                word in instructions
                for word in (
                    "runFlash",
                    "validateInput",
                    "getSchema",
                    "qualityGate",
                    "runCapability",
                )
            ),
            "server instructions missing or incomplete",
            init,
        )
        print("PASS: initialize carries server instructions")
        proc.stdin.write(
            json.dumps({"jsonrpc": "2.0", "method": "notifications/initialized"}) + "\n"
        )
        proc.stdin.flush()
        tools = request(2, "tools/list", {}).get("tools", [])
        require(len(tools) >= 74, "tool catalogue shrank", len(tools))
        for tool in tools:
            name, hints = tool["name"], tool.get("annotations") or {}
            require(hints.get("title"), "tool has no title annotation", tool)
            require(
                hints.get("openWorldHint") is (name in OPEN_WORLD),
                "openWorldHint disagrees with the reviewed classification",
                tool,
            )
            require(
                hints.get("readOnlyHint") is (name not in STATE_CHANGING),
                "readOnlyHint disagrees with the reviewed classification",
                tool,
            )
            require(
                hints.get("idempotentHint") is (name not in STATE_CHANGING),
                "idempotentHint disagrees with the reviewed classification",
                tool,
            )
            require(
                hints.get("destructiveHint") is (name in DESTRUCTIVE),
                "destructiveHint disagrees with the reviewed classification",
                tool,
            )
        print(f"PASS: all {len(tools)} tools carry reviewed annotations")
    finally:
        proc.stdin.close()
        try:
            proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=10)
    print("\n2/2 client-hint scenarios passed.")


if __name__ == "__main__":
    main()
