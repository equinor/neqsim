"""Packaged-MCP qualification: JSON-text arguments also accept JSON objects and arrays.

Language models read "JSON object" in a parameter description and send a real object. The
server must accept that form as well as the original encoded string, and return identical
results for both.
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

FLASH = {
    "temperature": 20.0,
    "temperatureUnit": "C",
    "pressure": 40.0,
    "pressureUnit": "bara",
    "eos": "CPA",
    "flashType": "TP",
}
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
            ["java", "-jar", JAR],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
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
                        "name": "neqsim-json-argument-test",
                        "version": "1.0",
                    },
                },
            }
        )
        require("result" in self.receive(), "MCP initialize failed")
        self.send({"jsonrpc": "2.0", "method": "notifications/initialized"})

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
        if "error" in response:
            return True, response["error"]["message"]
        result = response["result"]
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
    return payload.get("status"), data.get("flash", {}), data.get("fluid", {})


def test_object_matches_string(client):
    as_string = client.call("runFlash", dict(FLASH, components=json.dumps(COMPOSITION)))
    as_object = client.call("runFlash", dict(FLASH, components=COMPOSITION))
    require(
        not as_string[0] and not as_object[0],
        "runFlash rejected a composition",
        {"string": as_string[1][:400], "object": as_object[1][:400]},
    )
    string_status, string_flash, string_comp = phases(as_string[1])
    object_status, object_flash, object_comp = phases(as_object[1])
    require(
        string_status == object_status == "success"
        and string_flash.get("numberOfPhases") == 2
        and string_flash == object_flash
        and string_comp
        and string_comp == object_comp,
        "object and string compositions gave different flashes",
        {"string": string_flash, "object": object_flash},
    )


def test_hydrate_map_basis(client):
    """Case 03: preserve the actual wet feed and station order across both argument forms."""
    feed = {"methane": 0.891, "water": 0.099, "MEG": 0.01}
    stations = [
        {"km": 0.0, "pressure_bara": 75.0, "temperature_C": 10.0},
        {"km": 2.5, "pressure_bara": 60.0, "temperature_C": 8.0},
        {"km": 5.0, "pressure_bara": 45.0, "temperature_C": 7.0},
    ]
    request = {
        "analysis": "hydrateRiskMap",
        "model": "CPA",
        "components": feed,
        "profilePoints": stations,
    }

    def run(spec, encoded):
        argument = json.dumps(spec) if encoded else spec
        error, text = client.call("runFlowAssurance", {"flowAssuranceJson": argument})
        require(not error, "hydrate request failed at the protocol layer", text[:400])
        return json.loads(text)

    def check_map(spec, encoded):
        result = run(spec, encoded)
        require(
            result["status"] == "success"
            and result["validation"]["valid"] is True
            and result["autoValidation"]["passed"] is True
            and result["qualityGate"]["engineeringReviewRequired"] is True,
            "expected a validated hydrate map requiring engineering review",
        )
        data = result["data"]
        provenance = result["provenance"]
        require(
            data.get("model") == provenance.get("thermodynamicModel") == "CPAs-SRK-EOS-statoil"
            and data["mixingRule"] == 10
            and provenance["mixingRule"] == "10"
            and data["mixingRuleName"] == "CLASSIC_TX_CPA",
            "resolved CPA basis missing or inconsistent",
        )
        # These inputs already sum to one at double precision. A tolerance on
        # the composition could hide a missing trace, even for identical maps.
        require(
            data["feed"] == {"basis": "mole_fraction", "components": spec["components"]},
            "hydrate map belongs to a different feed",
        )
        profile = data["profile"]
        require(len(profile) == len(stations) and data["unknownPointCount"] == 0, "incomplete map")
        margins = []
        for point, station in zip(profile, stations):
            require(
                point["distance_km"] == station["km"]
                and point["pressure_bara"] == station["pressure_bara"]
                and point["actualTemperature_C"] == station["temperature_C"],
                "station changed in transit",
            )
            # Differences in Celsius equal differences in kelvin. Only allow
            # roundoff in subtraction and JSON conversion, not model error.
            margin = station["temperature_C"] - point["hydrateTemperature_C"]
            require(abs(margin - point["subcooling_C"]) < 1e-10, "wrong hydrate margin")
            margins.append(margin)
        require(abs(min(margins) - data["minimumSubcooling_C"]) < 1e-10, "wrong minimum margin")
        return profile

    native = check_map(request, False)
    encoded = check_map(request, True)
    require(native == encoded, "encoding changed the hydrate profile")
    check_map(dict(request, components=dict(feed, nitrogen=1e-21)), False)

    # A transport-level success can still carry an engineering error.
    for encoded_input, invalid, field in (
        (False, dict(request, model="unknown-eos"), "model"),
        (False, dict(request, pressure_bara=60, temperature_C=8), "profilePoints"),
        (True, dict(request, MEG_wt_pct=20), "MEG_wt_pct"),
        (True, dict(request, profilePoints=[dict(stations[0], temperature_C=-275)]), "temperature_C"),
        (False, dict(request, profilePoints=[dict(stations[0], pressure_bara=0)]), "pressure_bara"),
        (True, dict(request, analysisConfig={"MEG_wt_pct": 20}), "analysisConfig"),
    ):
        rejected = run(invalid, encoded_input)
        require(
            rejected["status"] == "error"
            and rejected["validation"]["valid"] is False
            and rejected["qualityGate"]["verdict"] == "failed"
            and "profile" not in rejected["data"]
            and any(field in error["message"] for error in rejected["errors"]),
            f"invalid {field} produced a usable map or lost the rejection reason",
        )


def test_ecpa_brine(client):
    """Check tool argument mapping, aqueous values and hydrate temperature against the Java replay in #308."""
    feed = {"methane": 0.9, "water": 0.1, "Na+": 0.0018015, "Cl-": 0.0018015}
    arguments = dict(FLASH, eos="ECPA", components=feed, pressure=100.0)
    for operation in ("TP", "hydrateTP"):
        error, text = client.call("runFlash", dict(arguments, flashType=operation))
        require(not error, "ECPA tool call failed", text[:500])
        status, flash, fluid = phases(text)
        require(status == "success" and flash["model"] == "ECPA", "ECPA flash failed", text[:500])
        if operation == "TP":
            water = fluid["properties"]["aqueous"]
            require(
                abs(float(water["waterActivity"]["value"]) - 0.96562) < 0.0001
                and abs(float(water["molality.Na+"]["value"]) - 1.00304) < 0.0001,
                "ECPA water activity or molality basis changed",
                water,
            )
        else:
            require(
                abs(fluid["conditions"]["temperature_K"] - 283.45) < 0.03,
                "ECPA hydrate temperature changed",
                fluid["conditions"],
            )


