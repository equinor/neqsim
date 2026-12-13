"""Measure warm manageModel patch overhead over STDIO, excluding process solves.

Run from neqsim-mcp-server after packaging. This synthetic registry workload
uses independent feed streams. Timing thresholds are not CI assertions.
"""

import json
import platform
import statistics
import time

from test_model_registry_protocol import (
    McpClient,
    export_definition,
    import_definition,
    payload,
    register,
    require,
)


def size(request):
    """UTF-8 bytes of the modelJson value, excluding JSON-RPC framing."""
    return len(json.dumps(request, separators=(",", ":")).encode("utf-8"))


def measure(client, count, samples=20):
    """Time alternating edits on one handle after three warm-up requests."""
    model = {
        "fluid": {"model": "SRK", "temperature": 300, "pressure": 50, "components": {"methane": 1}},
        "process": [
            {"type": "Stream", "name": f"F{i}", "properties": {"flowRate": [1000, "kg/hr"]}}
            for i in range(count)
        ],
    }
    handle = register(client, model)
    try:
        durations = []
        for i in range(samples + 3):
            value = [1100 if i % 2 == 0 else 1000, "kg/hr"]
            request = {
                "action": "patch",
                "modelId": handle,
                "baseRevision": i + 1,
                "changes": [{"unit": f"F{count-1}", "property": "flowRate", "value": value}],
            }
            start = time.perf_counter()
            response = payload(client.manage_model(request))
            elapsed = (time.perf_counter() - start) * 1000
            require(response.get("revision") == i + 2, "Patch revision mismatch", response)
            require(response["changes"][0]["after"] == value, "Patch value mismatch", response)
            if i >= 3:
                durations.append(elapsed)
        comparison = {"action": "compare", "modelId": handle, "fromRevision": samples + 3}
        compare_times = []
        for _ in range(samples):
            start = time.perf_counter()
            diff = payload(client.manage_model(comparison))
            compare_times.append((time.perf_counter() - start) * 1000)
            require(diff["changes"][0]["after"] == value, "Incorrect historical delta", diff)
        model["process"][-1]["properties"]["flowRate"] = value
        full = size({"action": "revise", "modelId": handle, "processJson": model})
        start = time.perf_counter()
        text, digest, pages = export_definition(client, handle, samples + 4)
        transfer_ms = (time.perf_counter() - start) * 1000
        require(json.loads(text) == model, "Export changed the edited definition", handle)
        start = time.perf_counter()
        imported, largest = import_definition(client, text, digest)
        import_ms = (time.perf_counter() - start) * 1000
        try:
            restored, _, _ = export_definition(client, imported, 1)
            require(restored == text, "Paged transfer changed model text", imported)
        finally:
            if imported != handle:
                client.manage_model({"action": "delete", "modelId": imported})
        return {
            "import_ms": round(import_ms, 3),
            "max_import_request_bytes": largest,
            "export_ms": round(transfer_ms, 3),
            "export_pages": pages,
            "export_bytes": len(text.encode("utf-8")),
            "units": count,
            "samples": samples,
            "median_ms": round(statistics.median(durations), 3),
            "compare_median_ms": round(statistics.median(compare_times), 3),
            "max_ms": round(max(durations), 3),
            "patch_bytes": size(request),
            "revise_bytes": full,
            "reduction_percent": round(100 * (1 - size(request) / full), 3),
        }
    finally:
        client.manage_model({"action": "delete", "modelId": handle})


if __name__ == "__main__":
    server = McpClient()
    try:
        server.start()
        print(json.dumps({"host": platform.platform(), "runs": [measure(server, n) for n in (1000, 10000)]}))
    finally:
        server.close()
