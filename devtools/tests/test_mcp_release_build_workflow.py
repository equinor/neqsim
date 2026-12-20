"""Verify the MCP release workflow builds and uploads exact artifacts."""

import unittest
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / ".github/workflows/publish-build-mcp-server-release.yml"


class MCPReleaseBuildWorkflowTest(unittest.TestCase):
    """Keep MCP release builds scoped and their artifact handoff deterministic."""

    def setUp(self):
        self.jobs = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))["jobs"]

    def test_install_is_scoped_to_mcp_and_process_modules(self):
        steps = self.jobs["build_mcp_server"]["steps"]
        install = next(
            step
            for step in steps
            if step.get("name") == "Install MCP library and process dependency"
        )
        self.assertIn("mvn -B -pl :neqsim-agentic -am install", install["run"])
        self.assertIn("-Djacoco.skip=true", install["run"])

    def test_upload_contains_only_the_versioned_runner_and_checksum(self):
        steps = self.jobs["build_mcp_server"]["steps"]
        upload = next(
            step
            for step in steps
            if step.get("uses", "").startswith("actions/upload-artifact@")
        )
        base = (
            "neqsim-mcp-server/target/neqsim-mcp-server-"
            "${{ steps.mcp_version.outputs.neqsim_version }}-runner.jar"
        )
        self.assertEqual(upload["with"]["path"].splitlines(), [base, base + ".sha256"])


if __name__ == "__main__":
    unittest.main()