def test_nested_definition_object(client):
    definition = {
        "fluid": {
            "model": "SRK",
            "temperature": 298.15,
            "pressure": 50.0,
            "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
        },
        "process": [
            {
                "type": "Stream",
                "name": "feed",
                "properties": {"flowRate": [50000.0, "kg/hr"]},
            },
            {"type": "Separator", "name": "sep", "inlet": "feed"},
        ],
    }
    is_error, text = client.call("validateInput", {"inputJson": definition})
    require(not is_error, "validateInput rejected an object definition", text[:400])
    payload = json.loads(text)
    data = payload.get("data") if isinstance(payload.get("data"), dict) else payload
    require(
        payload.get("status") == "success" and data.get("valid") is True,
        "object definition did not validate",
        payload,
    )

    definition["includeStreamSummary"] = True
    error, text = client.call("runProcess", {"processJson": definition})
    result = json.loads(text)
    require(not error and result.get("status") == "success", "compact process failed", text[:500])
    for view in (result, result["data"]):
        feed = view["operatingReport"]["streams"]["feed"]
        require(
            abs(feed["massFlow_kg_h"] - 50000.0) < 0.001
            and abs(feed["vaporMoleFraction"] - 1.0) < 1e-8
            and "moleFractions" not in feed
            and "designReport" not in view
            and "processDefinition" not in view
            and "report" not in view,
            "compact response lost stream values or retained bulk fields",
            text[:500],
        )
    definition["includeDesignReport"] = True
    error, text = client.call("runProcess", {"processJson": json.dumps(definition)})
    require(not error and "designReport" in json.loads(text), "explicit design report missing", text[:500])


