"""
book_render_word — Render a multi-chapter book to Word (.docx).

Scientific book formatting with:
- Native Word equation rendering via OMML (LaTeX -> MathML -> OMML)
- Chapter-numbered display equations (Eq. 5.1, 5.2, ...)
- Inline math rendered natively in Word
- Professional page setup for B5/A4 book format
- Justified paragraphs with proper line spacing
- Scientific figure captions (Figure X.Y: ...)
- Booktabs-style table formatting
- Auto-generated TOC field
- Page numbers
- Part separator pages
- Citation resolution and bibliography
"""

import re
from pathlib import Path

try:
    from docx import Document
    from docx.shared import Inches, Pt, RGBColor, Cm, Emu, Twips
    from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_LINE_SPACING
    from docx.enum.section import WD_ORIENT
    from docx.enum.table import WD_TABLE_ALIGNMENT
    from docx.oxml.ns import qn, nsdecls
    from docx.oxml import parse_xml, OxmlElement

    HAS_DOCX = True
except ImportError:
    HAS_DOCX = False

import book_builder
from citation_utils import (
    parse_bibtex,
    collect_all_cited_keys_from_chapters,
    resolve_citations_numbered_plain,
    build_key_to_num,
    format_bib_entry_plain,
)

try:
    from math_utils import (
        latex_to_omml,
        latex_to_unicode,
        omml_available,
        omml_unavailable_reason,
    )

    HAS_MATH = True
except ImportError:
    HAS_MATH = False


# Equation conversion telemetry — lets the renderer report how many equations
# fell back to plain text so silent degradation is always visible.
_EQ_STATS = {"total": 0, "fallback": 0}


# ---------------------------------------------------------------------------
# Equation counter
# ---------------------------------------------------------------------------


class EquationCounter:
    """Track display equation numbering per chapter."""

    def __init__(self):
        self.chapter = 0
        self.eq_num = 0

    def set_chapter(self, ch_num):
        self.chapter = ch_num
        self.eq_num = 0

    def next(self):
        self.eq_num += 1
        return "({}.{})".format(self.chapter, self.eq_num)


# ---------------------------------------------------------------------------
# Document setup helpers
# ---------------------------------------------------------------------------


def _setup_document_styles(doc, cfg):
    """Configure document-wide styles for a scientific book."""
    settings = cfg.get("settings", {})
    font_size = settings.get("font_size", 11)
    if isinstance(font_size, str):
        font_size = int(font_size.replace("pt", ""))
    line_spacing = float(settings.get("line_spacing", 1.2))

    # Normal style
    style = doc.styles["Normal"]
    style.font.name = "Times New Roman"
    style.font.size = Pt(font_size)
    pf = style.paragraph_format
    pf.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
    pf.space_before = Pt(0)
    pf.space_after = Pt(3)
    pf.line_spacing_rule = WD_LINE_SPACING.MULTIPLE
    pf.line_spacing = line_spacing
    pf.first_line_indent = Cm(0.7)

    # Heading 1 (Chapter titles)
    h1 = doc.styles["Heading 1"]
    h1.font.name = "Times New Roman"
    h1.font.size = Pt(18)
    h1.font.bold = True
    h1.font.color.rgb = RGBColor(0x1A, 0x1A, 0x1A)
    h1pf = h1.paragraph_format
    h1pf.space_before = Pt(36)
    h1pf.space_after = Pt(18)
    h1pf.first_line_indent = Cm(0)
    h1pf.page_break_before = False
    h1pf.keep_with_next = True

    # Heading 2 (Sections)
    h2 = doc.styles["Heading 2"]
    h2.font.name = "Times New Roman"
    h2.font.size = Pt(14)
    h2.font.bold = True
    h2.font.color.rgb = RGBColor(0x2C, 0x2C, 0x2C)
    h2pf = h2.paragraph_format
    h2pf.space_before = Pt(18)
    h2pf.space_after = Pt(9)
    h2pf.first_line_indent = Cm(0)
    h2pf.keep_with_next = True

    # Heading 3 (Subsections)
    h3 = doc.styles["Heading 3"]
    h3.font.name = "Times New Roman"
    h3.font.size = Pt(12)
    h3.font.bold = True
    h3.font.color.rgb = RGBColor(0x33, 0x33, 0x33)
    h3pf = h3.paragraph_format
    h3pf.space_before = Pt(12)
    h3pf.space_after = Pt(6)
    h3pf.first_line_indent = Cm(0)
    h3pf.keep_with_next = True

    # Heading 4
    h4 = doc.styles["Heading 4"]
    h4.font.name = "Times New Roman"
    h4.font.size = Pt(11)
    h4.font.bold = True
    h4.font.italic = True
    h4pf = h4.paragraph_format
    h4pf.space_before = Pt(9)
    h4pf.space_after = Pt(4)
    h4pf.first_line_indent = Cm(0)
    h4pf.keep_with_next = True

    return font_size, line_spacing


def _setup_page(doc, cfg):
    """Configure page layout for the book."""
    settings = cfg.get("settings", {})
    page_size = settings.get("page_size", "a4")

    section = doc.sections[0]
    if page_size == "b5":
        section.page_width = Cm(17.6)
        section.page_height = Cm(25.0)
        section.top_margin = Cm(2.0)
        section.bottom_margin = Cm(2.0)
        section.left_margin = Cm(2.2)
        section.right_margin = Cm(2.0)
    else:
        section.page_width = Cm(21.0)
        section.page_height = Cm(29.7)
        section.top_margin = Cm(2.5)
        section.bottom_margin = Cm(2.5)
        section.left_margin = Cm(2.5)
        section.right_margin = Cm(2.5)

    section.header_distance = Cm(1.0)
    section.footer_distance = Cm(1.0)


def _add_page_number_footer(doc):
    """Add centered page number to footer."""
    section = doc.sections[-1]
    footer = section.footer
    footer.is_linked_to_previous = False
    para = footer.paragraphs[0]
    para.alignment = WD_ALIGN_PARAGRAPH.CENTER

    run = para.add_run()
    fld_begin = OxmlElement("w:fldChar")
    fld_begin.set(qn("w:fldCharType"), "begin")
    run._element.append(fld_begin)

    run2 = para.add_run()
    instr = OxmlElement("w:instrText")
    instr.set(qn("xml:space"), "preserve")
    instr.text = " PAGE "
    run2._element.append(instr)

    run3 = para.add_run()
    fld_end = OxmlElement("w:fldChar")
    fld_end.set(qn("w:fldCharType"), "end")
    run3._element.append(fld_end)

    run.font.name = "Times New Roman"
    run.font.size = Pt(9)


