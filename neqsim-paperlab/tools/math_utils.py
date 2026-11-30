"""
math_utils — LaTeX equation processing for book renderers.

Provides:
- LaTeX → OMML conversion for native Word equations (via latex2mathml + MML2OMML.XSL)
- LaTeX → Unicode fallback for ODF and plain-text rendering
- Display/inline equation extraction from markdown text
"""

import os
import re
import tempfile
from pathlib import Path

# ---------------------------------------------------------------------------
# LaTeX → MathML → OMML for native Word equations
# ---------------------------------------------------------------------------

_MML2OMML_PATH = None


def _find_mml2omml_xsl():
    """Locate Microsoft's MML2OMML.XSL on the system."""
    global _MML2OMML_PATH
    if _MML2OMML_PATH is not None:
        return _MML2OMML_PATH

    candidates = [
        r"C:\Program Files\Microsoft Office\root\Office16\MML2OMML.XSL",
        r"C:\Program Files (x86)\Microsoft Office\root\Office16\MML2OMML.XSL",
        r"C:\Program Files\Microsoft Office\Office16\MML2OMML.XSL",
        r"C:\Program Files\Microsoft Office\root\Office15\MML2OMML.XSL",
    ]
    for p in candidates:
        if os.path.isfile(p):
            _MML2OMML_PATH = p
            return p
    _MML2OMML_PATH = ""
    return ""


def latex_to_omml(latex_str):
    """Convert a LaTeX math string to OMML XML element for Word.

    Returns an lxml Element (oMathPara or oMath) that can be appended
    to a python-docx paragraph, or None if conversion fails.
    """
    try:
        import latex2mathml.converter
        from lxml import etree
    except ImportError:
        return None

    xsl_path = _find_mml2omml_xsl()
    if not xsl_path:
        return None

    # Clean LaTeX for latex2mathml compatibility
    cleaned = _clean_latex_for_mathml(latex_str)

    try:
        mathml_str = latex2mathml.converter.convert(cleaned)
    except Exception:
        return None

    try:
        # Parse MathML
        mathml_dom = etree.fromstring(mathml_str.encode("utf-8"))

        # Load XSLT
        xsl_dom = etree.parse(xsl_path)
        transform = etree.XSLT(xsl_dom)

        # Transform MathML → OMML
        omml_dom = transform(mathml_dom)
        return omml_dom.getroot()
    except Exception:
        return None


def _clean_latex_for_mathml(latex_str):
    """Pre-process LaTeX for better latex2mathml compatibility.

    Authors frequently write multi-line display equations and use alignment
    environments or spacing macros that ``latex2mathml`` does not support.
    Without normalisation these silently fail to convert and the Word renderer
    falls back to ugly plain text. This routine flattens such constructs so the
    equation still converts to native OMML.
    """
    s = latex_str.strip()
    # Flatten multi-line display equations: collapse newlines and runs of
    # whitespace to a single space so the LaTeX is a single logical line.
    s = re.sub(r"\s*\n\s*", " ", s)
    # Drop alignment environments that latex2mathml cannot parse
    # (\begin{aligned}...\end{aligned}, align, gathered, split, ...).
    s = re.sub(
        r"\\begin\{(aligned|align\*?|gathered|gather\*?|split|cases|array)\}"
        r"(?:\{[^}]*\})?",
        "",
        s,
    )
    s = re.sub(
        r"\\end\{(aligned|align\*?|gathered|gather\*?|split|cases|array)\}", "", s
    )
    # Alignment tab markers and line breaks become spacing in a flat equation.
    s = s.replace("&", " ")
    s = re.sub(r"\\\\(?:\[[^\]]*\])?", r" \\quad ", s)
    # Remove \left and \right (latex2mathml handles bare delimiters)
    s = s.replace(r"\left(", "(").replace(r"\right)", ")")
    s = s.replace(r"\left[", "[").replace(r"\right]", "]")
    s = s.replace(r"\left\{", r"\{").replace(r"\right\}", r"\}")
    s = s.replace(r"\left.", "").replace(r"\right.", "")
    s = s.replace(r"\left|", "|").replace(r"\right|", "|")
    # Replace \text{} with \mathrm{} for latex2mathml
    s = re.sub(r"\\text\{([^}]*)\}", r"\\mathrm{\1}", s)
    # \displaystyle / \textstyle / \scriptstyle are sizing hints latex2mathml
    # does not need; strip them so they don't leak into the output as literals.
    s = re.sub(r"\\(displaystyle|textstyle|scriptstyle|scriptscriptstyle)\s*", "", s)
    # Replace \tag{...} — latex2mathml doesn't support it
    s = re.sub(r"\\tag\{[^}]*\}", "", s)
    return s.strip()


