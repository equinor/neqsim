"""CI-safe checks of already-built process distribution artifacts."""

import os
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

if __package__:
    from .test_artifact_version_contract import compiled_classes
else:
    from test_artifact_version_contract import compiled_classes

ROOT = Path(__file__).resolve().parents[3]
VERSION = os.environ.get("NEQSIM_DISTRIBUTION_VERSION") or ET.parse(
    ROOT / "pom.xml"
).getroot().findtext("{*}properties/{*}revision")
if not VERSION:
    raise RuntimeError("Could not determine the NeqSim distribution version")


class DistributionArtifactsTest(unittest.TestCase):
    """Verify process distributions exclude MCP server classes."""

    def test_artifact_contents(self):
        target = ROOT / "target"
        mcp_classes = set(compiled_classes(ROOT / "neqsim-mcp-server/target/classes"))
        for suffix, bundled in (("", False), ("-shaded", True)):
            path = target / f"neqsim-{VERSION}{suffix}.jar"
            with self.subTest(path=path), zipfile.ZipFile(path) as archive:
                entries = archive.namelist()
                self.assertEqual(len(entries), len(set(entries)))
                self.assertIn("neqsim/thermo/system/SystemSrkEos.class", entries)
                self.assertEqual("org/h2/Driver.class" in entries, bundled)
                self.assertFalse(mcp_classes.intersection(entries))

    def test_thin_pom_exposes_dependencies_without_agentic(self):
        pom = ROOT / "neqsim-distribution" / "dependency-reduced-pom.xml"
        root = ET.parse(pom).getroot()
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        self.assertEqual(root.findtext("m:version", namespaces=ns), VERSION)
        dependencies = {
            (
                dependency.findtext("m:groupId", namespaces=ns),
                dependency.findtext("m:artifactId", namespaces=ns),
            )
            for dependency in root.findall("m:dependencies/m:dependency", ns)
        }
        self.assertIn(("com.h2database", "h2"), dependencies)
        self.assertNotIn(("com.equinor.neqsim", "neqsim-agentic"), dependencies)
        self.assertNotIn(("com.equinor.neqsim", "neqsim-mcp-server"), dependencies)
        self.assertNotIn(("com.equinor.neqsim", "neqsim-process"), dependencies)


if __name__ == "__main__":
    unittest.main()