# ---------------------------------------------------------------------------
# TOC, page breaks
# ---------------------------------------------------------------------------


def _add_toc_field(doc):
    """Insert a TOC field code that auto-updates when opened in Word."""
    para = doc.add_paragraph()
    para.paragraph_format.first_line_indent = Cm(0)

    run = para.add_run()
    fld_char_begin = parse_xml(
        r'<w:fldChar {} w:fldCharType="begin"/>'.format(
            'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
        )
    )
    run._element.append(fld_char_begin)

    run2 = para.add_run()
    instr = parse_xml(
        r'<w:instrText {} xml:space="preserve"> TOC \o "1-3" \h \z \u </w:instrText>'.format(
            'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
        )
    )
    run2._element.append(instr)

    run3 = para.add_run()
    fld_char_end = parse_xml(
        r'<w:fldChar {} w:fldCharType="end"/>'.format(
            'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
        )
    )
    run3._element.append(fld_char_end)

    p = doc.add_paragraph()
    p.paragraph_format.first_line_indent = Cm(0)
    r = p.add_run("[Right-click and Update Field to populate Table of Contents]")
    r.italic = True
    r.font.size = Pt(9)
    r.font.color.rgb = RGBColor(0x88, 0x88, 0x88)

    return para


def _add_page_break(doc):
    """Add a simple page break."""
    doc.add_page_break()


def _strip_html_comments(text):
    """Remove HTML comments from text."""
    return re.sub(r"<!--.*?-->", "", text, flags=re.DOTALL)


# ---------------------------------------------------------------------------
# OMML equation insertion
# ---------------------------------------------------------------------------


def _insert_display_equation(doc, latex_str, eq_label=None):
    """Insert a display equation as a centered OMML math paragraph.

    Falls back to formatted Cambria Math text if OMML is unavailable.
    """
    para = doc.add_paragraph()
    para.alignment = WD_ALIGN_PARAGRAPH.CENTER
    para.paragraph_format.space_before = Pt(6)
    para.paragraph_format.space_after = Pt(6)
    para.paragraph_format.first_line_indent = Cm(0)

    # Try native OMML equation
    if HAS_MATH:
        _EQ_STATS["total"] += 1
        omml_el = latex_to_omml(latex_str)
        if omml_el is not None:
            para._element.append(omml_el)
            if eq_label:
                _add_equation_number(para, eq_label)
            return para
        _EQ_STATS["fallback"] += 1

    # Fallback: Cambria Math formatted text
    clean = latex_str.strip()
    if HAS_MATH:
        clean = latex_to_unicode(clean)

    run = para.add_run(clean)
    run.font.name = "Cambria Math"
    run.font.size = Pt(11)
    run.italic = True

    if eq_label:
        _add_equation_number(para, eq_label)

    return para


def _add_equation_number(para, label):
    """Add right-aligned equation number to a display equation paragraph."""
    run = para.add_run("\t" + label)
    run.font.name = "Times New Roman"
    run.font.size = Pt(10)
    run.italic = False

    pPr = para._element.get_or_add_pPr()
    tabs = OxmlElement("w:tabs")
    tab_center = OxmlElement("w:tab")
    tab_center.set(qn("w:val"), "center")
    tab_center.set(qn("w:pos"), "4536")
    tabs.append(tab_center)
    tab_right = OxmlElement("w:tab")
    tab_right.set(qn("w:val"), "right")
    tab_right.set(qn("w:pos"), "9072")
    tabs.append(tab_right)
    pPr.append(tabs)


def _insert_inline_math(paragraph, latex_str):
    """Insert inline math into an existing paragraph."""
    if HAS_MATH:
        _EQ_STATS["total"] += 1
        omml_el = latex_to_omml(latex_str)
        if omml_el is not None:
            paragraph._element.append(omml_el)
            return
        _EQ_STATS["fallback"] += 1

    clean = latex_str.strip()
    if HAS_MATH:
        clean = latex_to_unicode(clean)
    run = paragraph.add_run(clean)
    run.font.name = "Cambria Math"
    run.italic = True


# ---------------------------------------------------------------------------
# Figure and table formatting
# ---------------------------------------------------------------------------


def _insert_figure(doc, img_path, caption, chapter_num=None, fig_counter=None):
    """Insert a figure with scientific-style caption.

    Wide graphics (aspect ratio of 1.5 or more, such as infographics with
    small text) use the full text width so that they stay readable.
    """
    try:
        width = Inches(4.5)
        try:
            from docx.image.image import Image as _DocxImage

            image = _DocxImage.from_file(str(img_path))
            if image.px_height and image.px_width / image.px_height >= 1.5:
                width = Inches(6.0)
        except Exception:
            pass
        doc.add_picture(str(img_path), width=width)
        last_p = doc.paragraphs[-1]
        last_p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        last_p.paragraph_format.first_line_indent = Cm(0)
        last_p.paragraph_format.space_before = Pt(12)
    except Exception:
        p = doc.add_paragraph()
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p.paragraph_format.first_line_indent = Cm(0)
        run = p.add_run("[Figure: {}]".format(img_path.name))
        run.italic = True

    if caption:
        cap_para = doc.add_paragraph()
        cap_para.alignment = WD_ALIGN_PARAGRAPH.CENTER
        cap_para.paragraph_format.space_before = Pt(3)
        cap_para.paragraph_format.space_after = Pt(12)
        cap_para.paragraph_format.first_line_indent = Cm(0)

        if not re.match(r"^Figure\s+\d", caption):
            if fig_counter and chapter_num:
                fig_num = fig_counter[0]
                fig_counter[0] += 1
                run_label = cap_para.add_run(
                    "Figure {}.{}: ".format(chapter_num, fig_num)
                )
                run_label.bold = True
                run_label.font.size = Pt(9)
                run_label.font.name = "Times New Roman"

        run_text = cap_para.add_run(caption)
        run_text.italic = True
        run_text.font.size = Pt(9)
        run_text.font.name = "Times New Roman"


