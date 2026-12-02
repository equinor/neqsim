"""PfdDiagram options: Norwegian legend and phase-band texts without patching module globals, symbol direction."""

import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import pfd_diagram as pd  # noqa: E402


def _diagram(language):
    d = pd.PfdDiagram("t", width_in=7.0, height_in=4.0, language=language)
    d.node("a", "A", 20.0, 20.0, kind="boundary")
    d.node("b", "B", 60.0, 20.0, kind="boundary")
    d.edge("a", "r", "b", "l", fluid="mixed", stream="1")
    d.edge("a", "b", "b", "b", fluid="water", stream="2")
    return d


def test_norwegian_legend_and_bands():
    d = _diagram("no")
    d._setup_measure()
    labels = [item[3] for item in d._legend_items()["items"]]
    assert labels == ["flerfase", "vann"]
    assert list(d.phase_bands().values())
    assert [b["label"] for b in d.bands] == ["GASS", "OLJE / VÆSKE HC", "VANN"]


def test_default_language_is_english():
    d = _diagram("en")
    d._setup_measure()
    labels = [item[3] for item in d._legend_items()["items"]]
    assert labels == ["multiphase", "water"]
    d.phase_bands()
    assert d.bands[0]["label"] == "GAS"
    assert pd.PfdDiagram("t").language == "en"


def test_fluid_label_override():
    d = pd.PfdDiagram(
        "t",
        width_in=7.0,
        height_in=4.0,
        language="no",
        fluid_labels={"water": "produsert vann"},
    )
    d.node("a", "A", 20.0, 20.0, kind="boundary")
    d.node("b", "B", 60.0, 20.0, kind="boundary")
    d.edge("a", "r", "b", "l", fluid="water", stream="1")
    d._setup_measure()
    assert [item[3] for item in d._legend_items()["items"]] == ["produsert vann"]


def test_pump_symbol_points_to_discharge():
    d = pd.PfdDiagram("t", width_in=7.0, height_in=4.0)
    d.node("a", "A", 80.0, 20.0, kind="boundary")
    d.node("p", "P-1", 50.0, 20.0, kind="pump")
    d.node("q", "P-2", 50.0, 40.0, kind="pump")
    d.node("b", "B", 20.0, 20.0, kind="boundary")
    d.edge("a", "l", "p", "r", fluid="oil", stream="1")
    d.edge("p", "l", "b", "r", fluid="oil", stream="2")
    d.edge("a", "b", "q", "t", fluid="oil", stream="3")
    assert d.symbol_direction("p") == "l"  # right-to-left flow: discharge on the left
    assert d.symbol_direction("q") == "b"  # only an inlet from the top: points down
    assert d.symbol_direction("b") == "l"


def test_legend_line_style_follows_the_streams():
    d = pd.PfdDiagram("t", width_in=7.0, height_in=4.0)
    d.node("a", "A", 20.0, 20.0, kind="boundary")
    d.node("b", "B", 60.0, 20.0, kind="boundary")
    d.edge("a", "r", "b", "l", fluid="glycol", dash="--", stream="1")
    d.edge("a", "b", "b", "b", fluid="glycol", dash="--", stream="2")
    d.edge("a", "t", "b", "t", fluid="gas", stream="3")
    d.edge("b", "r", "a", "l", fluid="water", dash=":", stream="4", role="recycle")
    d.edge("b", "r", "a", "l", fluid="water", stream="5", role="recycle")
    assert d.fluid_dash("glycol") == "--"
    assert d.fluid_dash("gas") is None
    assert d.fluid_dash("water") is None  # mixed styles: the legend stays solid

