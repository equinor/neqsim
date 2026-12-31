"""Keep engineering page titles, stable fragment links and index routes."""

import re
import unittest
from pathlib import Path

DOCS = Path(__file__).resolve().parent
FRAGMENTS = {
    "current-capabilities": "current-neqsim-engineering-capabilities",
    "deliverables-and-handover": "engineering-deliverables-and-handover",
    "guide": "neqsim-engineering-guide",
    "pid-quality-review": "pid-quality-and-standards-review",
    "system-control-diagrams": "system-control-diagrams",
}


class EngineeringTitleNavigationTest(unittest.TestCase):
    """Protect the title boundary between the layout and guide bodies."""

    def test_layout_owns_the_page_title(self):
        layout = (DOCS / "_layouts/default.html").read_text(encoding="utf-8")
        self.assertRegex(layout, r'<h1\b[^>]*>\s*\{\{\s*page\.title\b')
        for page, fragment in FRAGMENTS.items():
            with self.subTest(page=page):
                source = (DOCS / f"engineering/{page}.md").read_text(
                    encoding="utf-8"
                )
                start, metadata, body = source.split("---\n", 2)
                self.assertEqual(start, "")
                self.assertRegex(metadata, r"(?m)^title:\s*\S")
                self.assertRegex(metadata, r"(?m)^description:\s*\S")
                prose = re.sub(
                    r"(?ms)^ {0,3}`{3,}[^\n]*\n.*?^ {0,3}`{3,}[ \t]*$",
                    "",
                    body,
                )
                self.assertNotRegex(prose, r"(?m)^ {0,3}#[ \t]+\S")
                self.assertEqual(prose.count(f'id="{fragment}"'), 1)

    def test_guides_remain_linked_from_both_indexes(self):
        landing = (DOCS / "engineering/index.md").read_text(encoding="utf-8")
        manual = (DOCS / "REFERENCE_MANUAL_INDEX.md").read_text(encoding="utf-8")
        for page in FRAGMENTS:
            with self.subTest(page=page):
                self.assertIn(f"]({page}.md)", landing)
                self.assertIn(f"](engineering/{page}.md)", manual)


if __name__ == "__main__":
    unittest.main()