def _render_table_to_doc(doc, table_lines):
    """Render a markdown pipe table with professional scientific formatting.

    Features: header row shading, cell padding, booktabs-style borders,
    auto-fit width, and alternating row shading for readability.
    """
    if len(table_lines) < 2:
        return

    header_cells = [c.strip() for c in table_lines[0].split("|")[1:-1]]
    n_cols = len(header_cells)

    data_rows = []
    for row_line in table_lines[2:]:
        cells = [c.strip() for c in row_line.split("|")[1:-1]]
        if len(cells) == n_cols:
            data_rows.append(cells)

    if not data_rows:
        return

    table = doc.add_table(rows=1 + len(data_rows), cols=n_cols)
    table.alignment = WD_TABLE_ALIGNMENT.CENTER

    # Set table to use full available width
    tbl_el = table._tbl
    tblPr = tbl_el.tblPr if tbl_el.tblPr is not None else OxmlElement("w:tblPr")
    tblW = OxmlElement("w:tblW")
    tblW.set(qn("w:w"), "5000")
    tblW.set(qn("w:type"), "pct")
    tblPr.append(tblW)

    # Header row
    for j, cell_text in enumerate(header_cells):
        cell = table.rows[0].cells[j]
        _apply_cell_padding(cell)
        para = cell.paragraphs[0]
        para.alignment = WD_ALIGN_PARAGRAPH.CENTER
        para.paragraph_format.space_before = Pt(3)
        para.paragraph_format.space_after = Pt(3)
        para.paragraph_format.first_line_indent = Cm(0)
        _add_rich_text_with_math(para, cell_text)
        for run in para.runs:
            run.bold = True
            run.font.size = Pt(9)
            run.font.name = "Times New Roman"
            run.font.color.rgb = RGBColor(0x1A, 0x1A, 0x1A)

    # Data rows
    for i, row_data in enumerate(data_rows):
        for j, cell_text in enumerate(row_data):
            cell = table.rows[i + 1].cells[j]
            _apply_cell_padding(cell)
            para = cell.paragraphs[0]
            # Right-align numeric-looking cells, left-align text
            is_numeric = bool(
                re.match(r"^[\-+]?[\d.,]+[%]?$", cell_text.replace(" ", ""))
            )
            para.alignment = (
                WD_ALIGN_PARAGRAPH.RIGHT if is_numeric else WD_ALIGN_PARAGRAPH.LEFT
            )
            para.paragraph_format.space_before = Pt(2)
            para.paragraph_format.space_after = Pt(2)
            para.paragraph_format.first_line_indent = Cm(0)
            _add_rich_text_with_math(para, cell_text)
            for run in para.runs:
                run.font.size = Pt(9)
                run.font.name = "Times New Roman"

    _apply_booktabs_style(table)


def _apply_cell_padding(cell):
    """Set uniform cell padding for a table cell."""
    tc = cell._element
    tcPr = tc.get_or_add_tcPr()
    mar = OxmlElement("w:tcMar")
    for side, val in (("top", "40"), ("bottom", "40"), ("start", "80"), ("end", "80")):
        el = OxmlElement("w:{0}".format(side))
        el.set(qn("w:w"), val)
        el.set(qn("w:type"), "dxa")
        mar.append(el)
    tcPr.append(mar)


def _apply_booktabs_style(table):
    """Apply booktabs-style borders with header shading.

    - Heavy rule at top and bottom of table
    - Medium rule below header row
    - Light gray header background (#E8EDF2)
    - Subtle alternating row shading for readability
    - No vertical borders (clean scientific style)
    """
    thick = "12"
    medium = "8"
    n_rows = len(table.rows)

    for i, row in enumerate(table.rows):
        for j, cell in enumerate(row.cells):
            tc = cell._element
            tcPr = tc.get_or_add_tcPr()

            # --- Borders ---
            tcBorders = OxmlElement("w:tcBorders")

            if i == 0:
                # Header row: thick top, medium bottom
                _set_border(tcBorders, "top", thick)
                _set_border(tcBorders, "bottom", medium)
            elif i == n_rows - 1:
                # Last row: thick bottom
                _set_border(tcBorders, "top", "0", val="none")
                _set_border(tcBorders, "bottom", thick)
            else:
                # Interior rows: no horizontal rules
                _set_border(tcBorders, "top", "0", val="none")
                _set_border(tcBorders, "bottom", "0", val="none")

            _set_border(tcBorders, "left", "0", val="none")
            _set_border(tcBorders, "right", "0", val="none")
            tcPr.append(tcBorders)

            # --- Shading ---
            shd = OxmlElement("w:shd")
            shd.set(qn("w:val"), "clear")
            shd.set(qn("w:color"), "auto")
            if i == 0:
                # Header row: blue-gray background
                shd.set(qn("w:fill"), "E8EDF2")
            elif i % 2 == 0:
                # Even data rows: very light gray
                shd.set(qn("w:fill"), "F9F9F9")
            else:
                # Odd data rows: white
                shd.set(qn("w:fill"), "FFFFFF")
            tcPr.append(shd)


def _set_border(borders_element, side, size, val="single"):
    """Set a table cell border."""
    el = OxmlElement("w:{0}".format(side))
    el.set(qn("w:val"), val)
    el.set(qn("w:sz"), size)
    el.set(qn("w:space"), "0")
    el.set(qn("w:color"), "000000")
    borders_element.append(el)


# ---------------------------------------------------------------------------
# Numbered list numbering helper
# ---------------------------------------------------------------------------


