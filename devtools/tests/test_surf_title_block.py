"""Regression for SURF title-block text that extends outside the A3 sheet."""

import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import fa_draw
import pfd_layout_check
from psr_diagrams import kit


@pytest.mark.parametrize(
    "document_title",
    [
        "Integrated field development",
        (
            "Integrated field development with OPM Flow, SURF and topside facilities: "
            "production and injection qualifications and sensitivity calculations"
        ),
        "Narrow lettering " + "i" * 150,
        "Wide lettering " + "W" * 150,
    ],
)
def test_surf_title_block_stays_within_cell(tmp_path, document_title):
    """Check SVG bounds as well as the actual drawing cell and retained metadata."""
    sheet_title = "Production process-flow and functional sheet"
    tb = {
        "company": "Example",
        "project": "Large field",
        "title": document_title,
        "document_number": "DEMO",
        "revision": "0",
        "issue_status": "SCREENING",
        "date": "2027-01-01",
        "drawn_by": "not assigned",
        "checked_by": "not assigned",
        "approved_by": "not assigned",
        "revision_history": [],
    }
    sheet = fa_draw.Sheet("DWG-03", 3, 15, sheet_title, tb, "not to scale", "SCREENING")
    svg = tmp_path / "sheet.svg"
    svg.write_text(sheet.render(), encoding="utf-8")
    spec = pfd_layout_check.load_svg(str(svg))
    title = next(
        label
        for label in spec["labels"]
        if label["x"] == pytest.approx(264.0) and label["y"] == pytest.approx(265.9)
    )
    assert title["bbox"][0] + title["bbox"][2] <= 410.0
    assert kit.text_w(title["text"], title["font_size"], bold=True) <= 146.0
    assert title["font_size"] >= 2.2
    assert not any(
        f["code"] == "TEXT_OUTSIDE_CANVAS"
        for f in pfd_layout_check.review(str(svg)).findings
    )
    full_title = f"{document_title} - {sheet_title}"
    if len(document_title) < 50:
        assert title["text"] == full_title
        assert title["font_size"] == 3.4
    else:
        assert title["text"].endswith("...")
    assert sheet.spec(sheet.qa())["title_block"]["title"] == document_title
    assert sheet.spec(sheet.qa())["title"] == sheet_title
