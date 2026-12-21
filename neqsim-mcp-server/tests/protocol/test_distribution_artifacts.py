"""CI-safe checks of already-built process distribution artifacts."""

import os
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
VERSION = os.environ.get("NEQSIM_DISTRIBUTION_VERSION") or ET.parse(
    ROOT / "pom.xml"
).getroot().findtext("{*}properties/{*}revision")
if not VERSION:
    raise RuntimeError("Could not determine the NeqSim distribution version")


class DistributionArtifactsTest(unittest.TestCase):
    """Keep reusable process APIs in both Java 17 distributions and MCP in the server."""

    def test_artifact_contents(self):
        target = ROOT / "target"
        core_classes = (
            "neqsim/thermo/system/SystemSrkEos.class",
            "neqsim/integration/ValidationFramework.class",
            "neqsim/process/controllerdevice/ControlsBenchmarkSuite.class",
            "neqsim/util/agentic/AgentSession.class",
            "neqsim/util/validation/SimulationValidator.class",
        )
        for suffix, bundled in (("", False), ("-shaded", True)):
            path = target / f"neqsim-{VERSION}{suffix}.jar"
            with self.subTest(path=path), zipfile.ZipFile(path) as archive:
                entries = archive.namelist()
                self.assertEqual(len(entries), len(set(entries)))
                for name in core_classes:
                    self.assertIn(name, entries)
                    # Class-file version 61 is Java 17, even when CI builds on JDK 21.
                    self.assertEqual(int.from_bytes(archive.read(name)[6:8], "big"), 61, name)
                self.assertEqual("org/h2/Driver.class" in entries, bundled)
                self.assertEqual(
                    [name for name in entries if name.startswith(("neqsim/mcp/", "io/quarkus/"))],
                    [],
                )

    def test_thin_pom_exposes_only_external_dependencies(self):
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
        self.assertNotIn("com.equinor.neqsim", {group for group, _ in dependencies})


if __name__ == "__main__":
    unittest.main()
