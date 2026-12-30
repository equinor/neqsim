"""Static contracts for dew-point examples in the flash calculations guide."""

from __future__ import annotations

import ast
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / "docs" / "thermo" / "flash_calculations_guide.md"
JAVA_TEST = ROOT / "neqsim-process/src" / "test" / "java" / "neqsim" / "DocExamplesCompilationTest.java"


def _example(mark: str, language: str) -> str:
    text = GUIDE.read_text(encoding="utf-8")
    pattern = (
        rf"<!-- {re.escape(mark)}:start -->\n"
        rf"```{language}\n(.*?)\n```\n"
        rf"<!-- {re.escape(mark)}:end -->"
    )
    match = re.search(pattern, text, flags=re.DOTALL)
    assert match is not None, f"missing {mark} example markers"
    return match.group(1)


def test_upper_dew_python_example_has_executable_contract() -> None:
    example = _example("flash-guide-upper-dew-python", "python")
    ast.parse(example)

    for token in (
        "from neqsim import jneqsim",
        "ConstantVolumeDepletion(gas.clone())",
        "cell.setRefineSaturationConditions(True)",
        "cell.calcSaturationConditions()",
        "abs(upper_bara - 120.292) < 0.01",
        '(120.29, {"gas", "oil"})',
        '(120.30, {"gas"})',
    ):
        assert token in example


def test_java_examples_are_linked_to_junit_regression() -> None:
    example = _example("flash-guide-direct-dew-java", "java")
    assert "System.out" not in example
    for token in (
        "public final class HydrocarbonDewPointExample",
        "import neqsim.util.exception.IsNaNException;",
        "public static void main(String[] args) throws IsNaNException",
        "operations.dewPointTemperatureFlash()",
        "Double.isFinite(dewPointCelsius)",
    ):
        assert token in example

    junit = JAVA_TEST.read_text(encoding="utf-8")
    for token in (
        "testFlashCalculationsGuideDewPointExamples",
        "new ConstantVolumeDepletion(condensate.clone())",
        "cell.setRefineSaturationConditions(true)",
        "assertEquals(120.292, cell.getSaturationPressure(), 0.01)",
        'insideEnvelope.hasPhaseType("oil")',
        'outsideEnvelope.hasPhaseType("oil")',
        "dewPointTemperatureFlash()",
        'Double.isFinite(gas.getTemperature("C"))',
    ):
        assert token in junit