def _create_fresh_numbered_list(doc):
    """Create a new abstract numbering definition so each ordered list restarts at 1.

    Returns the numId (as string) that can be applied to paragraph XML.
    The built-in 'List Number' style shares a single numbering instance,
    which causes Word to continue numbering across separate lists.
    """
    numbering_part = doc.part.numbering_part
    numbering_el = numbering_part._element

    # Find highest existing abstractNumId
    max_abstract = -1
    for an in numbering_el.findall(qn("w:abstractNum")):
        aid = int(an.get(qn("w:abstractNumId")))
        if aid > max_abstract:
            max_abstract = aid
    new_abstract_id = max_abstract + 1

    # Find highest existing numId
    max_num = 0
    for n in numbering_el.findall(qn("w:num")):
        nid = int(n.get(qn("w:numId")))
        if nid > max_num:
            max_num = nid
    new_num_id = max_num + 1

    # Create abstract numbering: simple decimal, start at 1
    abstract_num = OxmlElement("w:abstractNum")
    abstract_num.set(qn("w:abstractNumId"), str(new_abstract_id))
    lvl = OxmlElement("w:lvl")
    lvl.set(qn("w:ilvl"), "0")
    start = OxmlElement("w:start")
    start.set(qn("w:val"), "1")
    lvl.append(start)
    num_fmt = OxmlElement("w:numFmt")
    num_fmt.set(qn("w:val"), "decimal")
    lvl.append(num_fmt)
    lvl_text = OxmlElement("w:lvlText")
    lvl_text.set(qn("w:val"), "%1.")
    lvl.append(lvl_text)
    lvl_jc = OxmlElement("w:lvlJc")
    lvl_jc.set(qn("w:val"), "left")
    lvl.append(lvl_jc)
    # Indentation: hanging indent for number
    pPr = OxmlElement("w:pPr")
    ind = OxmlElement("w:ind")
    ind.set(qn("w:left"), "720")
    ind.set(qn("w:hanging"), "360")
    pPr.append(ind)
    lvl.append(pPr)
    # Font for numbers
    rPr = OxmlElement("w:rPr")
    rFonts = OxmlElement("w:rFonts")
    rFonts.set(qn("w:ascii"), "Times New Roman")
    rFonts.set(qn("w:hAnsi"), "Times New Roman")
    rPr.append(rFonts)
    lvl.append(rPr)
    abstract_num.append(lvl)

    # Insert before <w:num> elements
    first_num = numbering_el.find(qn("w:num"))
    if first_num is not None:
        first_num.addprevious(abstract_num)
    else:
        numbering_el.append(abstract_num)

    # Create num element referencing the abstract
    num_el = OxmlElement("w:num")
    num_el.set(qn("w:numId"), str(new_num_id))
    abstract_ref = OxmlElement("w:abstractNumId")
    abstract_ref.set(qn("w:val"), str(new_abstract_id))
    num_el.append(abstract_ref)
    numbering_el.append(num_el)

    return str(new_num_id)


def _apply_numbered_list_to_para(paragraph, num_id):
    """Apply a specific numbering definition to a paragraph."""
    pPr = paragraph._element.get_or_add_pPr()
    numPr = OxmlElement("w:numPr")
    ilvl = OxmlElement("w:ilvl")
    ilvl.set(qn("w:val"), "0")
    numPr.append(ilvl)
    numId_el = OxmlElement("w:numId")
    numId_el.set(qn("w:val"), num_id)
    numPr.append(numId_el)
    pPr.append(numPr)


# ---------------------------------------------------------------------------
# Markdown -> Word conversion (with equation support)
# ---------------------------------------------------------------------------


def _render_md_to_doc(
    doc, md_text, chapter_num=None, figures_dir=None, eq_counter=None, fig_counter=None
):
    """Parse markdown and render to Word with scientific formatting.

    Handles: headings, paragraphs, bold/italic/code, code blocks,
    images, lists, tables, display equations ($$...$$), inline math ($...$),
    and blockquotes.
    """
    lines = md_text.split("\n")
    i = 0
    in_code_block = False
    code_lines = []
    code_lang = ""

    while i < len(lines):
        line = lines[i]

        # Code blocks
        if line.strip().startswith("```"):
            if in_code_block:
                code_text = "\n".join(code_lines)
                _add_code_block(doc, code_text, code_lang)
                code_lines = []
                in_code_block = False
                code_lang = ""
            else:
                in_code_block = True
                code_lang = line.strip()[3:].strip()
                code_lines = []
            i += 1
            continue

        if in_code_block:
            code_lines.append(line)
            i += 1
            continue

        stripped = line.strip()

        # Empty line
        if not stripped:
            i += 1
            continue

        # Display math: $$ on its own line or $$...$$
        if stripped.startswith("$$"):
            if stripped == "$$":
                eq_lines = []
                i += 1
                while i < len(lines):
                    if lines[i].strip() == "$$":
                        break
                    eq_lines.append(lines[i])
                    i += 1
                i += 1
                latex = "\n".join(eq_lines).strip()
            elif stripped.endswith("$$") and len(stripped) > 4:
                latex = stripped[2:-2].strip()
                i += 1
            else:
                eq_lines = [stripped[2:]]
                i += 1
                while i < len(lines):
                    if lines[i].strip().endswith("$$"):
                        eq_lines.append(lines[i].strip()[:-2])
                        break
                    eq_lines.append(lines[i])
                    i += 1
                i += 1
                latex = "\n".join(eq_lines).strip()

            eq_label = eq_counter.next() if eq_counter else None
            _insert_display_equation(doc, latex, eq_label)
            continue

        # Headings
        heading_match = re.match(r"^(#{1,4})\s+(.+)", line)
        if heading_match:
            level = len(heading_match.group(1))
            text = heading_match.group(2).strip()
            doc.add_heading(text, level=level)
            i += 1
            continue

        # Blockquote
        if stripped.startswith("> "):
            bq_lines = []
            while i < len(lines) and lines[i].strip().startswith("> "):
                bq_lines.append(lines[i].strip()[2:])
                i += 1
            bq_text = " ".join(bq_lines)
            p = doc.add_paragraph()
            p.paragraph_format.left_indent = Cm(1.0)
            p.paragraph_format.first_line_indent = Cm(0)
            p.paragraph_format.space_before = Pt(6)
            p.paragraph_format.space_after = Pt(6)
            _add_rich_text_with_math(p, bq_text)
            for run in p.runs:
                run.font.color.rgb = RGBColor(0x55, 0x55, 0x55)
            continue

        # Images
        img_match = re.match(r"!\[([^\]]*)\]\(([^)]+)\)", stripped)
        if img_match:
            caption = img_match.group(1)
            img_path_str = img_match.group(2)
            if figures_dir:
                full_path = Path(figures_dir) / Path(img_path_str).name
                if full_path.exists():
                    _insert_figure(doc, full_path, caption, chapter_num, fig_counter)
                else:
                    p = doc.add_paragraph()
                    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
                    p.paragraph_format.first_line_indent = Cm(0)
                    run = p.add_run("[Figure: {}]".format(img_path_str))
                    run.italic = True
            else:
                p = doc.add_paragraph()
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
                p.paragraph_format.first_line_indent = Cm(0)
                run = p.add_run("[Figure: {}]".format(img_path_str))
                run.italic = True
            i += 1
            continue

        # Italic caption lines: *Figure X.Y: ...*
        if stripped.startswith("*") and stripped.endswith("*") and len(stripped) > 2:
            inner = stripped[1:-1]
            p = doc.add_paragraph()
            p.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p.paragraph_format.first_line_indent = Cm(0)
            p.paragraph_format.space_after = Pt(12)
            run = p.add_run(inner)
            run.italic = True
            run.font.size = Pt(9)
            run.font.name = "Times New Roman"
            i += 1
            continue

        # Bullet list
        if stripped.startswith("- ") or stripped.startswith("* "):
            text = stripped[2:]
            p = doc.add_paragraph(style="List Bullet")
            p.paragraph_format.first_line_indent = Cm(0)
            _clear_and_add_rich(p, text)
            i += 1
            continue

        # Numbered list — collect all consecutive items and apply fresh numbering
        num_match = re.match(r"^(\d+)\.\s+(.+)", stripped)
        if num_match:
            num_id = _create_fresh_numbered_list(doc)
            while i < len(lines):
                s = lines[i].strip()
                nm = re.match(r"^(\d+)\.\s+(.+)", s)
                if not nm:
                    break
                text = nm.group(2)
                p = doc.add_paragraph()
                p.paragraph_format.first_line_indent = Cm(0)
                p.paragraph_format.left_indent = Cm(1.27)
                p.paragraph_format.space_before = Pt(1)
                p.paragraph_format.space_after = Pt(1)
                _apply_numbered_list_to_para(p, num_id)
                _clear_and_add_rich(p, text)
                i += 1
            continue

        # Table
        if "|" in stripped and stripped.startswith("|"):
            table_lines = []
            while (
                i < len(lines)
                and "|" in lines[i].strip()
                and lines[i].strip().startswith("|")
            ):
                table_lines.append(lines[i].strip())
                i += 1
            _render_table_to_doc(doc, table_lines)
            continue

        # Regular paragraph
        para_lines = [stripped]
        i += 1
        while i < len(lines):
            next_line = lines[i].strip()
            if (
                not next_line
                or next_line.startswith("#")
                or next_line.startswith("```")
                or re.match(r"^!\[", next_line)
                or next_line.startswith("- ")
                or next_line.startswith("* ")
                or re.match(r"^\d+\.\s", next_line)
                or next_line.startswith("$$")
                or next_line.startswith("> ")
                or ("|" in next_line and next_line.startswith("|"))
            ):
                break
            para_lines.append(next_line)
            i += 1

        para_text = " ".join(para_lines)
        p = doc.add_paragraph()
        _add_rich_text_with_math(p, para_text)

    return doc


