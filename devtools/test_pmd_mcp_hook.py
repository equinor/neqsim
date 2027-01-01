"""Check that the fast MCP hook retains the source gate's PMD configuration."""

from pathlib import Path
from xml.etree import ElementTree

import pytest

pytestmark = pytest.mark.ci
ROOT = Path(__file__).resolve().parents[1]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def test_mcp_hook_matches_source_gate():
    mcp = ElementTree.parse(ROOT / "neqsim-mcp-server/pom.xml").getroot()
    hook = ElementTree.parse(ROOT / ".config/pmd-mcp-hook.xml").getroot()
    plugin = "m:build/m:plugins/m:plugin[m:artifactId='maven-pmd-plugin']"
    source = mcp.find(f"m:profiles/m:profile[m:id='code-health-source']/{plugin}", NS)
    mcp_plugin = mcp.find(plugin, NS)
    fast_plugin = hook.find(plugin, NS)
    assert source is not None and mcp_plugin is not None and fast_plugin is not None
    assert fast_plugin.findtext("m:version", namespaces=NS) == mcp_plugin.findtext(
        "m:version", namespaces=NS
    )
    for setting in (
        "includeTests",
        "failOnViolation",
        "typeResolution",
        "printFailingErrors",
        "skipPmdError",
    ):
        assert fast_plugin.findtext(f"m:configuration/m:{setting}", namespaces=NS) == (
            source.findtext(f"m:configuration/m:{setting}", namespaces=NS)
        )
    for plugin_element in (source, fast_plugin):
        ruleset = plugin_element.findtext(
            "m:configuration/m:rulesets/m:ruleset", namespaces=NS
        )
        assert ruleset and ruleset.endswith("pmd-unused-locals.xml")
    mcp_release = mcp.findtext("m:properties/m:maven.compiler.release", namespaces=NS)
    assert mcp_release, "MCP POM must declare maven.compiler.release"
    hook_target_jdk = fast_plugin.findtext("m:configuration/m:targetJdk", namespaces=NS)
    assert hook_target_jdk == mcp_release
    for tag, path in (
        ("sourceDirectory", "src/main/java"),
        ("testSourceDirectory", "src/test/java"),
    ):
        configured = hook.findtext(f"m:build/m:{tag}", namespaces=NS)
        assert configured is not None
        assert configured.replace("${project.basedir}", str(ROOT / ".config")) == str(
            ROOT / ".config" / ".." / "neqsim-mcp-server" / path
        )