# ---------------------------------------------------------------------------
# Capability self-test
# ---------------------------------------------------------------------------

_OMML_AVAILABLE = None


def omml_available():
    """Return True if native LaTeX -> OMML conversion is fully operational.

    Performs a one-off conversion of a trivial equation and caches the result.
    This catches the common silent-degradation cases where the ``latex2mathml``
    package is missing or Microsoft's ``MML2OMML.XSL`` cannot be located, in
    which all equations would otherwise fall back to plain text without warning.

    Returns
    -------
    bool
        True when a probe equation converts to an OMML element, else False.
    """
    global _OMML_AVAILABLE
    if _OMML_AVAILABLE is not None:
        return _OMML_AVAILABLE
    try:
        _OMML_AVAILABLE = latex_to_omml(r"a = b") is not None
    except Exception:
        _OMML_AVAILABLE = False
    return _OMML_AVAILABLE


def omml_unavailable_reason():
    """Return a human-readable reason why OMML conversion is unavailable.

    Returns
    -------
    str
        Empty string when OMML is available; otherwise a remediation hint.
    """
    if omml_available():
        return ""
    try:
        import latex2mathml.converter  # noqa: F401
    except ImportError:
        return (
            "the 'latex2mathml' package is not installed "
            "(run: pip install latex2mathml lxml)"
        )
    if not _find_mml2omml_xsl():
        return (
            "Microsoft's MML2OMML.XSL stylesheet was not found "
            "(requires Microsoft Office, or set the stylesheet path)"
        )
    return "LaTeX -> OMML conversion failed for an unknown reason"


# ---------------------------------------------------------------------------
# LaTeX → Unicode fallback (for ODF and environments without OMML)
# ---------------------------------------------------------------------------

_GREEK = {
    r"\alpha": "\u03b1",
    r"\beta": "\u03b2",
    r"\gamma": "\u03b3",
    r"\delta": "\u03b4",
    r"\epsilon": "\u03b5",
    r"\varepsilon": "\u03b5",
    r"\zeta": "\u03b6",
    r"\eta": "\u03b7",
    r"\theta": "\u03b8",
    r"\iota": "\u03b9",
    r"\kappa": "\u03ba",
    r"\lambda": "\u03bb",
    r"\mu": "\u03bc",
    r"\nu": "\u03bd",
    r"\xi": "\u03be",
    r"\pi": "\u03c0",
    r"\rho": "\u03c1",
    r"\sigma": "\u03c3",
    r"\tau": "\u03c4",
    r"\upsilon": "\u03c5",
    r"\phi": "\u03c6",
    r"\varphi": "\u03c6",
    r"\chi": "\u03c7",
    r"\psi": "\u03c8",
    r"\omega": "\u03c9",
    r"\Gamma": "\u0393",
    r"\Delta": "\u0394",
    r"\Theta": "\u0398",
    r"\Lambda": "\u039b",
    r"\Xi": "\u039e",
    r"\Pi": "\u03a0",
    r"\Sigma": "\u03a3",
    r"\Phi": "\u03a6",
    r"\Psi": "\u03a8",
    r"\Omega": "\u03a9",
}