def _clear_and_add_rich(paragraph, text):
    """Clear existing runs and add rich text to a paragraph."""
    for run in paragraph.runs:
        run.text = ""
    _add_rich_text_with_math(paragraph, text)


def _add_code_block(doc, code_text, language=""):
    """Add a formatted code block as a bordered box with proper line breaks.

    Uses a single-cell table to create a visible code box with background
    shading, thin borders, and monospace font.  Each source line is rendered
    as a separate run with an explicit line break so Word preserves the
    original formatting.
    """
    # Spacer paragraph before the code box
    spacer = doc.add_paragraph()
    spacer.paragraph_format.space_before = Pt(2)
    spacer.paragraph_format.space_after = Pt(0)
    spacer.paragraph_format.first_line_indent = Cm(0)
    spacer.paragraph_format.line_spacing = Pt(2)

    # Single-cell table acts as the "code box"
    tbl = doc.add_table(rows=1, cols=1)
    tbl.alignment = WD_TABLE_ALIGNMENT.CENTER

    # Set table width to use most of the page width
    tbl_el = tbl._tbl
    tblPr = tbl_el.tblPr if tbl_el.tblPr is not None else OxmlElement("w:tblPr")
    tblW = OxmlElement("w:tblW")
    tblW.set(qn("w:w"), "5000")
    tblW.set(qn("w:type"), "pct")  # 100% of available width
    tblPr.append(tblW)

    # Table indent to create visual margin from page edge
    tblInd = OxmlElement("w:tblInd")
    tblInd.set(qn("w:w"), "284")  # ~0.5 cm indent
    tblInd.set(qn("w:type"), "dxa")
    tblPr.append(tblInd)

    cell = tbl.rows[0].cells[0]
    tc = cell._element
    tcPr = tc.get_or_add_tcPr()

    # Cell background shading
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), "F0F0F0")
    tcPr.append(shd)

    # Cell padding (top, bottom, left, right)
    mar = OxmlElement("w:tcMar")
    for side, val in (
        ("top", "100"),
        ("bottom", "100"),
        ("start", "180"),
        ("end", "180"),
    ):
        el = OxmlElement("w:{0}".format(side))
        el.set(qn("w:w"), val)
        el.set(qn("w:type"), "dxa")
        mar.append(el)
    tcPr.append(mar)

    # Cell borders — visible gray
    tcBorders = OxmlElement("w:tcBorders")
    for side in ("top", "bottom", "start", "end"):
        b = OxmlElement("w:{0}".format(side))
        b.set(qn("w:val"), "single")
        b.set(qn("w:sz"), "6")
        b.set(qn("w:space"), "0")
        b.set(qn("w:color"), "B0B0B0")
        tcBorders.append(b)
    tcPr.append(tcBorders)

    # Write code lines into the cell paragraph
    para = cell.paragraphs[0]
    para.alignment = WD_ALIGN_PARAGRAPH.LEFT
    para.paragraph_format.line_spacing = 1.0
    para.paragraph_format.space_before = Pt(2)
    para.paragraph_format.space_after = Pt(2)
    para.paragraph_format.first_line_indent = Cm(0)

    code_lines = code_text.split("\n")
    for idx, code_line in enumerate(code_lines):
        run = para.add_run(code_line)
        run.font.name = "Consolas"
        run.font.size = Pt(8.5)
        run.font.color.rgb = RGBColor(0x1A, 0x1A, 0x1A)
        if idx < len(code_lines) - 1:
            run.add_break()

    # Spacer paragraph after the code box
    spacer2 = doc.add_paragraph()
    spacer2.paragraph_format.space_before = Pt(0)
    spacer2.paragraph_format.space_after = Pt(2)
    spacer2.paragraph_format.first_line_indent = Cm(0)
    spacer2.paragraph_format.line_spacing = Pt(2)


