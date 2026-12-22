"""Check MCP STDIO discovery through the production Docker entrypoint."""

import json
import subprocess
import sys


def discover(server):
    """Perform the MCP handshake and require a nonempty tool catalog."""
    def send(method, params, request_id=None):
        message = {"jsonrpc": "2.0", "method": method, "params": params}
        if request_id is not None:
            message["id"] = request_id
        print(json.dumps(message), file=server.stdin, flush=True)
        if request_id is None:
            return None
        reply = json.loads(server.stdout.readline())
        if reply.get("id") != request_id or "result" not in reply:
            raise RuntimeError(f"Unexpected {method} response: {reply}")
        return reply["result"]

    info = send("initialize", {
        "protocolVersion": "2025-11-25",
        "capabilities": {},
        "clientInfo": {"name": "release-check", "version": "1"},
    }, 1)
    if not info.get("serverInfo"):
        raise RuntimeError("Missing MCP server identity")
    send("notifications/initialized", {})
    if not send("tools/list", {}, 2).get("tools"):
        raise RuntimeError("Empty MCP tool catalog")


if __name__ == "__main__":
    with subprocess.Popen(
        ["docker", "run", "--rm", "-i", sys.argv[1]],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
    ) as process:
        discover(process)
        process.stdin.close()
        if process.wait(timeout=30):
            raise SystemExit("MCP image exited unsuccessfully")
