"""Return the reviewed TEG/Stahl drawing and the full report from the same solved case."""

import argparse
import asyncio
import base64
import hashlib
import io
import json
import subprocess
import sys
import tempfile
import zipfile
from datetime import timedelta
from pathlib import Path
from xml.etree import ElementTree

HERE = Path(__file__).resolve().parent
ASSETS = HERE / "assets"
OUTPUT_OPTIONS = {
    "includeFullReport",
    "includeEquipmentList",
    "equipmentListOptions",
    "includeDrawio",
}
REGISTER_FILES = ("equipment-list.xlsx", "equipment-list.html", "equipment-list.json")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def json_digest(value):
    canonical = json.dumps(
        value,
        sort_keys=True,
        ensure_ascii=False,
        separators=(",", ":"),
        allow_nan=False,
    )
    return digest(canonical.encode("utf-8"))


async def run_server(command, equipment_options):
    from mcp import ClientSession, StdioServerParameters
    from mcp.client.stdio import stdio_client

    process = json.loads((HERE / "TEG_Stahl_MCP.json").read_text(encoding="utf-8"))
    process["includeFullReport"] = True
    process["includeEquipmentList"] = True
    if equipment_options is not None:
        process["equipmentListOptions"] = equipment_options
    definition = json.dumps(process, ensure_ascii=False)
    transport = StdioServerParameters(command=command[0], args=command[1:])
    timeout = timedelta(minutes=5)
    async with stdio_client(transport) as (reader, writer), ClientSession(
        reader, writer, read_timeout_seconds=timeout
    ) as session:
        await session.initialize()
        result = await session.call_tool(
            "runProcess", {"processJson": definition}, read_timeout_seconds=timeout
        )
        if result.isError:
            raise ValueError("runProcess returned an MCP error")
        return json.loads(result.content[0].text)


def report_from_result(result):
    if result.get("status") != "success":
        raise ValueError("The MCP simulation did not succeed")
    artifact = result.get("fullReport", {})
    if artifact.get("status") != "AVAILABLE" or artifact.get("encoding") != "base64":
        raise ValueError("The complete report was unavailable in the response")
    archive = base64.b64decode(artifact["content"], validate=True)
    if len(archive) != artifact["byteLength"]:
        raise ValueError("Incomplete full-report payload")
    return archive


def export(archive, destination, require_equipment=False, quiet=False):
    manifest = json.loads((HERE / "manifest.json").read_text(encoding="utf-8"))
    for name, expected in manifest["files"].items():
        if digest((ASSETS / name).read_bytes()) != expected:
            raise ValueError(f"Reviewed asset differs from the manifest: {name}")
    with zipfile.ZipFile(io.BytesIO(archive)) as full:
        if full.testzip() is not None:
            raise ValueError("Full report archive failed integrity checking")
        report = json.loads(full.read("report.json"))
        full.getinfo("index.html")
        register = {
            name: full.read(name) for name in REGISTER_FILES if name in full.namelist()
        }
        if (register or require_equipment) and (
            len(register) != len(REGISTER_FILES) or not all(register.values())
        ):
            raise ValueError(
                "The full report must contain complete XLSX, HTML and JSON equipment lists"
            )
    if report.get("status") != "success" or not report["provenance"].get("converged"):
        raise ValueError("A successful converged process result is required")
    for key, expected in manifest["resultDigests"].items():
        value = report[key]
        if key == "processDefinition":
            # Only top-level presentation choices are independent of the reviewed calculation.
            value = {
                name: field
                for name, field in value.items()
                if name not in OUTPUT_OPTIONS
            }
        if json_digest(value) != expected:
            raise ValueError(
                f"{key} differs from the reviewed operating case; drawing withheld"
            )

    specs = sorted(ASSETS.glob("[0-9][0-9].json"))
    drawing = (ASSETS / "approved.drawio").read_bytes()
    if (
        len(ElementTree.fromstring(drawing).findall("diagram")) != len(specs)
        or len(specs) != 6
    ):
        raise ValueError("Sheet count differs from the approved drawing set")
    with tempfile.TemporaryDirectory() as work:
        review = Path(work) / "layout-review.json"
        subprocess.run(
            [
                sys.executable,
                "-I",
                str(ASSETS / "pfd_layout_check.py"),
                *map(str, specs),
                "--strict",
                "--quiet",
                "--json",
                str(review),
            ],
            check=True,
            timeout=60,
        )
        checks = json.loads(review.read_text(encoding="utf-8"))
        if len(checks) != 6 or any(
            row["status"] != "PASS" or row["counts"]["WARN"] or row["counts"]["ERROR"]
            for row in checks
        ):
            raise ValueError("The full set of sheets did not pass strict layout review")
        # Build the entire package before opening the requested output file.
        data = io.BytesIO()
        with zipfile.ZipFile(data, "w", zipfile.ZIP_DEFLATED) as bundle:
            bundle.writestr("TEG_Stahl.drawio", drawing)
            bundle.writestr("process-report.zip", archive)
            for name, content in register.items():
                bundle.writestr(f"equipment/{name}", content)
            bundle.write(review, "layout-review.json")
            bundle.write(HERE / "manifest.json", "drawing-source.json")
        with destination.open("xb") as result:
            result.write(data.getvalue())
    if not quiet:
        print(
            f"PASS on {len(checks)} sheets. Drawing, new full report and {len(register)} "
            f"equipment-list files saved in {destination}"
        )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument(
        "--response", type=Path, help="Decoded runProcess tool result JSON"
    )
    source.add_argument(
        "--report", type=Path, help="Full process-report.zip from runProcess"
    )
    source.add_argument(
        "--server",
        nargs=argparse.REMAINDER,
        help="stdio server command and args (last option)",
    )
    parser.add_argument(
        "--equipment-options",
        type=Path,
        help="Optional equipmentListOptions JSON object for the live server request",
    )
    parser.add_argument(
        "--require-equipment",
        action="store_true",
        help="Require all three register files when reading a saved response or report",
    )
    parser.add_argument("--output", type=Path, default=Path("TEG_Stahl_result.zip"))
    args = parser.parse_args()
    options = None
    if args.equipment_options:
        if not args.server:
            parser.error("--equipment-options applies to a live stdio run")
        options = json.loads(args.equipment_options.read_text(encoding="utf-8"))
        if not isinstance(options, dict):
            parser.error("--equipment-options requires a JSON object")
    if args.report:
        data = args.report.read_bytes()
    elif args.response:
        data = report_from_result(json.loads(args.response.read_text(encoding="utf-8")))
    elif args.server:
        data = report_from_result(asyncio.run(run_server(args.server, options)))
    else:
        parser.error("--server requires a server executable")
    export(data, args.output, args.require_equipment or bool(args.server))


if __name__ == "__main__":
    main()