_SYMBOLS = {
    r"\times": "\u00d7",
    r"\cdot": "\u00b7",
    r"\cdots": "\u22ef",
    r"\ldots": "\u2026",
    r"\pm": "\u00b1",
    r"\mp": "\u2213",
    r"\leq": "\u2264",
    r"\geq": "\u2265",
    r"\neq": "\u2260",
    r"\approx": "\u2248",
    r"\equiv": "\u2261",
    r"\sim": "\u223c",
    r"\propto": "\u221d",
    r"\infty": "\u221e",
    r"\partial": "\u2202",
    r"\nabla": "\u2207",
    r"\sum": "\u2211",
    r"\prod": "\u220f",
    r"\int": "\u222b",
    r"\rightarrow": "\u2192",
    r"\leftarrow": "\u2190",
    r"\Rightarrow": "\u21d2",
    r"\Leftarrow": "\u21d0",
    r"\leftrightarrow": "\u2194",
    r"\Leftrightarrow": "\u21d4",
    r"\forall": "\u2200",
    r"\exists": "\u2203",
    r"\in": "\u2208",
    r"\notin": "\u2209",
    r"\subset": "\u2282",
    r"\supset": "\u2283",
    r"\cup": "\u222a",
    r"\cap": "\u2229",
    r"\quad": "  ",
    r"\qquad": "    ",
    r"\,": "\u2009",
    r"\;": "\u2005",
    r"\!": "",
    r"\circ": "\u00b0",
}

_SUPERSCRIPTS = {
    "0": "\u2070",
    "1": "\u00b9",
    "2": "\u00b2",
    "3": "\u00b3",
    "4": "\u2074",
    "5": "\u2075",
    "6": "\u2076",
    "7": "\u2077",
    "8": "\u2078",
    "9": "\u2079",
    "+": "\u207a",
    "-": "\u207b",
    "n": "\u207f",
    "i": "\u2071",
}

_SUBSCRIPTS = {
    "0": "\u2080",
    "1": "\u2081",
    "2": "\u2082",
    "3": "\u2083",
    "4": "\u2084",
    "5": "\u2085",
    "6": "\u2086",
    "7": "\u2087",
    "8": "\u2088",
    "9": "\u2089",
    "+": "\u208a",
    "-": "\u208b",
    "i": "\u1d62",
    "j": "\u2c7c",
    "m": "\u2098",
    "n": "\u2099",
    "r": "\u1d63",
}


