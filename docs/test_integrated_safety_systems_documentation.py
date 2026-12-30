"""Contracts for the integrated safety-systems documentation."""

from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PAGE_PATH = ROOT / "docs" / "safety" / "INTEGRATED_SAFETY_SYSTEMS.md"
SOURCE_PATH = (
    ROOT
    / "neqsim-process/src"
    / "test"
    / "java"
    / "neqsim"
    / "process"
    / "util"
    / "example"
    / "IntegratedSafetySystemExample.java"
)


def _page() -> str:
    return PAGE_PATH.read_text(encoding="utf-8")


def _source() -> str:
    return SOURCE_PATH.read_text(encoding="utf-8")


def test_page_has_metadata_and_the_maintained_entry_point() -> None:
    page = _page()

    assert page.startswith("---\n")
    assert "title: Integrated Safety Systems Demonstration" in page
    assert (
        "../../neqsim-process/src/test/java/neqsim/process/util/example/"
        "IntegratedSafetySystemExample.java"
    ) in page
    assert "illustrative test software" in page


def test_maven_command_is_shell_and_uses_the_test_classpath() -> None:
    page = _page()

    assert "```java" not in page
    command = re.search(r"```bash\n(.*?)\n```", page, flags=re.DOTALL)
    assert command is not None
    assert "./mvnw -q -DskipTests test-compile exec:java" in command.group(1)
    assert "-Dexec.classpathScope=test" in command.group(1)
    assert (
        "-Dexec.mainClass=neqsim.process.util.example." "IntegratedSafetySystemExample"
    ) in command.group(1)


def test_page_states_safety_credit_and_model_limits() -> None:
    page = _page()

    required_limits = (
        "does not verify a safety instrumented function",
        "does not, by itself, establish SIL 3",
        "PFDavg or PFH calculation",
        "relief-device capacity",
        "blowdown duration",
        "proof-test interval",
        "stable calculation identities",
    )
    for statement in required_limits:
        assert statement in page

    assert "SIL-3 (PFD:" not in page
    assert "HIPPS successfully prevented overpressure" not in page
    assert "PSV provided final mechanical protection" not in page
    assert "new HIPPSController" not in page
    assert "new ESDController" not in page
    assert "setOpeningTime(" not in page


def test_documented_constants_and_scenarios_match_source() -> None:
    source = _source()

    source_contract = (
        "HIGH_PRESSURE_ALARM = 55.0",
        "HIGH_HIGH_PRESSURE_ALARM = 58.0",
        "HIPPS_ACTIVATION_PRESSURE = 60.0",
        "PSV_SET_PRESSURE = 65.0",
        "FIRE_DETECTION_TEMPERATURE = 150.0",
        "p1 >= HIPPS_ACTIVATION_PRESSURE && p2 >= HIPPS_ACTIVATION_PRESSURE",
        "new SystemSrkEos(298.15, 70.0)",
        'highPressureFeed.setFlowRate(15000.0, "kg/hr")',
        "runScenario1_NormalOperation(",
        "runScenario2_HIPPSActivation(",
        "runScenario3_ESDAndBlowdown(",
        "runScenario4_PSVRelief(",
    )
    for source_anchor in source_contract:
        assert source_anchor in source


def test_related_documentation_targets_exist() -> None:
    page = _page()
    targets = re.findall(r"\[[^]]+\]\(([^)]+\.md)\)", page)

    assert targets
    for target in targets:
        assert (PAGE_PATH.parent / target).resolve().is_file(), target


def load_tests(loader, tests, pattern):
    """Register function contracts with the documentation unittest CI gate."""
    return unittest.TestSuite(
        unittest.FunctionTestCase(contract)
        for contract in (
            test_page_has_metadata_and_the_maintained_entry_point,
            test_maven_command_is_shell_and_uses_the_test_classpath,
            test_page_states_safety_credit_and_model_limits,
            test_documented_constants_and_scenarios_match_source,
            test_related_documentation_targets_exist,
        )
    )