def test_omitted_arguments(client):
    client.message_id += 1
    client.send(
        {
            "jsonrpc": "2.0",
            "id": client.message_id,
            "method": "tools/call",
            "params": {"name": "getCapabilities"},
        }
    )
    response = client.receive()
    content = response.get("result", {}).get("content", [])
    require(
        "error" not in response and content and not response["result"].get("isError"),
        "a call without an arguments member failed",
        response,
    )


def test_advertised_schemas(client):
    client.message_id += 1
    client.send(
        {
            "jsonrpc": "2.0",
            "id": client.message_id,
            "method": "tools/list",
            "params": {},
        }
    )
    tools = {tool["name"]: tool for tool in client.receive()["result"]["tools"]}
    flash = tools["runFlash"]["inputSchema"]
    required = set(FLASH) | {"components"}
    targets = {"enthalpy", "entropy", "volume"}
    transport = {"viscosityModel", "conductivityModel"}
    solid = {"solidPhaseCheck"}
    require(
        flash["properties"]["components"]["type"] == ["object", "string"]
        and flash["properties"]["temperature"]["type"] == "number"
        and flash["properties"]["eos"]["type"] == "string"
        and set(flash["required"]) == required
        and set(flash["properties"]) == required | targets | transport | solid
        and flash["properties"]["solidPhaseCheck"]["type"] == "string",
        "runFlash schema changed ordinary parameter types or required fields",
        flash,
    )
    for tool in ("runFlash", "getPropertyTable"):
        schema = tools[tool]["inputSchema"]
        models = schema["properties"]
        require(
            "Muzny_mod" in models["viscosityModel"]["enum"]
            and "CO2Model" in models["conductivityModel"]["enum"]
            and not transport.intersection(schema["required"]),
            f"{tool} does not advertise optional transport models",
            schema,
        )
    flow = tools["runFlowAssurance"]["inputSchema"]["properties"]["flowAssuranceJson"]
    require(
        all(term in flow["description"] for term in ("profilePoints", "inhibitor", "mole basis")),
        "hydrate map discovery omits stations or the inhibitor basis",
        flow,
    )
    expected = [
        ("runFlowAssurance", "flowAssuranceJson", "object"),
        ("runProcess", "processJson", "object"),
        ("runBatch", "cases", "array"),
        ("runProcessLoop", "trials", "array"),
        ("runProcessLoop", "readbacks", "array"),
        ("compareSimulationStates", "stateJson2", "object"),
    ]
    for name, key, shape in expected:
        prop = tools[name]["inputSchema"]["properties"][key]
        require(
            prop["type"] == [shape, "string"] and prop.get("description"),
            f"unexpected schema for {name}.{key}",
            prop,
        )
        if shape == "array":
            require(
                prop["items"]["type"] == ("string" if key == "readbacks" else "object"),
                f"unexpected array item schema for {name}.{key}",
                prop,
            )

    # Exercise both the legacy call and the newly advertised optional argument.
    cold_co2 = dict(FLASH, components={"CO2": 1.0}, temperature=-70.0, pressure=4.0, eos="SRK")
    is_error, text = client.call("runFlash", cold_co2)
    omitted = json.loads(text)
    require(
        not is_error
        and omitted["status"] == "success"
        and omitted["qualityGate"]["verdict"] == "warning"
        and "solid" not in omitted["flash"]["phases"]
        and "Dry ice would form" in str(omitted["warnings"]),
        "omitting the optional solid argument did not preserve a warning-only flash",
        omitted,
    )
    is_error, text = client.call("runFlash", dict(cold_co2, solidPhaseCheck="CO2"))
    selected = json.loads(text)
    require(
        not is_error
        and selected["status"] == "success"
        and selected["flash"]["phases"] == ["solid"]
        and "Dry ice would form" not in str(selected["warnings"]),
        "the advertised solid option was not forwarded to the flash",
        selected,
    )


