"""Measure explicit project saves and opens across a real packaged STDIO restart.

Run from neqsim-mcp-server. Only temporary, synthetic data is used. Excludes
simulation, registration, server startup and independent text verification.
"""

import json
import platform
import statistics
import tempfile
import time

from test_model_registry_protocol import (
    McpClient,
    export_definition,
    payload,
    register,
    require,
)


def timed(client, request):
    """Time a complete command including transport and response decoding."""
    start = time.perf_counter()
    result = payload(client.manage_model(request))
    elapsed = (time.perf_counter() - start) * 1000
    require(result.get("status") == "success", "Project command failed", result)
    return result, elapsed


def measure(count, samples=5):
    """Append identical snapshots and verify both endpoints after restart."""
    model = {
        "fluid": {"model": "SRK", "components": {"methane": 1}},
        "process": [
            {"type": "Stream", "name": f"F{i}", "properties": {"flowRate": [1000, "kg/hr"]}}
            for i in range(count)
        ],
    }
    text = json.dumps(model, separators=(",", ":"))
    with tempfile.TemporaryDirectory() as directory:
        source = McpClient()
        try:
            source.start(directory)
            handle = register(source, text)
            save = {"action": "saveProject", "modelId": handle, "baseRevision": 1}
            first, cold_save = timed(source, save)
            append_ms = []
            for rev in range(1, samples + 1):
                save.update(projectId=first["projectId"], projectRevision=rev)
                receipt, duration = timed(source, save)
                require(receipt["projectRevision"] == rev + 1, "Wrong append revision", receipt)
                append_ms.append(duration)
        finally:
            source.close()
        destination = McpClient()
        try:
            destination.start(directory)
            request = {"action": "openProject", "projectId": first["projectId"], "projectRevision": 1}
            initial, cold_open = timed(destination, request)
            opened = initial
            open_ms = []
            for rev in range(2, samples + 2):
                request["projectRevision"] = rev
                opened, duration = timed(destination, request)
                open_ms.append(duration)
            for item in (initial, opened):
                restored, digest, _ = export_definition(destination, item["modelId"], 1)
                require(restored == text and digest == first["definitionSha256"],
                        "Stored definition changed", item)
        finally:
            destination.close()
    return {
        "streams": count,
        "definition_bytes": len(text.encode("utf-8")),
        "samples": samples,
        "first_save_ms": round(cold_save, 3),
        "first_open_ms": round(cold_open, 3),
        "median_append_ms": round(statistics.median(append_ms), 3),
        "median_open_ms": round(statistics.median(open_ms), 3),
    }


if __name__ == "__main__":
    print(json.dumps({"host": platform.platform(), "runs": [measure(n) for n in (1000, 10000)]}))