def _add_rich_text_with_math(paragraph, text):
    """Add text with inline formatting and inline math to a paragraph.

    Handles: **bold**, *italic*, `code`, and $inline math$.
    """
    parts = _split_inline_math(text)
    for content, is_math in parts:
        if is_math:
            _insert_inline_math(paragraph, content)
        else:
            _add_rich_text(paragraph, content)


def _split_inline_math(text):
    """Split text into (content, is_math) pairs for inline $...$ math."""
    result = []
    pos = 0

    while pos < len(text):
        idx = text.find("$", pos)
        if idx == -1:
            result.append((text[pos:], False))
            break

        # Skip $$ (display math)
        if idx + 1 < len(text) and text[idx + 1] == "$":
            result.append((text[pos : idx + 2], False))
            pos = idx + 2
            continue

        # Skip escaped \$
        if idx > 0 and text[idx - 1] == "\\":
            result.append((text[pos : idx + 1], False))
            pos = idx + 1
            continue

        if idx > pos:
            result.append((text[pos:idx], False))

        close = text.find("$", idx + 1)
        if close == -1:
            result.append((text[idx:], False))
            break

        math_content = text[idx + 1 : close]
        if len(math_content) < 200 and "\n" not in math_content:
            result.append((math_content, True))
        else:
            result.append((text[idx : close + 1], False))
        pos = close + 1

    return result


def _add_rich_text(paragraph, text):
    """Add text with bold, italic, and code formatting."""
    if not text:
        return
    parts = re.split(r"(\*\*[^*]+\*\*|\*[^*]+\*|`[^`]+`)", text)
    for part in parts:
        if not part:
            continue
        if part.startswith("**") and part.endswith("**"):
            run = paragraph.add_run(part[2:-2])
            run.bold = True
            run.font.name = "Times New Roman"
        elif part.startswith("*") and part.endswith("*"):
            run = paragraph.add_run(part[1:-1])
            run.italic = True
            run.font.name = "Times New Roman"
        elif part.startswith("`") and part.endswith("`"):
            run = paragraph.add_run(part[1:-1])
            run.font.name = "Consolas"
            run.font.size = Pt(9)
        else:
            run = paragraph.add_run(part)
            run.font.name = "Times New Roman"


# ---------------------------------------------------------------------------
# Public API
# ---------------------------------------------------------------------------