def latex_to_unicode(latex_str):
    """Best-effort conversion of LaTeX math to readable Unicode text.

    Not a full LaTeX parser — handles the most common constructs found
    in scientific equations: Greek letters, fractions, sub/superscripts,
    common operators, and function names.
    """
    s = latex_str.strip()

    # Remove display math delimiters
    if s.startswith("$$") and s.endswith("$$"):
        s = s[2:-2].strip()
    elif s.startswith("$") and s.endswith("$"):
        s = s[1:-1].strip()

    # Remove \left \right
    s = s.replace(r"\left", "").replace(r"\right", "")

    # \text{...} → plain text
    s = re.sub(r"\\text\{([^}]*)\}", r"\1", s)
    s = re.sub(r"\\mathrm\{([^}]*)\}", r"\1", s)
    s = re.sub(r"\\mathbf\{([^}]*)\}", r"\1", s)

    # \tag{...} → remove
    s = re.sub(r"\\tag\{[^}]*\}", "", s)

    # Greek letters (sort by length to avoid partial matches)
    for cmd in sorted(_GREEK, key=len, reverse=True):
        s = s.replace(cmd, _GREEK[cmd])

    # Symbols
    for cmd in sorted(_SYMBOLS, key=len, reverse=True):
        s = s.replace(cmd, _SYMBOLS[cmd])

    # Function names: \ln → ln, \exp → exp, etc.
    for fn in (
        "ln",
        "log",
        "exp",
        "sin",
        "cos",
        "tan",
        "sinh",
        "cosh",
        "tanh",
        "arcsin",
        "arccos",
        "arctan",
        "max",
        "min",
        "lim",
        "det",
    ):
        s = s.replace(f"\\{fn}", fn)

    # \sqrt{...} → √(...)
    s = re.sub(r"\\sqrt\{([^}]*)\}", r"√(\1)", s)

    # \frac{a}{b} → (a)/(b)
    # Handle nested braces by iterating
    for _ in range(5):  # max nesting depth
        s = re.sub(r"\\frac\{([^{}]*)\}\{([^{}]*)\}", r"(\1)/(\2)", s)

    # Simple superscripts: ^{...}
    def _sup_repl(m):
        content = m.group(1)
        result = ""
        for ch in content:
            result += _SUPERSCRIPTS.get(ch, "^" + ch)
        return result

    s = re.sub(r"\^\{([^}]*)\}", _sup_repl, s)
    # Single char superscript: ^x
    s = re.sub(
        r"\^([0-9])", lambda m: _SUPERSCRIPTS.get(m.group(1), "^" + m.group(1)), s
    )

    # Simple subscripts: _{...}
    def _sub_repl(m):
        content = m.group(1)
        result = ""
        for ch in content:
            result += _SUBSCRIPTS.get(ch, "_" + ch)
        return result

    s = re.sub(r"_\{([^}]*)\}", _sub_repl, s)
    # Single char subscript: _x
    s = re.sub(
        r"_([0-9a-z])", lambda m: _SUBSCRIPTS.get(m.group(1), "_" + m.group(1)), s
    )

    # Clean up remaining backslashes for unknown commands
    s = re.sub(r"\\([a-zA-Z]+)", r"\1", s)

    # Clean up braces
    s = s.replace("{", "").replace("}", "")

    # Clean up multiple spaces
    s = re.sub(r"  +", " ", s).strip()

    return s


# ---------------------------------------------------------------------------
# Equation extraction from markdown
# ---------------------------------------------------------------------------


def split_math_blocks(text):
    """Split markdown text into alternating (text, math) segments.

    Returns a list of tuples: (content, is_display_math, is_inline_math).
    Display math: $$...$$, Inline math: $...$

    Display equations that span multiple lines are handled.
    """
    segments = []
    pos = 0

    while pos < len(text):
        # Look for display math $$...$$
        dd_start = text.find("$$", pos)
        # Look for inline math $...$
        d_start = text.find("$", pos)

        if dd_start == -1 and d_start == -1:
            # No more math
            segments.append((text[pos:], False, False))
            break

        if dd_start != -1 and (dd_start <= d_start):
            # Display math found first
            if dd_start > pos:
                segments.append((text[pos:dd_start], False, False))
            dd_end = text.find("$$", dd_start + 2)
            if dd_end == -1:
                # Unclosed $$, treat rest as text
                segments.append((text[dd_start:], False, False))
                break
            math_content = text[dd_start + 2 : dd_end].strip()
            segments.append((math_content, True, False))
            pos = dd_end + 2
        elif d_start != -1:
            # Check it's not $$ (already handled above)
            if d_start + 1 < len(text) and text[d_start + 1] == "$":
                # This is $$, skip to find it
                if d_start > pos:
                    segments.append((text[pos:d_start], False, False))
                dd_end = text.find("$$", d_start + 2)
                if dd_end == -1:
                    segments.append((text[d_start:], False, False))
                    break
                math_content = text[d_start + 2 : dd_end].strip()
                segments.append((math_content, True, False))
                pos = dd_end + 2
            else:
                # Inline math
                if d_start > pos:
                    segments.append((text[pos:d_start], False, False))
                d_end = text.find("$", d_start + 1)
                if d_end == -1:
                    segments.append((text[d_start:], False, False))
                    break
                math_content = text[d_start + 1 : d_end]
                # Sanity: inline math shouldn't contain newlines
                if "\n" in math_content:
                    segments.append((text[d_start : d_end + 1], False, False))
                else:
                    segments.append((math_content, False, True))
                pos = d_end + 1
        else:
            segments.append((text[pos:], False, False))
            break

    return segments


