"""Contracts for the SI gas pseudopressure and pseudocritical guide."""

import re
from pathlib import Path
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / "docs" / "pvtsimulation" / "gas_pseudopressure_pseudocritical.md"
PSEUDOCRITICAL = (
    ROOT
    / "neqsim-process/src"
    / "main"
    / "java"
    / "neqsim"
    / "pvtsimulation"
    / "util"
    / "GasPseudoCriticalProperties.java"
)
PSEUDOPRESSURE = PSEUDOCRITICAL.with_name("GasPseudoPressure.java")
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


def test_metadata_structure_math_and_links() -> None:
    text = _guide()
    front_matter = FRONT_MATTER.match(text)
    assert front_matter is not None
    for key in ("title", "description", "keywords"):
        assert re.search(rf"^{key}:\s*.+$", front_matter.group("fields"), re.MULTILINE)

    visible = _visible_text(FRONT_MATTER.sub("", text, count=1))
    assert re.search(r"^#\s+", visible, re.MULTILINE) is None
    assert re.search(r"(?m)^\s*\$\$\s*$", text) is None
    assert "\\[" not in text
    assert "\\(" not in text
    for target in MARKDOWN_LINK.findall(visible):
        candidates = _target_candidates(target)
        if candidates:
            assert any(candidate.is_file() for candidate in candidates), target


def test_literal_program_and_owner_are_unique() -> None:
    text = _guide()
    examples = JAVA_FENCE.findall(text)
    assert len(examples) == 1
    assert text.count("<!-- gas-pseudopressure-example: si-sour-gas -->") == 1
    source = "../../neqsim-process/src/test/java/neqsim/documentation/GasPseudoPressureDocumentationTest.java"
    assert MARKDOWN_LINK.findall(_visible_text(text)).count(source) == 1
    assert text.count("./mvnw -Dtest=GasPseudoPressureDocumentationTest test") == 1
    assert "public final class GasPseudopressureSiExample" in examples[0]
    assert "System.out" not in text


def test_public_si_signatures_match_source() -> None:
    guide = _guide()
    critical = PSEUDOCRITICAL.read_text(encoding="utf-8")
    pressure = PSEUDOPRESSURE.read_text(encoding="utf-8")

    for signature in (
        "public static double pseudoCriticalTemperatureSutton(double gammaG)",
        "public static double pseudoCriticalPressureSutton(double gammaG)",
        "public static double[] wichertAzizCorrection(",
        "double tpcKelvin, double ppcBara, double yH2S, double yCO2)",
        "public static double pseudoReducedTemperature(double temperatureK, double tpcKelvin)",
        "public static double pseudoReducedPressure(double pressureBara, double ppcBara)",
    ):
        assert signature in critical

    for signature in (
        "public static double calculateFromCorrelation(",
        "double pressureBara, double referencePressureBara, double temperatureK,",
        "public static double deltaPseudoPressure(",
        "@return Pseudopressure difference (bara^2/cP)",
    ):
        assert signature in pressure

    for published in (
        "double reservoirTemperatureK = 366.48;",
        "double reservoirPressureBara = 137.9;",
        "wichertAzizCorrection(",
        "pseudoReducedTemperature(",
        "pseudoReducedPressure(",
        "calculateFromCorrelation(",
        "deltaPseudoPressure(",
        "bara²/cP",
    ):
        assert published in guide


def test_stale_mixed_unit_workflow_is_excluded() -> None:
    guide = _guide()
    stale = (
        "corrected[0]; // Rankine",
        "corrected[1]; // psia",
        "double TF = 200.0",
        "double P = 3000.0",
        "double T = 660.0",
        "Tpr = (TF + 459.67)",
        "P / corrected[1]",
    )
    for token in stale:
        assert token not in guide