def render_book_word(book_dir, chapter_filter=None):
    """Render the book to a Word document with scientific formatting.

    Parameters
    ----------
    book_dir : str or Path
        Path to the book project directory.
    chapter_filter : str or None
        If given, render only the chapter whose ``dir`` matches.

    Returns
    -------
    Path or None
        Path to the generated .docx file, or None on failure.
    """
    if not HAS_DOCX:
        print(
            "[book_render_word] Error: python-docx not installed. "
            "Run: pip install python-docx"
        )
        return None

    # Reset equation telemetry for this render and warn loudly if native
    # equation rendering is unavailable (equations would degrade to plain text).
    _EQ_STATS["total"] = 0
    _EQ_STATS["fallback"] = 0
    if HAS_MATH and not omml_available():
        print("=" * 70)
        print("[book_render_word] WARNING: native equation rendering " "unavailable.")
        print("  Reason: {}".format(omml_unavailable_reason()))
        print(
            "  Equations will fall back to plain Cambria Math text and may "
            "look poor."
        )
        print("=" * 70)

    book_dir = Path(book_dir)
    cfg = book_builder.load_book_config(book_dir)

    doc = Document()

    _setup_document_styles(doc, cfg)
    _setup_page(doc, cfg)

    eq_counter = EquationCounter()

    # Load bibliography and build citation numbering
    bib_path = book_dir / "refs.bib"
    bib_entries = parse_bibtex(bib_path)
    all_cited_keys = collect_all_cited_keys_from_chapters(book_dir, cfg)
    key_to_num = build_key_to_num(all_cited_keys)

    # Title page — professional layout from config
    if not chapter_filter:
        # Top spacing
        p_spacer = doc.add_paragraph()
        p_spacer.paragraph_format.space_before = Pt(100)
        p_spacer.paragraph_format.space_after = Pt(0)
        p_spacer.paragraph_format.first_line_indent = Cm(0)

        # Decorative top rule (double line effect)
        p_rule_top = doc.add_paragraph()
        p_rule_top.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p_rule_top.paragraph_format.first_line_indent = Cm(0)
        p_rule_top.paragraph_format.space_after = Pt(6)
        rule_run = p_rule_top.add_run("\u2500" * 40)
        rule_run.font.size = Pt(10)
        rule_run.font.color.rgb = RGBColor(0x0D, 0x3B, 0x66)

        # Thin secondary rule
        p_rule_top2 = doc.add_paragraph()
        p_rule_top2.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p_rule_top2.paragraph_format.first_line_indent = Cm(0)
        p_rule_top2.paragraph_format.space_after = Pt(18)
        rule_run2 = p_rule_top2.add_run("\u2500" * 40)
        rule_run2.font.size = Pt(4)
        rule_run2.font.color.rgb = RGBColor(0x1A, 0x52, 0x76)

        # Molecular association emblem (Unicode: molecule-like symbol cluster)
        cover = cfg.get("cover", {})
        emblem_type = (
            cover.get("emblem", "network") if isinstance(cover, dict) else "network"
        )
        if emblem_type == "molecular":
            p_emblem = doc.add_paragraph()
            p_emblem.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p_emblem.paragraph_format.first_line_indent = Cm(0)
            p_emblem.paragraph_format.space_after = Pt(6)
            # Molecular association motif using chemistry symbols
            emblem_run = p_emblem.add_run(
                "\u25cb\u2013\u2013\u2013\u25cf\u00b7\u00b7\u00b7"
                "\u25cb\u2013\u2013\u2013\u25cf"
            )
            emblem_run.font.size = Pt(16)
            emblem_run.font.color.rgb = RGBColor(0x0D, 0x3B, 0x66)

            # Descriptive tagline
            p_tag = doc.add_paragraph()
            p_tag.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p_tag.paragraph_format.first_line_indent = Cm(0)
            p_tag.paragraph_format.space_after = Pt(18)
            tag_run = p_tag.add_run("A Molecular Thermodynamics Treatise")
            tag_run.font.size = Pt(9)
            tag_run.font.name = "Times New Roman"
            tag_run.italic = True
            tag_run.font.color.rgb = RGBColor(0x1A, 0x52, 0x76)

        # Title
        p_title = doc.add_paragraph()
        p_title.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p_title.paragraph_format.first_line_indent = Cm(0)
        p_title.paragraph_format.space_after = Pt(12)
        run_title = p_title.add_run(cfg.get("title", "Untitled"))
        run_title.bold = True
        run_title.font.size = Pt(26)
        run_title.font.name = "Times New Roman"
        run_title.font.color.rgb = RGBColor(0x0D, 0x3B, 0x66)

        # Subtitle
        subtitle = cfg.get("subtitle", "")
        if subtitle:
            p_sub = doc.add_paragraph()
            p_sub.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p_sub.paragraph_format.first_line_indent = Cm(0)
            p_sub.paragraph_format.space_after = Pt(36)
            run_sub = p_sub.add_run(subtitle)
            run_sub.font.size = Pt(14)
            run_sub.font.name = "Times New Roman"
            run_sub.italic = True
            run_sub.font.color.rgb = RGBColor(0x55, 0x55, 0x55)

        # Decorative middle rule
        p_rule_mid = doc.add_paragraph()
        p_rule_mid.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p_rule_mid.paragraph_format.first_line_indent = Cm(0)
        p_rule_mid.paragraph_format.space_after = Pt(36)
        mid_run = p_rule_mid.add_run("\u2500" * 20)
        mid_run.font.size = Pt(8)
        mid_run.font.color.rgb = RGBColor(0x1A, 0x52, 0x76)

        # Authors
        authors = cfg.get("authors", [])
        for a in authors:
            p_auth = doc.add_paragraph()
            p_auth.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p_auth.paragraph_format.first_line_indent = Cm(0)
            p_auth.paragraph_format.space_after = Pt(4)
            run_name = p_auth.add_run(a.get("name", ""))
            run_name.font.size = Pt(16)
            run_name.font.name = "Times New Roman"
            run_name.font.color.rgb = RGBColor(0x22, 0x22, 0x22)

            aff = a.get("affiliation", "")
            if aff:
                p_aff = doc.add_paragraph()
                p_aff.alignment = WD_ALIGN_PARAGRAPH.CENTER
                p_aff.paragraph_format.first_line_indent = Cm(0)
                p_aff.paragraph_format.space_after = Pt(24)
                run_aff = p_aff.add_run(aff)
                run_aff.font.size = Pt(11)
                run_aff.font.name = "Times New Roman"
                run_aff.italic = True
                run_aff.font.color.rgb = RGBColor(0x66, 0x66, 0x66)

        # Edition and year
        edition = cfg.get("edition", "")
        year = cfg.get("year", "")
        if edition or year:
            p_ed = doc.add_paragraph()
            p_ed.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p_ed.paragraph_format.first_line_indent = Cm(0)
            p_ed.paragraph_format.space_after = Pt(6)
            ed_text = ""
            if edition:
                ed_text += f"{edition} Edition"
            if year:
                if ed_text:
                    ed_text += "  \u00b7  "
                ed_text += str(year)
            run_ed = p_ed.add_run(ed_text)
            run_ed.font.size = Pt(10)
            run_ed.font.name = "Times New Roman"
            run_ed.font.color.rgb = RGBColor(0x88, 0x88, 0x88)

        # Publisher
        publisher = cfg.get("publisher", "")
        if publisher:
            p_pub = doc.add_paragraph()
            p_pub.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p_pub.paragraph_format.first_line_indent = Cm(0)
            p_pub.paragraph_format.space_before = Pt(24)
            pub_display = publisher.title() if publisher.islower() else publisher
            run_pub = p_pub.add_run(pub_display.upper())
            run_pub.font.size = Pt(11)
            run_pub.font.name = "Times New Roman"
            run_pub.font.color.rgb = RGBColor(0x44, 0x44, 0x44)

        # Decorative bottom rule (double line to match top)
        p_rule_bot2 = doc.add_paragraph()
        p_rule_bot2.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p_rule_bot2.paragraph_format.first_line_indent = Cm(0)
        p_rule_bot2.paragraph_format.space_after = Pt(4)
        bot_run2 = p_rule_bot2.add_run("\u2500" * 40)
        bot_run2.font.size = Pt(4)
        bot_run2.font.color.rgb = RGBColor(0x1A, 0x52, 0x76)

        p_rule_bot = doc.add_paragraph()
        p_rule_bot.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p_rule_bot.paragraph_format.first_line_indent = Cm(0)
        bot_run = p_rule_bot.add_run("\u2500" * 40)
        bot_run.font.size = Pt(10)
        bot_run.font.color.rgb = RGBColor(0x0D, 0x3B, 0x66)

        _add_page_break(doc)

        # Copyright page
        copyright_md = book_dir / "frontmatter" / "copyright.md"
        if copyright_md.exists() and book_builder.include_copyright(cfg):
            text = _strip_html_comments(copyright_md.read_text(encoding="utf-8"))
            _render_md_to_doc(doc, text)
            _add_page_break(doc)

        # Table of Contents — static (visible immediately) + field code
        doc.add_heading("Contents", level=1)

        # Static TOC: list parts and chapters with section numbers
        prev_part = None
        for toc_ch_num, toc_ch, toc_part in book_builder.iter_chapters(cfg):
            if toc_part and toc_part != prev_part:
                p_part = doc.add_paragraph()
                p_part.paragraph_format.first_line_indent = Cm(0)
                p_part.paragraph_format.space_before = Pt(12)
                p_part.paragraph_format.space_after = Pt(2)
                run_part = p_part.add_run(toc_part)
                run_part.bold = True
                run_part.font.size = Pt(11)
                run_part.font.name = "Times New Roman"
                run_part.font.color.rgb = RGBColor(0x1A, 0x52, 0x76)
                prev_part = toc_part

            ch_title = toc_ch.get("title", f"Chapter {toc_ch_num}")
            p_ch = doc.add_paragraph()
            p_ch.paragraph_format.first_line_indent = Cm(0)
            p_ch.paragraph_format.left_indent = Cm(0.8)
            p_ch.paragraph_format.space_before = Pt(1)
            p_ch.paragraph_format.space_after = Pt(1)
            run_ch = p_ch.add_run(f"{toc_ch_num}  {ch_title}")
            run_ch.font.size = Pt(10.5)
            run_ch.font.name = "Times New Roman"

        # Add Word field code so user can update with page numbers later
        p_hint = doc.add_paragraph()
        p_hint.paragraph_format.first_line_indent = Cm(0)
        p_hint.paragraph_format.space_before = Pt(18)
        _add_toc_field(doc)

        _add_page_break(doc)

        # Other frontmatter
        frontmatter_figures = book_dir / "frontmatter" / "figures"
        for fm in cfg.get("frontmatter", []):
            if fm in ("title_page", "copyright"):
                continue
            fm_path = book_dir / "frontmatter" / f"{fm}.md"
            if fm_path.exists():
                text = _strip_html_comments(fm_path.read_text(encoding="utf-8"))
                _render_md_to_doc(
                    doc,
                    text,
                    figures_dir=(
                        frontmatter_figures if frontmatter_figures.exists() else None
                    ),
                )
                _add_page_break(doc)

    # Chapters
    prev_part = None
    for ch_num, ch, part_title in book_builder.iter_chapters(cfg):
        if chapter_filter and ch["dir"] != chapter_filter:
            continue

        if not chapter_filter and part_title and part_title != prev_part:
            _add_page_break(doc)
            p = doc.add_paragraph()
            p.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p.paragraph_format.space_before = Pt(180)
            p.paragraph_format.first_line_indent = Cm(0)
            run = p.add_run(part_title)
            run.bold = True
            run.font.size = Pt(22)
            run.font.name = "Times New Roman"
            _add_page_break(doc)
            prev_part = part_title

        eq_counter.set_chapter(ch_num)
        fig_counter = [1]

        # Each chapter starts on a new page
        _add_page_break(doc)

        ch_dir = book_builder.resolve_chapter_dir(book_dir, ch)
        ch_md = ch_dir / "chapter.md"

        if not ch_md.exists():
            doc.add_heading(
                "Chapter {}: {}".format(ch_num, ch.get("title", "Untitled")), level=1
            )
            p = doc.add_paragraph()
            run = p.add_run("Content not yet written.")
            run.italic = True
            continue

        text = ch_md.read_text(encoding="utf-8")
        text = _strip_html_comments(text)
        # Strip "Chapter N:" prefix — we prepend a clean number below
        text = re.sub(r"^#\s+Chapter\s+\d+\s*:\s*", "# ", text, flags=re.MULTILINE)
        # Keep existing sub-section numbers (1.1, 1.2, etc.) for consistent numbering
        # Prepend chapter number to top-level heading
        text = re.sub(
            r"^#\s+(.+)", rf"# {ch_num} \1", text, count=1, flags=re.MULTILINE
        )

        # Resolve citations: \cite{key} -> [N]
        if key_to_num:
            text = resolve_citations_numbered_plain(text, key_to_num)
        # Strip empty "## References" placeholder (bibliography at end)
        text = re.sub(r"##\s+References\s*\n?(?:\s*\n)*", "", text)
        # Optionally drop end-of-chapter sections (e.g. Exercises) per book.yaml
        text = book_builder.strip_excluded_sections(text, cfg)

        figures_dir = ch_dir / "figures"
        _render_md_to_doc(
            doc,
            text,
            chapter_num=ch_num,
            figures_dir=figures_dir if figures_dir.exists() else None,
            eq_counter=eq_counter,
            fig_counter=fig_counter,
        )

    # Bibliography section
    if all_cited_keys and bib_entries:
        _add_page_break(doc)
        doc.add_heading("References", level=1)
        for key in all_cited_keys:
            num = key_to_num[key]
            fields = bib_entries.get(key, {})
            if fields:
                entry_text = format_bib_entry_plain(fields)
            else:
                entry_text = "[{}] -- not in refs.bib".format(key)
            p = doc.add_paragraph()
            p.paragraph_format.left_indent = Cm(1.0)
            p.paragraph_format.first_line_indent = Cm(-1.0)
            p.paragraph_format.space_after = Pt(2)
            p.paragraph_format.line_spacing_rule = WD_LINE_SPACING.SINGLE
            run = p.add_run("[{}]  {}".format(num, entry_text))
            run.font.size = Pt(9)
            run.font.name = "Times New Roman"

    # Backmatter
    if not chapter_filter:
        for bm in cfg.get("backmatter", []):
            bm_path = book_dir / "backmatter" / f"{bm}.md"
            if bm_path.exists():
                _add_page_break(doc)
                text = _strip_html_comments(bm_path.read_text(encoding="utf-8"))
                _render_md_to_doc(doc, text)

    # Page numbers
    _add_page_number_footer(doc)

    # Save
    submission_dir = book_dir / "submission"
    submission_dir.mkdir(parents=True, exist_ok=True)

    out_name = "book.docx" if not chapter_filter else f"{chapter_filter}.docx"
    out_path = submission_dir / out_name

    try:
        doc.save(str(out_path))
    except PermissionError:
        from datetime import datetime

        ts = datetime.now().strftime("%H%M%S")
        out_path = submission_dir / f"book_{ts}.docx"
        doc.save(str(out_path))
        print("  NOTE: book.docx was locked, saved as {}".format(out_path.name))

    size_kb = out_path.stat().st_size / 1024
    print(
        "[book_render_word] Word document generated: {}  ({:.0f} KB)".format(
            out_path, size_kb
        )
    )

    # Equation rendering summary — make any degradation impossible to miss.
    total = _EQ_STATS["total"]
    fallback = _EQ_STATS["fallback"]
    rendered = total - fallback
    if total:
        print(
            "[book_render_word] Equations: {} native (OMML), {} fell back "
            "to text.".format(rendered, fallback)
        )
        if fallback:
            print(
                "[book_render_word] WARNING: {} equation(s) degraded to "
                "plain text. {}".format(fallback, omml_unavailable_reason())
            )
    return out_path
