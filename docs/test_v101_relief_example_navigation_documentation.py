"""Contracts for V-101 relief-example navigation from the safety landing."""

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
SAFETY_LANDING = ROOT / "docs/process/safety/README.md"
EXAMPLE_ROOT = ROOT / "examples/relief"
BENCHMARK_README = EXAMPLE_ROOT / "README.md"
EXECUTABLE = EXAMPLE_ROOT / "v101_disposal.py"
VERIFIER = EXAMPLE_ROOT / "verify_v101_disposal.py"
REPOSITORY_URL = "https://github.com/equinor/neqsim"
EXPECTED_LINKS = (
    f"{REPOSITORY_URL}/tree/master/examples/relief",
    f"{REPOSITORY_URL}/blob/master/examples/relief/v101_disposal.py",
    (
        f"{REPOSITORY_URL}/blob/master/examples/relief/"
        "verify_v101_disposal.py"
    ),
)


def test_safety_landing_routes_the_v101_relief_example() -> None:
    """Require direct routes to the benchmark, executable, and verifier."""
    landing = SAFETY_LANDING.read_text(encoding="utf-8")

    for link in EXPECTED_LINKS:
        assert link in landing
    assert "synthetic, numerically checked study" in landing
    assert "does not establish project relief or\nflare-system adequacy" in landing


def test_v101_relief_example_routes_are_source_backed() -> None:
    """Bind the landing routes to runnable repository files and their limits."""
    for path in (BENCHMARK_README, EXECUTABLE, VERIFIER):
        assert path.is_file(), path

    readme = BENCHMARK_README.read_text(encoding="utf-8")
    executable = EXECUTABLE.read_text(encoding="utf-8")
    verifier = VERIFIER.read_text(encoding="utf-8")

    assert "# V-101 coupled relief, blowdown and disposal benchmark" in readme
    assert (
        "python examples/relief/verify_v101_disposal.py "
        'v101-results --revision "$rev" --run'
    ) in readme
    assert "python examples/relief/v101_disposal.py" in readme
    assert "--network-profile reference" in readme
    assert "engineering qualification open" in readme
    assert 'NETWORK_PROFILE_REFERENCE = "reference"' in executable
    assert 'CASES = ("psv", "bdv", "simultaneous", "delayed", "wet")' in verifier


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_safety_landing_routes_the_v101_relief_example,
        test_v101_relief_example_routes_are_source_backed,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
