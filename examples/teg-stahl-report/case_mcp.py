"""MCP stdio tool for the qualified TEG/Stahl operating point."""

import base64
import io
import json
import os
import tempfile
import zipfile
from pathlib import Path

from export import HERE, export, report_from_result, run_server
from mcp.server.fastmcp import FastMCP
from mcp.types import TextContent

app = FastMCP("TEG/Stahl process report")


@app.tool(name="runTegStahlReport")
async def run_teg_stahl_report() -> list[TextContent]:
    """Solve the approved TEG/Stahl case, check all six sheets and return the full ZIP report."""
    command = json.loads(os.environ.get("NEQSIM_STDIO_COMMAND_JSON", "[]"))
    if (
        not isinstance(command, list)
        or not command
        or not all(isinstance(x, str) and x for x in command)
    ):
        raise ValueError(
            "Configure NEQSIM_STDIO_COMMAND_JSON as a JSON array with the server command and arguments"
        )
    options = json.loads((HERE / "equipment-options.json").read_text(encoding="utf-8"))
    upstream = await run_server(command, options)
    report = report_from_result(upstream)
    with tempfile.TemporaryDirectory() as temp_dir:
        checked = Path(temp_dir) / "checked.zip"
        export(report, checked, require_equipment=True, quiet=True)
        buffer = io.BytesIO()
        with (
            zipfile.ZipFile(checked) as vetted,
            zipfile.ZipFile(io.BytesIO(report)) as generated,
        ):
            with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as result:
                for name in (
                    "index.html",
                    "report.json",
                    "equipment-list.html",
                    "equipment-list.json",
                    "equipment-list.xlsx",
                ):
                    result.writestr(name, generated.read(name))
                for name in (
                    "TEG_Stahl.drawio",
                    "layout-review.json",
                    "drawing-source.json",
                ):
                    result.writestr(name, vetted.read(name))
            reviews = json.loads(vetted.read("layout-review.json"))
    data = buffer.getvalue()
    return [
        TextContent(
            type="text",
            text=json.dumps(
                {
                    "status": "PASS",
                    "sheetsPassed": len(reviews),
                    "encoding": "base64",
                    "mediaType": "application/zip",
                    "fileName": "TEG_Stahl_rapport.zip",
                    "byteLength": len(data),
                    "content": base64.b64encode(data).decode("ascii"),
                },
                separators=(",", ":"),
            ),
        )
    ]


if __name__ == "__main__":
    app.run(transport="stdio")
