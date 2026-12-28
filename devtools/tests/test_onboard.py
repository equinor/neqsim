"""Regression tests for the onboarding wizard."""

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import onboard

pytestmark = pytest.mark.ci


@pytest.mark.parametrize(
    ("version_output", "expected"),
    [
        ('java version "1.8.0_392"', False),
        ('openjdk version "17.0.13"', False),
        ("openjdk 21.0.1", True),
    ],
)
def test_step_java_requires_development_jdk_minimum(
    monkeypatch, capsys, version_output, expected
):
    """Only a JDK meeting the development minimum passes onboarding."""
    monkeypatch.setattr(
        onboard,
        "_run_cmd",
        lambda cmd, cwd=None, timeout=300: (True, "", version_output),
    )

    assert onboard.step_java(check_only=True) is expected
    if not expected:
        assert "JDK 21 or newer is required for development" in capsys.readouterr().out


def test_step_verify_fallback_script_does_not_format_inner_density_placeholder(
    monkeypatch,
):
    """Fallback script generation should not crash before _run_cmd executes it."""
    calls = []

    def fake_run_cmd(cmd, cwd=None, timeout=300):
        calls.append(cmd)
        if cmd[:3] == [sys.executable, "-c", "import neqsim"]:
            return False, "", "No Java runtime"
        if len(cmd) >= 3 and cmd[0] == sys.executable and cmd[1] == "-c":
            return False, "", "No Java runtime"
        return False, "", "unexpected command"

    monkeypatch.setattr(onboard, "_run_cmd", fake_run_cmd)

    ok = onboard.step_verify(check_only=False)

    assert not ok
    assert len(calls) == 2
    assert "SUCCESS density=" in calls[1][2]
    assert "{d:.2f}" not in calls[1][2]
