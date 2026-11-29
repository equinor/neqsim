"""Structural regression contracts for editable draw.io PFD export."""
import copy
import tempfile
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

from export_drawio import export_drawio


class DrawioExportTest(unittest.TestCase):
    def setUp(self):
        self.spec = {
            "schema": "neqsim.pfd_layout.v1",
            "canvas": {"height": 50},
            "nodes": [
                {"id": "sep", "kind": "vessel", "bbox": [10, 10, 4, 12]},
                {"id": "gas", "kind": "boundary", "bbox": [30, 5, 4, 4]},
                {"id": "oil", "kind": "boundary", "bbox": [30, 15, 4, 4]},
                {"id": "water", "kind": "boundary", "bbox": [30, 25, 4, 4]},
            ],
            "edges": [
                {"id": "g", "from": "sep", "to": "gas", "points": [[12, 10], [12, 7], [30, 7]]},
                {"id": "o", "from": "sep", "to": "oil", "points": [[14, 16], [30, 17]]},
                {"id": "w", "from": "sep", "to": "water", "points": [[12, 22], [12, 27], [30, 27]]},
                {"id": "r", "from": "oil", "to": "sep", "points": [[34, 17], [38, 17], [38, 35], [8, 35], [8, 16], [10, 16]]},
            ],
            "tables": [{"title": "Flow", "columns": ["Stream", "kg/s"], "rows": [["w", 0], ["o", None]]}],
        }

    def render(self, spec=None, **kwargs):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "test.drawio"
            export_drawio(self.spec if spec is None else spec, path, **kwargs)
            return ET.parse(path).getroot()

    def test_editable_phase_ports_recycle_and_missing_data(self):
        doc = self.render()
        cells = {c.get("id"): c for c in doc.findall(".//mxCell")}
        for stream, target, port in (("g", "gas", "exitY=0.0;"), ("o", "oil", "exitX=1.0;"), ("w", "water", "exitY=1.0;")):
            edge = cells["edge-" + stream]
            self.assertEqual(edge.get("source"), "node-sep")
            self.assertEqual(edge.get("target"), "node-" + target)
            self.assertIn(port, edge.get("style"))
        recycle = cells["edge-r"]
        self.assertEqual(recycle.get("target"), "node-sep")
        self.assertEqual(len(recycle.findall("./mxGeometry/Array/mxPoint")), 4)
        self.assertEqual(cells["table-0-1-1"].get("value"), "0")
        self.assertEqual(cells["table-0-2-1"].get("value"), "")

    def test_reviewed_symbol_reference_preserves_connector_identity(self):
        spec = copy.deepcopy(self.spec)
        spec["drawio_symbol_catalog"] = {"fixture": {
            "standard": "fixture only", "edition": "1", "reference": "test",
            "source": "test fixture", "reviewed_by": "fixture",
            "native_shape": "mxgraph.pid.example.fixture",
        }}
        spec["nodes"][0]["drawio_symbol"] = "fixture"
        doc = self.render(spec, require_reviewed_symbols=True)
        node = doc.find(".//object[@id='node-sep']")
        self.assertIsNotNone(node)
        self.assertIn("fixture only", node.get("symbolReference"))
        self.assertIn("shape=mxgraph.pid.example.fixture;", node.find("mxCell").get("style"))
        self.assertEqual(doc.find(".//mxCell[@id='edge-g']").get("source"), "node-sep")

    def test_missing_provenance_and_duplicate_ids_fail_closed(self):
        with self.assertRaisesRegex(ValueError, "Missing reviewed symbol"):
            self.render(require_reviewed_symbols=True)
        spec = copy.deepcopy(self.spec)
        spec["edges"].append(copy.deepcopy(spec["edges"][0]))
        with self.assertRaisesRegex(ValueError, "Duplicate draw.io cell ID"):
            self.render(spec)


if __name__ == "__main__":
    unittest.main()
