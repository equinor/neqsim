"""Focused real-MCP qualification for reusable process model handles.

This dependency-free harness starts the packaged NeqSim MCP server over STDIO and
qualifies the existing manageModel lifecycle plus handle reuse through canonical
runProcess and automation-read routes. It is software-contract and transport
evidence only: it does not validate process numerical accuracy, convergence
quality, facility completeness, crash recovery, external
authorization, or plant authority.
"""

import copy
import hashlib
import json
import subprocess
import sys
import tempfile
import time
from pathlib import Path

TESTS_ROOT = Path(__file__).resolve().parents[1]
if str(TESTS_ROOT) not in sys.path:
    sys.path.insert(0, str(TESTS_ROOT))

from support.mcp_test_client import require
from test_artifact_version_contract import mcp_runner_jar

JAR = str(mcp_runner_jar())


class McpClient:
    """Minimal line-delimited JSON-RPC MCP client for packaged-server tests."""

    def __init__(self):
        self.proc = None
        self.message_id = 0

    def next_id(self):
        self.message_id += 1
        return self.message_id

    def send(self, message):
        self.proc.stdin.write(json.dumps(message) + "\n")
        self.proc.stdin.flush()

    def receive(self):
        line = self.proc.stdout.readline()
        if not line:
            stderr = self.proc.stderr.read() if self.proc and self.proc.stderr else ""
            raise RuntimeError("MCP server closed stdout unexpectedly: " + stderr)
        return json.loads(line)

    def start(self, project_directory=None):
        command = ["java", "-jar", JAR]
        if project_directory is not None:
            command[1:1] = [
                "-Dneqsim.mcp.projectDirectory=" + project_directory,
                "-Dneqsim.mcp.allowAnonymousProjects=true",
            ]
        self.proc = subprocess.Popen(
            command,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        self.send(
            {
                "jsonrpc": "2.0",
                "id": self.next_id(),
                "method": "initialize",
                "params": {
                    "protocolVersion": "2025-11-25",
                    "capabilities": {},
                    "clientInfo": {
                        "name": "neqsim-model-registry-test",
                        "version": "1.0",
                    },
                },
            }
        )
        response = self.receive()
        require(
            "result" in response, "MCP initialize did not return a result", response
        )
        self.send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        time.sleep(0.2)

    def call_tool(self, name, arguments):
        self.send(
            {
                "jsonrpc": "2.0",
                "id": self.next_id(),
                "method": "tools/call",
                "params": {"name": name, "arguments": arguments},
            }
        )
        response = self.receive()
        content = response.get("result", {}).get("content", [])
        require(content, "MCP tool call returned no content", response)
        text = content[0].get("text", "")
        try:
            return json.loads(text)
        except json.JSONDecodeError as error:
            raise AssertionError(f"MCP tool returned non-JSON content: {error}: {text}")

    def manage_model(self, request):
        return self.call_tool("manageModel", {"modelJson": json.dumps(request)})

    def close(self):
        if self.proc is None:
            return
        if self.proc.stdin:
            self.proc.stdin.close()
        try:
            self.proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.proc.terminate()
            self.proc.wait(timeout=10)
        self.proc = None


def payload(response):
    """Return canonical data while retaining standardized envelope state."""
    data = response.get("data") if isinstance(response, dict) else None
    if not isinstance(data, dict):
        return response
    merged = dict(data)
    for key in (
        "status",
        "message",
        "tool",
        "action",
        "code",
        "errors",
        "provenance",
        "validation",
        "qualityGate",
    ):
        if key in response:
            merged.setdefault(key, response[key])
    return merged


def simple_process(client):
    """Retrieve the canonical catalog fixture through MCP instead of duplicating it."""
    example = client.call_tool(
        "getExample", {"category": "process", "name": "simple-separation"}
    )
    if isinstance(example, dict) and isinstance(example.get("data"), dict):
        example = example["data"]
    require(
        isinstance(example, dict), "simple-separation example is not an object", example
    )
    require("process" in example, "simple-separation example omitted process", example)
    return example


def register(client, process_definition):
    result = client.manage_model(
        {
            "action": "register",
            "name": "phase0-model-registry",
            "version": "1.0.0",
            "processJson": process_definition,
        }
    )
    data = payload(result)
    require(data.get("status") == "success", "manageModel register failed", result)
    model_id = data.get("modelId")
    require(
        isinstance(model_id, str) and model_id.startswith("model_"),
        "registration did not issue a model handle",
        result,
    )
    require(data.get("revision") == 1, "initial model revision drifted", result)
    require(data.get("name") == "phase0-model-registry", "model name drifted", result)
    require(data.get("version") == "1.0.0", "model version drifted", result)
    require(
        bool(data.get("usage")), "registration omitted handle-usage guidance", result
    )
    return model_id


def test_registration_is_idempotent(client, process_definition):
    model_id = register(client, process_definition)
    repeated = payload(
        client.manage_model(
            {
                "action": "register",
                "name": "phase0-model-registry",
                "version": "1.0.0",
                "processJson": process_definition,
            }
        )
    )
    require(repeated.get("status") == "success", "repeat registration failed", repeated)
    require(
        repeated.get("modelId") == model_id,
        "identical content did not retain the same handle",
        repeated,
    )
    require(
        repeated.get("revision") == 1,
        "idempotent registration changed revision",
        repeated,
    )
    return model_id


def test_get_list_and_inspect(client, model_id):
    fetched = payload(client.manage_model({"action": "get", "modelId": model_id}))
    require(fetched.get("status") == "success", "manageModel get failed", fetched)
    require(fetched.get("modelId") == model_id, "get lost model identity", fetched)
    definition = fetched.get("definition")
    require(isinstance(definition, dict), "get omitted stored definition", fetched)
    require("process" in definition, "stored definition lost process content", fetched)

    listed = payload(client.manage_model({"action": "list"}))
    require(listed.get("status") == "success", "manageModel list failed", listed)
    models = listed.get("models", [])
    require(isinstance(models, list), "model list is not an array", listed)
    require(
        any(
            item.get("modelId") == model_id for item in models if isinstance(item, dict)
        ),
        "registered model is absent from caller-visible list",
        listed,
    )
    require(
        listed.get("count") == len(models), "model count does not match list", listed
    )

    inspected = payload(client.manage_model({"action": "inspect", "modelId": model_id}))
    require(
        inspected.get("status") == "success", "manageModel inspect failed", inspected
    )
    require(
        inspected.get("modelId") == model_id, "inspect lost model identity", inspected
    )
    equipment = inspected.get("equipment", [])
    require(
        isinstance(equipment, list) and len(equipment) >= 2,
        "inspect did not expose expected process structure",
        inspected,
    )
    require(
        inspected.get("equipmentCount") == len(equipment),
        "inspect equipment count drifted",
        inspected,
    )


def test_handle_drives_canonical_process_and_read_routes(client, model_id):
    process_result = payload(client.call_tool("runProcess", {"processJson": model_id}))
    require(
        process_result.get("status") == "success",
        "runProcess(handle) failed",
        process_result,
    )
    require(
        isinstance(process_result.get("provenance"), dict),
        "runProcess(handle) omitted provenance",
        process_result,
    )
    require(
        isinstance(process_result.get("validation"), dict),
        "runProcess(handle) omitted validation",
        process_result,
    )

    units_result = payload(
        client.call_tool("listSimulationUnits", {"processJson": model_id})
    )
    require(
        units_result.get("status") == "success",
        "listSimulationUnits(handle) failed",
        units_result,
    )
    units = units_result.get("units", [])
    require(
        isinstance(units, list) and units,
        "handle-backed unit inventory is empty",
        units_result,
    )


def test_revision_is_stable_and_visible(client, model_id, process_definition):
    revised = copy.deepcopy(process_definition)
    revised["phase0QualificationRevision"] = 2

    result = payload(
        client.manage_model(
            {
                "action": "revise",
                "modelId": model_id,
                "version": "1.0.1",
                "processJson": revised,
            }
        )
    )
    require(result.get("status") == "success", "manageModel revise failed", result)
    require(result.get("modelId") == model_id, "revision changed stable handle", result)
    require(result.get("revision") == 2, "revision counter did not increment", result)
    require(
        result.get("version") == "1.0.1", "revision version was not retained", result
    )

    fetched = payload(client.manage_model({"action": "get", "modelId": model_id}))
    require(fetched.get("revision") == 2, "get did not expose revised version", fetched)
    require(
        fetched.get("definition") == revised,
        "revised definition was not retained exactly",
        fetched,
    )


def error_code(response):
    """Collect the stable root/domain error code without assuming one envelope layout."""
    data = payload(response)
    if isinstance(data, dict) and data.get("code"):
        return data.get("code")
    for item in data.get("errors", []) if isinstance(data, dict) else []:
        if isinstance(item, dict) and item.get("code"):
            return item.get("code")
    return None


def test_patch_operating_point(client):
    """Compare a proposed flow change, commit it once, then check the actual solve."""
    definition = {
        "fluid": {"model": "SRK", "components": {"methane": 1}, "temperature": 300, "pressure": 50},
        "process": [{"type": "Stream", "name": "feed", "properties": {"flowRate": [1000, "kg/hr"]}}],
    }
    handle = register(client, definition)
    try:
        request = {
            "action": "patch",
            "modelId": handle,
            "baseRevision": 1,
            "preview": True,
            "changes": [{"unit": "feed", "property": "flowRate", "value": [1250, "kg/hr"]}],
        }
        preview = payload(client.manage_model(request))
        require(preview.get("revision") == 1, "Patch preview changed revision", preview)
        changes = preview.get("changes", [])
        require(len(changes) == 1 and changes[0]["before"] == [1000, "kg/hr"]
                and changes[0]["after"] == [1250, "kg/hr"], "Invalid patch receipt", preview)
        request["preview"] = False
        committed = payload(client.manage_model(request))
        require(committed.get("revision") == 2 and committed.get("changes") == changes,
                "Patch failed to commit exactly once", committed)
        stale = payload(client.manage_model(request))
        require(stale.get("code") == "REVISION_CONFLICT", "Accepted a stale patch", stale)
        result = client.call_tool("runProcess", {"processJson": handle})
        report = result.get("report") or payload(result).get("report", {})
        flow = report["feed"]["conditions"]["overall"]["mass flow"]
        require(flow["unit"] == "kg/hr" and abs(float(flow["value"]) - 1250) < 1e-6,
                "Solve did not use revised flow", flow)
        compare = {"action": "compare", "modelId": handle, "fromRevision": 1}
        diff = payload(client.manage_model(compare))
        require(diff.get("revision") == 2 and diff.get("changes") == changes,
                "History did not retain the committed change", diff)
        branch = payload(client.manage_model(dict(compare, action="clone")))
        clone_id = branch.get("modelId")
        require(clone_id and clone_id != handle and branch.get("revision") == 1,
                "Expected independent model handle", branch)
        try:
            baseline = client.call_tool("runProcess", {"processJson": clone_id})
            clone_report = baseline.get("report") or payload(baseline).get("report", {})
            original = clone_report["feed"]["conditions"]["overall"]["mass flow"]
            require(original["unit"] == "kg/hr" and abs(float(original["value"]) - 1000) < 1e-6,
                    "Clone did not restore original operating point", original)
            current = payload(client.manage_model(compare))
            require(current.get("changes") == changes, "Clone changed source history", current)
        finally:
            client.manage_model({"action": "delete", "modelId": clone_id})
    finally:
        client.manage_model({"action": "delete", "modelId": handle})


def test_invalid_requests_fail_closed(client):
    invalid_definition = client.manage_model(
        {
            "action": "register",
            "processJson": {"fluid": {"components": {"methane": 1.0}}},
        }
    )
    require(
        payload(invalid_definition).get("status") == "error",
        "invalid process definition was accepted",
        invalid_definition,
    )
    require(
        error_code(invalid_definition) == "INVALID_DEFINITION",
        "invalid-definition error code drifted",
        invalid_definition,
    )

    unknown_action = client.manage_model({"action": "not-a-phase0-action"})
    require(
        payload(unknown_action).get("status") == "error",
        "unknown model action was accepted",
        unknown_action,
    )
    require(
        error_code(unknown_action) == "UNKNOWN_ACTION",
        "unknown-action error code drifted",
        unknown_action,
    )

    unknown_model = client.manage_model(
        {"action": "get", "modelId": "model_deadbeefdeadbeef"}
    )
    require(
        payload(unknown_model).get("status") == "error",
        "unknown model handle was accepted",
        unknown_model,
    )
    require(
        error_code(unknown_model) == "UNKNOWN_MODEL",
        "unknown-model error code drifted",
        unknown_model,
    )


def test_delete_invalidates_handle(client, model_id):
    deleted = payload(client.manage_model({"action": "delete", "modelId": model_id}))
    require(deleted.get("status") == "success", "manageModel delete failed", deleted)
    require(deleted.get("modelId") == model_id, "delete lost model identity", deleted)
    require(deleted.get("deleted") is True, "delete did not confirm removal", deleted)

    missing = client.manage_model({"action": "get", "modelId": model_id})
    require(
        payload(missing).get("status") == "error",
        "deleted model remained retrievable",
        missing,
    )
    require(
        error_code(missing) == "UNKNOWN_MODEL", "deleted handle error drifted", missing
    )

    process_result = payload(client.call_tool("runProcess", {"processJson": model_id}))
    require(
        process_result.get("status") == "error",
        "deleted handle still executed through runProcess",
        process_result,
    )


def test_phase0_classification_is_promoted_atomically(client):
    result = payload(client.call_tool("getCapabilities", {}))
    inventory = result.get("phase0EvidenceInventory")
    require(
        isinstance(inventory, dict),
        "capabilities omitted Phase 0 evidence inventory",
        result,
    )
    require(
        inventory.get("inventoryVersion") == "1.53",
        "unexpected evidence inventory version",
        result,
    )
    limitations = inventory.get("knownLimitations", {})
    require(
        limitations.get("contractTestedToolCount") == 54
        and limitations.get("confirmedGapToolCount") == 0,
        "manageModel promotion did not move trust accounting atomically",
        limitations,
    )
    record = limitations.get("coverageRecords", {}).get("manageModel", {})
    require(
        record.get("coverageStatus") == "CONTRACT_TESTED",
        "manageModel was not promoted with its qualification evidence",
        record,
    )
    require(
        record.get("contractTrustAvailable") is True,
        "manageModel promotion omitted contract-trust marker",
        record,
    )
    require(
        record.get("benchmarkApplicability")
        == "NOT_APPLICABLE_NON_NUMERICAL_MODEL_REGISTRY_LIFECYCLE",
        "manageModel benchmark-applicability boundary drifted",
        record,
    )
    evidence = json.dumps(record.get("contractEvidenceSources", []))
    require(
        record.get("contractEvidenceCount") == 5,
        "manageModel evidence count drifted",
        record,
    )
    require(
        "ModelRegistryTest.java" in evidence,
        "manageModel omits Java regression evidence",
        record,
    )
    require(
        "tests/protocol/test_model_registry_protocol.py" in evidence,
        "manageModel omits focused protocol evidence",
        record,
    )
    require(
        "tests/protocol/test_mcp_server.py" in evidence,
        "manageModel omits primary protocol accounting",
        record,
    )
    boundary = record.get("evidenceBoundary", "")
    require(
        "server restarts" in boundary,
        "manageModel persistence limitation was lost",
        record,
    )
    require(
        "numerical model accuracy" in boundary,
        "manageModel numerical limitation was lost",
        record,
    )


def export_definition(client, handle, revision):
    """Collect the exact stored text. Always echo server offsets, even for non-BMP text."""
    request = {"action": "export", "modelId": handle, "baseRevision": revision, "maxChars": 16384}
    chunks = []
    offset = 0
    while True:
        response = client.manage_model(request)
        page = payload(response)
        require(page.get("status") == "success" and not response.get("truncation"),
                "Incomplete model export", response)
        require(page["modelId"] == handle and page["revision"] == revision
                and page["offset"] == offset, "Wrong model page", page)
        if not chunks:
            digest = request["definitionSha256"] = page["definitionSha256"]
            total = page["totalChars"]
        chunk = page["chunk"]
        width = len(chunk.encode("utf-16-le")) // 2
        offset = request["offset"] = offset + width
        require(0 < width <= request["maxChars"] and page["nextOffset"] == offset <= total
                and page["definitionSha256"] == digest and page["totalChars"] == total
                and page["complete"] == (offset == total), "Inconsistent model page", page)
        chunks.append(chunk)
        if page["complete"]:
            break
    text = "".join(chunks)
    require(hashlib.sha256(text.encode("utf-8")).hexdigest() == digest,
            "Export failed checksum verification", handle)
    return text, digest, len(chunks)


def import_definition(client, text, digest, page_size=4096):
    """Send verified text as bounded pages and require an exact acknowledgement for each."""
    total = len(text.encode("utf-16-le")) // 2
    require(hashlib.sha256(text.encode("utf-8")).hexdigest() == digest,
            "Refusing altered input", digest)
    request = {"action": "import", "totalChars": total, "definitionSha256": digest}
    offset = 0
    largest = 0
    # Slice Python code points, count UTF-16 units for the server. One code point can take two.
    for start in range(0, len(text), page_size):
        chunk = text[start:start + page_size]
        request.update(offset=offset, chunk=chunk)
        largest = max(largest, len(json.dumps(request).encode("utf-8")))
        response = payload(client.manage_model(request))
        require(response.get("status") == "success" and response.get("action") == "import",
                "Page rejected", response)
        offset += len(chunk.encode("utf-16-le")) // 2
        if offset == total:
            require(response.get("complete") is True and response.get("modelId")
                    and response.get("definitionSha256") == digest,
                    "Import did not commit the exact definition", response)
            return response["modelId"], largest
        require(response.get("complete") is False and "modelId" not in response
                and response.get("nextOffset") == offset and response.get("uploadId")
                and response["uploadId"] == request.get("uploadId", response["uploadId"]),
                "Partial import issue", response)
        request["uploadId"] = response["uploadId"]
    raise AssertionError("Empty transfer")


def test_definition_transfer(source):
    """Move a definition larger than the normal response budget to an empty server."""
    model = {
        "fluid": {"model": "SRK", "components": {"methane": 1}, "temperature": 300, "pressure": 50},
        "process": [{"type": "Stream", "name": "feed", "properties": {"flowRate": [1250, "kg/hr"]}}],
        "description": "Åsgard 😀 " + "<sample>" * 20000,
    }
    original = json.dumps(model, ensure_ascii=False) + "\r\n"
    handle = register(source, original)
    text, digest, pages = export_definition(source, handle, 1)
    require(pages > 1 and text == original, "Definition changed during export", handle)
    source.close()
    destination = McpClient()
    try:
        destination.start()
        missing = destination.manage_model({"action": "get", "modelId": handle})
        require(error_code(missing) == "UNKNOWN_MODEL", "Expected a fresh registry", missing)
        request = {"action": "register", "processJson": text.rstrip(), "definitionSha256": digest}
        rejected = destination.manage_model(request)
        require(error_code(rejected) == "DEFINITION_MISMATCH", "Accepted modified bytes", rejected)
        imported, largest = import_definition(destination, text, digest)
        require(imported == handle and largest < 16384, "Unexpected import handle or page size", largest)
        replay, saved_digest, _ = export_definition(destination, imported, 1)
        require(replay == original and saved_digest == digest, "Fresh server changed text", imported)
        request["processJson"] = text
        loaded = payload(destination.manage_model(request))
        require(loaded.get("revision") == 1 and loaded.get("modelId") == handle,
                "Failed to re-register exported definition", loaded)
        result = destination.call_tool("runProcess", {"processJson": imported})
        report = result.get("report") or payload(result).get("report", {})
        flow = report["feed"]["conditions"]["overall"]["mass flow"]
        require(flow["unit"] == "kg/hr" and abs(float(flow["value"]) - 1250) < 1e-6,
                "Transferred model used wrong flow", flow)
    finally:
        destination.close()


def test_project_restart():
    """Persist two operating points and reopen both after the original JVM exits."""
    model = {
        "fluid": {"model": "SRK", "components": {"methane": 1}, "temperature": 300, "pressure": 50},
        "process": [{"type": "Stream", "name": "feed", "properties": {"flowRate": [1000, "kg/hr"]}}],
    }
    with tempfile.TemporaryDirectory() as directory:
        source = McpClient()
        try:
            source.start(directory)
            handle = register(source, model)
            save = {"action": "saveProject", "modelId": handle, "baseRevision": 1}
            first = payload(source.manage_model(save))
            require(first.get("projectRevision") == 1, "First save failed", first)
            edit = {
                "action": "patch", "modelId": handle, "baseRevision": 1,
                "changes": [{"unit": "feed", "property": "flowRate", "value": [1250, "kg/hr"]}],
            }
            changed = payload(source.manage_model(edit))
            require(changed.get("revision") == 2, "Edit failed", changed)
            save.update(baseRevision=2, projectId=first["projectId"], projectRevision=1)
            second = payload(source.manage_model(save))
            require(second.get("projectRevision") == 2, "Append failed", second)
            stale = source.manage_model(save)
            require(error_code(stale) == "PROJECT_CONFLICT", "Stale append accepted", stale)
        finally:
            source.close()
        destination = McpClient()
        try:
            destination.start(directory)
            missing = destination.manage_model({"action": "get", "modelId": handle})
            require(error_code(missing) == "UNKNOWN_MODEL", "Working handle survived", missing)
            projects = payload(destination.manage_model({"action": "listProjects"}))
            require(projects.get("count") == 1 and projects["projects"][0]["projectId"] == second["projectId"]
                    and projects["projects"][0]["projectRevision"] == 2, "Wrong project head after restart", projects)
            for receipt, expected in [(second, 1250), (first, 1000)]:
                request = {
                    "action": "openProject", "projectId": receipt["projectId"],
                    "projectRevision": receipt["projectRevision"],
                }
                opened = payload(destination.manage_model(request))
                require(opened.get("revision") == 1 and opened["modelId"] != handle,
                        "Open did not return a new working model", opened)
                _, digest, _ = export_definition(destination, opened["modelId"], 1)
                require(digest == receipt["definitionSha256"], "Stored text changed", opened)
                result = destination.call_tool("runProcess", {"processJson": opened["modelId"]})
                report = result.get("report") or payload(result).get("report", {})
                flow = report["feed"]["conditions"]["overall"]["mass flow"]
                require(flow["unit"] == "kg/hr" and abs(float(flow["value"]) - expected) < 1e-6,
                        "Reopened flow differs", flow)
        finally:
            destination.close()


def main():
    client = McpClient()
    model_id = None
    try:
        client.start()
        process_definition = simple_process(client)
        model_id = test_registration_is_idempotent(client, process_definition)
        test_get_list_and_inspect(client, model_id)
        test_handle_drives_canonical_process_and_read_routes(client, model_id)
        test_revision_is_stable_and_visible(client, model_id, process_definition)
        test_patch_operating_point(client)
        test_invalid_requests_fail_closed(client)
        test_phase0_classification_is_promoted_atomically(client)
        test_delete_invalidates_handle(client, model_id)
        model_id = None
        test_definition_transfer(client)
    finally:
        try:
            if client.proc is not None and model_id is not None:
                client.manage_model({"action": "delete", "modelId": model_id})
        finally:
            client.close()
    test_project_restart()
    print("manageModel real-MCP qualification: 10/10 scenarios passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
