"""Resolve the audited documentation JUnit inventory to Surefire selectors."""

import argparse
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
INVENTORY = Path(__file__).with_name("documentation-junit-tests.txt")
TEST_ROOTS = {
    "core": ROOT / "neqsim-process/src/test/java",
    "mcp": ROOT / "neqsim-mcp-server/src/test/java",
}


def select_tests(module: str, inventory: Path = INVENTORY) -> list[str]:
    """Validate all inventory entries and return selectors for one module."""
    entries = []
    seen = set()
    for line in inventory.read_text(encoding="utf-8").splitlines():
        name = line.strip()
        if not name or name.startswith("#"):
            continue
        if not re.fullmatch(r"[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)+", name):
            raise ValueError(f"Invalid test class in {inventory}: {name}")
        if name in seen:
            raise ValueError(f"Duplicate documentation test: {name}")
        seen.add(name)
        relative = Path(*name.split(".")).with_suffix(".java")
        matches = [
            key for key, root in TEST_ROOTS.items() if (root / relative).is_file()
        ]
        if len(matches) != 1:
            raise ValueError(
                f"Documentation test {name} has {len(matches)} source files"
            )
        if matches[0] == module:
            entries.append(name)
    if not entries:
        raise ValueError(f"No documentation tests selected for {module}")
    return entries


def verify_reports(names: list[str], report_root: Path) -> None:
    """Require executed Surefire tests for every selected outer class."""
    for name in names:
        paths = list(report_root.glob(f"TEST-{name}.xml"))
        paths.extend(report_root.glob(f"TEST-{name}$*.xml"))
        executed = 0
        for path in paths:
            suite = ET.parse(path).getroot()
            executed += int(suite.attrib["tests"]) - int(suite.attrib.get("skipped", 0))
        if executed < 1:
            raise ValueError(f"No executed Surefire tests reported for {name}")


def main() -> None:
    """Print the selector or verify the corresponding Surefire reports."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("module", choices=TEST_ROOTS)
    parser.add_argument("--verify-reports", action="store_true")
    args = parser.parse_args()
    names = select_tests(args.module)
    if args.verify_reports:
        target = (
            ROOT / "neqsim-process"
            if args.module == "core"
            else ROOT / "neqsim-mcp-server"
        )
        verify_reports(names, target / "target/surefire-reports")
        print(f"Verified executed reports for {len(names)} {args.module} classes")
    else:
        print(",".join(names))


if __name__ == "__main__":
    main()
