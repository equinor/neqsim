"""Contracts for notebook catalogs, workflow guides, and Markdown companions."""

import json
from pathlib import Path
import re
from typing import Iterator
import unittest
from urllib.parse import unquote

DOCS_DIR = Path(__file__).resolve().parent
REPOSITORY_ROOT = DOCS_DIR.parent
EXAMPLES_DIR = DOCS_DIR / "examples"
INDEX = EXAMPLES_DIR / "index.md"
LINK = re.compile(r"\[([^\]]+)\]\(([^)]+)\)")
CATALOG_ROW = re.compile(
    r"^\| \*\*(Source only|Partial|Executed)\*\* \|.*?"
    r"\[Markdown\]\(([^)]+\.md)\).*?"
    r"nbviewer\.org/github/equinor/neqsim/blob/master/docs/examples/"
    r"([^)\s]+\.ipynb)\)",
    re.MULTILINE,
)
LOCAL_LINK = re.compile(r"\[[^\]]+\]\((?!https?://|mailto:|#)([^)]+)\)")


def maintained_rows() -> list[tuple[str, str]]:
    """Return guide and notebook paths for the maintained-workflow table."""
    section = (
        INDEX.read_text(encoding="utf-8")
        .split("## Maintained workflow notebooks", 1)[1]
        .split("## Local notebook catalog", 1)[0]
    )
    rows: list[tuple[str, str]] = []
    nbviewer_prefix = "https://nbviewer.org/github/equinor/neqsim/blob/master/"
    colab_prefix = (
        "https://colab.research.google.com/github/equinor/neqsim/blob/master/"
    )
    for line in section.splitlines():
        if not line.startswith("| **") or "examples/notebooks/" not in line:
            continue
        links = dict(LINK.findall(line))
        assert {"Guide", "nbviewer", "Colab"} <= links.keys(), line
        assert links["nbviewer"].startswith(nbviewer_prefix), line
        assert links["Colab"].startswith(colab_prefix), line
        notebook_path = links["nbviewer"].removeprefix(nbviewer_prefix)
        assert links["Colab"].removeprefix(colab_prefix) == notebook_path, line
        rows.append((unquote(links["Guide"]), unquote(notebook_path)))
    return rows


def catalog_rows() -> list[tuple[str, str, str]]:
    """Return stored status, Markdown path, and notebook path for each local row."""
    return [
        (status, unquote(markdown_path), unquote(notebook_path))
        for status, markdown_path, notebook_path in CATALOG_ROW.findall(
            INDEX.read_text(encoding="utf-8")
        )
    ]


def prose_without_fences(text: str) -> str:
    """Remove fenced code so example syntax is not interpreted as documentation links."""
    prose: list[str] = []
    fence_marker = None
    for line in text.splitlines(keepends=True):
        fence = re.match(r"^\s*([\x60~]{3,})", line)
        if fence:
            marker = fence.group(1)[0]
            if fence_marker is None:
                fence_marker = marker
            elif fence_marker == marker:
                fence_marker = None
            continue
        if fence_marker is None:
            prose.append(line)
    return "".join(prose)


def local_links(page: Path) -> Iterator[tuple[str, Path]]:
    """Yield prose-local URLs and their resolved repository paths."""
    text = prose_without_fences(page.read_text(encoding="utf-8"))
    for match in LOCAL_LINK.finditer(text):
        link = match.group(1).strip()
        destination = unquote(link.split("#", 1)[0].split("?", 1)[0]).strip("<>")
        yield link, (page.parent / destination).resolve()


def stored_status(notebook: dict) -> str:
    """Return the status vocabulary used by the examples index."""
    code_cells = [
        cell for cell in notebook.get("cells", []) if cell.get("cell_type") == "code"
    ]
    executed = sum(cell.get("execution_count") is not None for cell in code_cells)
    has_error = any(
        output.get("output_type") == "error"
        for cell in code_cells
        for output in cell.get("outputs", [])
    )
    has_stderr = any(
        output.get("output_type") == "stream"
        and output.get("name") == "stderr"
        and "".join(output.get("text", [])).strip()
        for cell in code_cells
        for output in cell.get("outputs", [])
    )
    if executed == 0:
        return "Source only"
    if executed == len(code_cells) and not has_error and not has_stderr:
        return "Executed"
    return "Partial"


def test_maintained_workflows_have_guides_and_clean_notebooks() -> None:
    """Keep each maintained workflow tied to a guide and clean stored evidence."""
    rows = maintained_rows()
    assert len(rows) == 10
    for guide_name, notebook_name in rows:
        guide = (EXAMPLES_DIR / guide_name).resolve()
        notebook_path = REPOSITORY_ROOT / notebook_name
        assert guide.is_file(), guide_name
        assert notebook_path.is_file(), notebook_name
        notebook = json.loads(notebook_path.read_text(encoding="utf-8"))
        assert stored_status(notebook) == "Executed", notebook_name


def test_catalog_covers_every_local_notebook_and_companion() -> None:
    """Require one truthful catalog row for every notebook/companion pair."""
    rows = catalog_rows()
    notebooks = sorted(EXAMPLES_DIR.glob("*.ipynb"))
    assert len(rows) == len(notebooks)
    assert len(rows) >= 30

    cataloged_notebooks = {notebook for _status, _markdown, notebook in rows}
    assert cataloged_notebooks == {notebook.name for notebook in notebooks}

    index_text = INDEX.read_text(encoding="utf-8")
    for _status, markdown_name, notebook_name in rows:
        assert Path(markdown_name).stem == Path(notebook_name).stem
        assert (EXAMPLES_DIR / markdown_name).is_file()
        assert (EXAMPLES_DIR / notebook_name).is_file()
        colab_url = (
            "https://colab.research.google.com/github/equinor/neqsim/blob/master/"
            f"docs/examples/{notebook_name.replace(' ', '%20')}"
        )
        assert colab_url in index_text


def test_catalog_stored_status_matches_notebook_evidence() -> None:
    """Keep source-only, partial, and executed labels tied to committed outputs."""
    for declared, _markdown_name, notebook_name in catalog_rows():
        notebook = json.loads(
            (EXAMPLES_DIR / notebook_name).read_text(encoding="utf-8")
        )
        assert declared == stored_status(notebook), notebook_name


def test_companion_relative_links_are_explicit_existing_files() -> None:
    """Require every prose-local companion link to resolve to a file."""
    checked = 0
    for _status, markdown_name, _notebook_name in catalog_rows():
        page = EXAMPLES_DIR / markdown_name
        for link, target in local_links(page):
            checked += 1
            assert target.suffix, f"{page}: non-file local link {link}"
            assert target.is_file(), f"{page}: missing local target {link}"
    assert checked >= 100


def test_advanced_risk_guide_uses_canonical_safety_page() -> None:
    """Keep the repaired safety-package target explicit and stable."""
    text = (EXAMPLES_DIR / "AdvancedRiskFramework_Tutorial.md").read_text(
        encoding="utf-8"
    )
    assert "[Process safety documentation](../process/safety/index.md)" in text
    assert "[Process safety documentation](../process/safety/)" not in text


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_maintained_workflows_have_guides_and_clean_notebooks,
        test_catalog_covers_every_local_notebook_and_companion,
        test_catalog_stored_status_matches_notebook_evidence,
        test_companion_relative_links_are_explicit_existing_files,
        test_advanced_risk_guide_uses_canonical_safety_page,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
