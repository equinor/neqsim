"""Packaged-MCP qualification: JSON-text arguments also accept JSON objects and arrays.

Language models read "JSON object" in a parameter description and send a real object. The
server must accept that form as well as the original encoded string, and return identical
results for both.
"""
import json
import subprocess
import sys
import time

from pathlib import Path

TESTS_ROOT = Path(__file__).resolve().parents[1]
if str(TESTS_ROOT) not in sys.path:
    sys.path.insert(0, str(TESTS_ROOT))

from support.mcp_test_client import require  # noqa: E402

JAR = "target/neqsim-mcp-server-1.0.0-SNAPSHOT-runner.jar"

FLASH = {"temperature": 20.0, "temperatureUnit": "C", "pressure": 40.0,
         "pressureUnit": "bara", "eos": "CPA", "flashType": "TP"}
COMPOSITION = {"methane": 0.9, "water": 0.1}


class McpClient:
    def __init__(self):
        self.proc = None
        self.message_id = 0

    def send(self, message):
        self.proc.stdin.write(json.dumps(message) + "\n")
        self.proc.stdin.flush()

    def receive(self):
        while True:
            line = self.proc.stdout.readline()
            require(line, "MCP server closed stdout unexpectedly")
            message = json.loads(line)
            if message.get("id") == self.message_id:
                return message

    def start(self):
        self.proc = subprocess.Popen(
            ["java", "-jar", JAR], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL, text=True,
        )
        self.message_id += 1
        self.send({"jsonrpc": "2.0", "id": self.message_id, "method": "initialize",
                   "params": {"protocolVersion": "2025-11-25", "capabilities": {},
                              "clientInfo": {"name": "neqsim-json-argument-test",
                                             "version": "1.0"}}})
        require("result" in self.receive(), "MCP initialize failed")
        self.send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        time.sleep(0.2)

    def call(self, name, arguments):
        self.message_id += 1
        self.send({"jsonrpc": "2.0", "id": self.message_id, "method": "tools/call",
                   "params": {"name": name, "arguments": arguments}})
        result = self.receive().get("result", {})
        content = result.get("content", [])
        require(content, "MCP call returned no content", result)
        return result.get("isError", False), content[0].get("text", "")

    def close(self):
        if self.proc is None:
            return
        self.proc.stdin.close()
        try:
            self.proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.proc.terminate()
            self.proc.wait(timeout=10)


def phases(text):
    payload = json.loads(text)
    data = payload.get("data") if isinstance(payload.get("data"), dict) else payload
    return payload.get("status"), data.get("flash", {}), data.get("fluid", {}).get("composition")


def test_object_matches_string(client):
    as_string = client.call("runFlash", dict(FLASH, components=json.dumps(COMPOSITION)))
    as_object = client.call("runFlash", dict(FLASH, components=COMPOSITION))
    require(not as_string[0] and not as_object[0], "runFlash rejected a composition",
            {"string": as_string[1][:400], "object": as_object[1][:400]})
    string_status, string_flash, string_comp = phases(as_string[1])
    object_status, object_flash, object_comp = phases(as_object[1])
    require(string_status == object_status == "success"
            and string_flash.get("numberOfPhases") == 2
            and string_flash == object_flash and string_comp == object_comp,
            "object and string compositions gave different flashes",
            {"string": string_flash, "object": object_flash})


def test_nested_definition_object(client):
    definition = {"fluid": {"model": "SRK", "temperature": 298.15, "pressure": 50.0,
                            "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05}},
                  "process": [{"type": "Stream", "name": "feed",
                               "properties": {"flowRate": [50000.0, "kg/hr"]}},
                              {"type": "Separator", "name": "sep", "inlet": "feed"}]}
    is_error, text = client.call("validateInput", {"inputJson": definition})
    require(not is_error, "validateInput rejected an object definition", text[:400])
    payload = json.loads(text)
    data = payload.get("data") if isinstance(payload.get("data"), dict) else payload
    require(payload.get("status") == "success" and data.get("valid") is True,
            "object definition did not validate", payload)


def test_omitted_arguments(client):
    client.message_id += 1
    client.send({"jsonrpc": "2.0", "id": client.message_id, "method": "tools/call",
                 "params": {"name": "getCapabilities"}})
    response = client.receive()
    content = response.get("result", {}).get("content", [])
    require("error" not in response and content and not response["result"].get("isError"),
            "a call without an arguments member failed", response)


def test_advertised_schemas(client):
    client.message_id += 1
    client.send({"jsonrpc": "2.0", "id": client.message_id, "method": "tools/list", "params": {}})
    tools = {tool["name"]: tool for tool in client.receive()["result"]["tools"]}
    flash = tools["runFlash"]["inputSchema"]
    require(flash["properties"]["components"]["type"] == ["object", "array", "string"]
            and flash["properties"]["temperature"]["type"] == "number"
            and flash["properties"]["eos"]["type"] == "string"
            and set(flash["required"]) >= {"components", "temperature", "eos"},
            "runFlash schema does not advertise the object form", flash)
    for name in ("runProcess", "runBatch", "runProcessLoop"):
        properties = tools[name]["inputSchema"]["properties"]
        json_args = [key for key in properties
                     if key.endswith("Json") or key in ("cases", "trials", "readbacks")]
        require(json_args and all("object" in properties[key]["type"] for key in json_args),
                name + " schema does not advertise the object form", properties)


def test_scalars_unchanged(client):
    is_error, text = client.call("searchComponents", {"query": "methane"})
    require(not is_error and "methane" in text, "plain string argument broke", text[:400])


def main():
    client = McpClient()
    tests = [
        ("object composition matches encoded string", test_object_matches_string),
        ("nested object definition accepted", test_nested_definition_object),
        ("call without arguments member", test_omitted_arguments),
        ("schemas advertise object form", test_advertised_schemas),
        ("plain string arguments unchanged", test_scalars_unchanged),
    ]
    try:
        client.start()
        for label, test in tests:
            test(client)
            print("PASS:", label)
    finally:
        client.close()
    print(f"\n{len(tests)}/{len(tests)} JSON-argument scenarios passed.")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("FAIL:", error, file=sys.stderr)
        sys.exit(1)