# ---------------------------------------------------------------------------
# python-docx insertion helpers (native Word equations with Unicode fallback)
# ---------------------------------------------------------------------------

_OMML_NS = "http://schemas.openxmlformats.org/officeDocument/2006/math"


def _omml_localname(element):
    """Return the namespace-stripped local tag name of an lxml element."""
    tag = getattr(element, "tag", "")
    if isinstance(tag, str):
        return tag.split("}")[-1]
    return ""


def _extract_omath(omml_root):
    """Return the inline ``<m:oMath>`` element from an OMML conversion result.

    Microsoft's ``MML2OMML.XSL`` may return either an ``<m:oMath>`` (inline) or
    an ``<m:oMathPara>`` (display) root. For consistent insertion — and so that
    an equation number can sit on the same line as a centered display equation —
    this always returns the bare inline ``<m:oMath>`` element.

    Parameters
    ----------
    omml_root : lxml.etree._Element or None
        The root element returned by :func:`latex_to_omml`.

    Returns
    -------
    lxml.etree._Element or None
        The inline ``<m:oMath>`` element, or None when not found.
    """
    if omml_root is None:
        return None
    if _omml_localname(omml_root) == "oMath":
        return omml_root
    for el in omml_root.iter():
        if _omml_localname(el) == "oMath":
            return el
    return None


def add_display_equation(
    doc, latex, fontname="Cambria Math", size=11, space_before=6, space_after=6
):
    """Append a centered display equation to a Word document as native OMML.

    Renders the equation as a native, editable Word equation (Office Math /
    OMML) when conversion is available, falling back to a centered Unicode text
    run otherwise. The bare ``<m:oMath>`` element is inserted into a centered
    paragraph so a trailing equation-number run stays on the same line.

    Parameters
    ----------
    doc : docx.document.Document
        The Word document to append the equation paragraph to.
    latex : str
        The LaTeX math source (without surrounding ``$$`` delimiters).
    fontname : str
        Font applied to the Unicode fallback run. Defaults to "Cambria Math".
    size : int
        Point size for the Unicode fallback run. Defaults to 11.
    space_before : int
        Paragraph space-before in points. Defaults to 6.
    space_after : int
        Paragraph space-after in points. Defaults to 6.

    Returns
    -------
    docx.text.paragraph.Paragraph
        The created (centered) paragraph, so callers can append an equation
        number on the same line.
    """
    from docx.enum.text import WD_ALIGN_PARAGRAPH
    from docx.shared import Pt

    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    p.paragraph_format.space_before = Pt(space_before)
    p.paragraph_format.space_after = Pt(space_after)

    omath = _extract_omath(latex_to_omml(latex))
    if omath is not None:
        p._p.append(omath)
        return p

    run = p.add_run(latex_to_unicode(latex))
    run.italic = True
    run.font.name = fontname
    run.font.size = Pt(size)
    return p


def append_inline_math(paragraph, latex, fontname="Cambria Math", size=10.5):
    """Append inline math to an existing paragraph as native Word OMML.

    Inserts a native, editable inline Word equation (Office Math / OMML) when
    conversion is available, otherwise appends an italic Unicode fallback run so
    the equation still reads sensibly.

    Parameters
    ----------
    paragraph : docx.text.paragraph.Paragraph
        The paragraph to append the inline equation to.
    latex : str
        The LaTeX math source (without surrounding ``$`` delimiters).
    fontname : str
        Font applied to the Unicode fallback run. Defaults to "Cambria Math".
    size : float
        Point size for the Unicode fallback run. Defaults to 10.5.

    Returns
    -------
    None
    """
    from docx.shared import Pt

    omath = _extract_omath(latex_to_omml(latex))
    if omath is not None:
        paragraph._p.append(omath)
        return

    run = paragraph.add_run(latex_to_unicode(latex))
    run.italic = True
    run.font.name = fontname
    run.font.size = Pt(size)
