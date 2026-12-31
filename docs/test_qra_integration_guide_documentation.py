"""Contracts for the source-verified QRA integration guide."""

import re
from pathlib import Path
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / "docs" / "integration" / "QRA_INTEGRATION_GUIDE.md"
LEAK_MODEL = (
    ROOT
    / "neqsim-process/src"
    / "main"
    / "java"
    / "neqsim"
    / "process"
    / "safety"
    / "release"
    / "LeakModel.java"
)
SOURCE_TERM = LEAK_MODEL.with_name("SourceTermResult.java")
RELIEF = (
    ROOT
    / "neqsim-process/src"
    / "main"
    / "java"
    / "neqsim"
    / "process"
    / "util"
    / "fire"
    / "ReliefValveSizing.java"
)
RISK_MODEL = (
    ROOT
    / "neqsim-process/src"
    / "main"
    / "java"
    / "neqsim"
    / "process"
    / "safety"
    / "risk"
    / "RiskModel.java"
)
FRONT_MATTER = re.compile(r"\A---\n(?P<fields>.*?)\n---\n", re.DOTALL)
MARKDOWN_LINK = re.compile(r"\[[^\]]+\]\(([^)]+)\)")
JAVA_FENCE = re.compile(r"^```java\n(.*?)^```\s*$", re.MULTILINE | re.DOTALL)


def _guide() -> str:
    return GUIDE.read_text(encoding="utf-8")


def _visible_text(text: str) -> str:
    visible = []
    in_fence = False
    for line in text.splitlines():
        if re.match(r"^`{3,}", line):
            in_fence = not in_fence
            continue
        if not in_fence:
            visible.append(line)
    assert not in_fence, "unclosed fenced code block"
    return "\n".join(visible)


def _target_candidates(target: str):
    parsed = urlsplit(target.strip().strip("<>"))
    if parsed.scheme or parsed.netloc or target.startswith("#"):
        return ()
    relative = unquote(parsed.path)
    if not relative or relative.startswith("/"):
        return ()
    destination = (GUIDE.parent / relative).resolve()
    candidates = [destination]
    if not destination.suffix:
        candidates.extend(
            (
                destination.with_suffix(".md"),
                destination / "index.md",
                destination / "README.md",
            )
        )
    return tuple(candidates)


def test_metadata_structure_and_links() -> None:
    text = _guide()
    front_matter = FRONT_MATTER.match(text)
    assert front_matter is not None
    for key in ("title", "description", "keywords"):
        assert re.search(rf"^{key}:\s*.+$", front_matter.group("fields"), re.MULTILINE)

    visible = _visible_text(FRONT_MATTER.sub("", text, count=1))
    assert re.search(r"^#\s+", visible, re.MULTILINE) is None
    assert re.search(r"(?m)^\s*\$\$\s*$", text) is None
    for target in MARKDOWN_LINK.findall(visible):
        candidates = _target_candidates(target)
        if candidates:
            assert any(candidate.is_file() for candidate in candidates), target


def test_literal_program_and_owner_are_unique() -> None:
    text = _guide()
    examples = JAVA_FENCE.findall(text)
    assert len(examples) == 1
    assert text.count("<!-- qra-example: gas-source-term -->") == 1
    assert text.count("QraIntegrationGuideDocumentationTest.java") == 1
    assert text.count("./mvnw -Dtest=QraIntegrationGuideDocumentationTest test") == 1
    assert "public final class QraGasSourceTermExample" in examples[0]
    assert "System.out" not in text


def test_published_release_contract_matches_source() -> None:
    guide = _guide()
    leak = LEAK_MODEL.read_text(encoding="utf-8")
    result = SOURCE_TERM.read_text(encoding="utf-8")

    for signature in (
        "public SourceTermResult calculateSourceTerm(double duration, double timeStep)",
        "public Builder holeDiameter(double diameter, String unit)",
        "public Builder backPressure(double pressure, String unit)",
        "public Builder vesselVolume(double volume)",
    ):
        assert signature in leak

    for signature in (
        "public double[] getMassFlowRate()",
        "public double getTotalMassReleased()",
        "public double getPeakMassFlowRate()",
        "public void exportToCSV(String filename)",
        "public void exportToJSON(String filename)",
    ):
        assert signature in result

    for published in (
        '.holeDiameter(10.0, "mm")',
        '.backPressure(1.01325, "bar")',
        ".vesselVolume(1.0)",
        "release.calculateSourceTerm(2.0, 0.5)",
        "result.getPeakMassFlowRate()",
        "result.exportToCSV(csv.toString())",
        "result.exportToJSON(json.toString())",
    ):
        assert published in guide


def test_relief_and_risk_guidance_matches_static_apis() -> None:
    guide = _guide()
    relief = RELIEF.read_text(encoding="utf-8")
    risk = RISK_MODEL.read_text(encoding="utf-8")

    assert "private ReliefValveSizing()" in relief
    assert "public static PSVSizingResult calculateRequiredArea(" in relief
    assert "public RiskEvent addInitiatingEvent(" in risk
    assert "public RiskEvent addConditionalEvent(" in risk
    assert "static utility" in guide
    assert "RiskModel.addInitiatingEvent(...)" in guide

    stale_claims = (
        "new ReliefValveSizing(fluid)",
        "sizing.calculateRequiredArea()",
        "getReliefMassFlow()",
        "getDischargeTemperature()",
        "getInitialInventory()",
        "isBlowdownComplete()",
        "getMinimumWallTemperatureReached()",
        "getPhase(0).getBeta()",
        "getAntoineVaporPressure",
        "estimateEvaporationRate",
        "SourceTermDTO",
        "Should agree within 5%",
    )
    for stale in stale_claims:
        assert stale not in guide