def test_batch_arrays(client):
    cases = [
        {
            "temperature": {"value": temp, "unit": "C"},
            "pressure": {"value": 40.0, "unit": "bara"},
        }
        for temp in (20.0, 30.0)
    ]
    outputs = []
    for inputs in (cases, json.dumps(cases)):
        error, text = client.call(
            "runBatch",
            {
                "cases": inputs,
                "components": COMPOSITION,
                "eos": "CPA",
                "flashType": "TP",
            },
        )
        require(not error, "batch call failed", text)
        payload = json.loads(text)
        data = payload["data"]
        require(
            payload["status"] == "success"
            and data["summary"]["succeeded"] == len(cases),
            "batch did not solve both cases",
            payload,
        )
        require("results" not in data, "duplicate batch results in data", payload)
        require(len(payload["results"]) == len(cases), "missing batch results", payload)
        outputs.append([case["fluid"]["properties"] for case in payload["results"]])
    require(outputs[0] == outputs[1], "batch properties changed with argument encoding")


def test_wrong_containers(client):
    for field, value in (("components", []), ("eos", {"model": "CPA"})):
        arguments = dict(FLASH, components=COMPOSITION)
        arguments[field] = value
        error, text = client.call("runFlash", arguments)
        require(error and field in text, "invalid container reached runner", text)


def test_transport_models(client):
    arguments = dict(
        FLASH,
        components={"hydrogen": 1},
        temperature=25,
        temperatureUnit="C",
        pressure=900,
        eos="SRK",
        viscosityModel="Muzny_mod",
        conductivityModel="H2Model",
    )
    is_error, text = client.call("runFlash", arguments)
    result = json.loads(text)
    require(not is_error and result["status"] == "success", "hydrogen flash failed", text)
    viscosity = float(result["fluid"]["properties"]["gas"]["viscosity"]["value"])
    models = result["flash"]["transportModels"][0]
    require(
        abs(viscosity - 11.873e-6) < 0.12e-6
        and models["viscosityModel"] == "Muzny_mod"
        and models["conductivityModel"] == "H2Model",
        "hydrogen model or reference viscosity was not returned",
        models,
    )
    arguments["viscosityModel"] = "friction theory"
    is_error, text = client.call("runFlash", arguments)
    result = json.loads(text)
    require(
        not is_error
        and result["qualityGate"]["verdict"] == "warning"
        and "not fitted for hydrogen and helium" in str(result["warnings"]),
        "friction-theory warning did not reach MCP",
        result.get("warnings"),
    )

    is_error, text = client.call(
        "getPropertyTable",
        {
            "components": {"CO2": 1},
            "sweep": "pressure",
            "sweepFrom": 80,
            "sweepFromUnit": "bara",
            "sweepTo": 100,
            "sweepToUnit": "bara",
            "fixedValue": 10,
            "fixedUnit": "C",
            "points": 2,
            "eos": "SRK",
            "viscosityModel": "CO2Model",
            "conductivityModel": "CO2Model",
        },
    )
    result = json.loads(text)
    require(not is_error and result["status"] == "success", "CO2 property sweep failed", text)
    row = result["table"][-1]
    require(
        row["transportModels"][0]["viscosityModel"] == "CO2Model"
        and abs(row["liquidViscosity_cP"] - 0.0982) < 0.001
        and row["liquidThermalConductivity_W_mK"] > 0.05,
        "CO2 transport methods or values were not returned",
        row,
    )


def test_scalars_unchanged(client):
    is_error, text = client.call("searchComponents", {"query": "methane"})
    require(
        not is_error and "methane" in text, "plain string argument broke", text[:400]
    )


def main():
    client = McpClient()
    tests = [
        ("object composition matches encoded string", test_object_matches_string),
        ("hydrate map feed, station margins and rejection", test_hydrate_map_basis),
        ("electrolyte flash and hydrate boundary", test_ecpa_brine),
        ("nested object definition accepted", test_nested_definition_object),
        ("call without arguments member", test_omitted_arguments),
        ("schemas advertise object form", test_advertised_schemas),
        ("transport models through the tool protocol", test_transport_models),
        ("plain string arguments unchanged", test_scalars_unchanged),
        ("native and encoded batch arrays agree", test_batch_arrays),
        ("wrong containers rejected", test_wrong_containers),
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
    main()
