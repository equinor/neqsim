package neqsim.process.costestimation.equipmentlist;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Minimal writer of Office Open XML workbooks (.xlsx) for engineering lists: inline strings and numbers, a fixed set of
 * cell styles, column widths, merged cells, frozen panes, repeated print titles and A3 landscape page setup. It needs
 * no library beyond the JDK.
 *
 * @author esol
 * @version 1.0
 */
final class XlsxWriter {
  /** Default style. */
  static final int DEFAULT = 0;
  /** Document title (bold 14). */
  static final int TITLE = 1;
  /** Column header (bold, grey, border, wrapped, centred). */
  static final int HEADER = 2;
  /** Text with border, wrapped. */
  static final int TEXT = 3;
  /** Integer with border. */
  static final int INT = 4;
  /** One decimal with border. */
  static final int DEC1 = 5;
  /** Thousands-separated integer with border (costs). */
  static final int MONEY = 6;
  /** Group heading row (bold, light grey). */
  static final int GROUP = 7;
  /** Total label (bold, light grey, border). */
  static final int TOTAL_TEXT = 8;
  /** Total amount (bold, light grey, border, thousands). */
  static final int TOTAL_MONEY = 9;
  /** Bold label without border. */
  static final int LABEL = 10;
  /** Italic note, wrapped. */
  static final int NOTE = 11;
  /** Units row (italic, grey, border, centred). */
  static final int UNITS = 12;
  /** Two decimals with border. */
  static final int DEC2 = 13;
  /** Hold text (bold red, border, wrapped). */
  static final int HOLD = 14;
  /** Wrapped text without border. */
  static final int WRAP = 15;
  /** Centred text with border. */
  static final int CENTER = 16;
  /** Subtitle (bold 11). */
  static final int SUBTITLE = 17;

  /** One worksheet. */
  static final class Sheet {
    /** Sheet name. */
    private final String name;
    /** Rows of cells; each cell is {value, style}. */
    private final List<List<Object[]>> rows = new ArrayList<List<Object[]>>();
    /** Row heights (0 = default). */
    private final List<Double> heights = new ArrayList<Double>();
    /** Column widths in characters. */
    private double[] widths = new double[0];
    /** Merged ranges, for example A1:D1. */
    private final List<String> merges = new ArrayList<String>();
    /** Frozen rows. */
    private int freezeRows;
    /** Frozen columns. */
    private int freezeColumns;
    /** First and last row (1-based) repeated on every printed page, or 0. */
    private int printTitleFirst;
    /** Last print title row. */
    private int printTitleLast;
    /** Footer text. */
    private String footer = "";

    /**
     * Creates a sheet.
     *
     * @param name sheet name (max 31 characters)
     */
    Sheet(String name) {
      this.name = name.length() > 31 ? name.substring(0, 31) : name;
    }

    /**
     * Adds an empty row and returns its index (0-based).
     *
     * @return row index
     */
    int addRow() {
      rows.add(new ArrayList<Object[]>());
      heights.add(0.0);
      return rows.size() - 1;
    }

    /**
     * Adds a cell to the last row.
     *
     * @param value String, Number or null
     * @param style style index
     * @return this sheet
     */
    Sheet cell(Object value, int style) {
      if (rows.isEmpty()) {
        addRow();
      }
      rows.get(rows.size() - 1).add(new Object[] {value, style});
      return this;
    }

    /**
     * Sets the height of the last row.
     *
     * @param points row height in points
     * @return this sheet
     */
    Sheet height(double points) {
      heights.set(heights.size() - 1, points);
      return this;
    }

    /**
     * Returns the number of rows.
     *
     * @return row count
     */
    int rowCount() {
      return rows.size();
    }

    /**
     * Sets the column widths.
     *
     * @param w widths in characters
     * @return this sheet
     */
    Sheet widths(double... w) {
      this.widths = w.clone();
      return this;
    }

    /**
     * Merges a range of the sheet.
     *
     * @param row0 first row (0-based)
     * @param col0 first column (0-based)
     * @param row1 last row
     * @param col1 last column
     * @return this sheet
     */
    Sheet merge(int row0, int col0, int row1, int col1) {
      merges.add(ref(row0, col0) + ":" + ref(row1, col1));
      return this;
    }

    /**
     * Freezes rows and columns.
     *
     * @param frozenRows rows above the scrolled area
     * @param frozenColumns columns left of the scrolled area
     * @return this sheet
     */
    Sheet freeze(int frozenRows, int frozenColumns) {
      this.freezeRows = frozenRows;
      this.freezeColumns = frozenColumns;
      return this;
    }

    /**
     * Repeats rows at the top of every printed page.
     *
     * @param first first row (0-based)
     * @param last last row (0-based)
     * @return this sheet
     */
    Sheet printTitles(int first, int last) {
      this.printTitleFirst = first + 1;
      this.printTitleLast = last + 1;
      return this;
    }

    /**
     * Sets the page footer text.
     *
     * @param text footer
     * @return this sheet
     */
    Sheet footer(String text) {
      this.footer = text == null ? "" : text;
      return this;
    }
  }

  /** Sheets in order. */
  private final List<Sheet> sheets = new ArrayList<Sheet>();

  /**
   * Adds a sheet.
   *
   * @param name sheet name
   * @return the sheet
   */
  Sheet sheet(String name) {
    Sheet sheet = new Sheet(name);
    sheets.add(sheet);
    return sheet;
  }

  /**
   * Writes the workbook.
   *
   * @param out output stream (not closed)
   * @throws IOException if writing fails
   */
  void write(OutputStream out) throws IOException {
    ZipOutputStream zip = new ZipOutputStream(out);
    entry(zip, "[Content_Types].xml", contentTypes());
    entry(zip, "_rels/.rels",
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
            + "officeDocument\" Target=\"xl/workbook.xml\"/>"
            + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/"
            + "core-properties\" Target=\"docProps/core.xml\"/></Relationships>");
    entry(zip, "docProps/core.xml",
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" "
            + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Equipment list</dc:title>"
            + "<dc:creator>NeqSim</dc:creator></cp:coreProperties>");
    entry(zip, "xl/workbook.xml", workbook());
    entry(zip, "xl/_rels/workbook.xml.rels", workbookRels());
    entry(zip, "xl/styles.xml", styles());
    for (int i = 0; i < sheets.size(); i++) {
      entry(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(sheets.get(i)));
    }
    zip.finish();
  }

  /**
   * Writes one zip entry.
   *
   * @param zip zip stream
   * @param name entry name
   * @param text entry content
   * @throws IOException if writing fails
   */
  private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(text.getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }

  /**
   * Returns the content types part.
   *
   * @return XML
   */
  private String contentTypes() {
    StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
        + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument."
        + "spreadsheetml.sheet.main+xml\"/>"
        + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument."
        + "spreadsheetml.styles+xml\"/>"
        + "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package."
        + "core-properties+xml\"/>");
    for (int i = 0; i < sheets.size(); i++) {
      sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1).append(
          ".xml\" ContentType=\"application/" + "vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
    }
    return sb.append("</Types>").toString();
  }

  /**
   * Returns the workbook part with sheet list and print titles.
   *
   * @return XML
   */
  private String workbook() {
    StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
        + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
    for (int i = 0; i < sheets.size(); i++) {
      sb.append("<sheet name=\"").append(xml(sheets.get(i).name)).append("\" sheetId=\"").append(i + 1)
          .append("\" r:id=\"rId").append(i + 1).append("\"/>");
    }
    sb.append("</sheets>");
    StringBuilder names = new StringBuilder();
    for (int i = 0; i < sheets.size(); i++) {
      Sheet s = sheets.get(i);
      if (s.printTitleFirst > 0) {
        names.append("<definedName name=\"_xlnm.Print_Titles\" localSheetId=\"").append(i).append("\">'")
            .append(xml(s.name.replace("'", "''"))).append("'!$").append(s.printTitleFirst).append(":$")
            .append(s.printTitleLast).append("</definedName>");
      }
    }
    if (names.length() > 0) {
      sb.append("<definedNames>").append(names).append("</definedNames>");
    }
    return sb.append("</workbook>").toString();
  }

  /**
   * Returns the workbook relationships.
   *
   * @return XML
   */
  private String workbookRels() {
    StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
    for (int i = 0; i < sheets.size(); i++) {
      sb.append("<Relationship Id=\"rId").append(i + 1)
          .append("\" Type=\"http://schemas.openxmlformats.org/"
              + "officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
          .append(i + 1).append(".xml\"/>");
    }
    sb.append("<Relationship Id=\"rId").append(sheets.size() + 1).append("\" Type=\"http://schemas.openxmlformats."
        + "org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
    return sb.append("</Relationships>").toString();
  }

  /**
   * Returns the style sheet with the fixed cell styles.
   *
   * @return XML
   */
  private static String styles() {
    String border = "borderId=\"1\" applyBorder=\"1\"";
    String grey = "fillId=\"2\" applyFill=\"1\"";
    String light = "fillId=\"3\" applyFill=\"1\"";
    String top = "<alignment vertical=\"top\" wrapText=\"1\"/>";
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
        + "<numFmts count=\"2\"><numFmt numFmtId=\"164\" formatCode=\"0.0\"/>"
        + "<numFmt numFmtId=\"165\" formatCode=\"0.00\"/></numFmts>" + "<fonts count=\"6\">"
        + "<font><sz val=\"9\"/><name val=\"Arial\"/></font>" + "<font><b/><sz val=\"9\"/><name val=\"Arial\"/></font>"
        + "<font><b/><sz val=\"14\"/><name val=\"Arial\"/></font>"
        + "<font><i/><sz val=\"8\"/><name val=\"Arial\"/></font>"
        + "<font><b/><sz val=\"9\"/><color rgb=\"FFC00000\"/><name val=\"Arial\"/></font>"
        + "<font><b/><sz val=\"11\"/><name val=\"Arial\"/></font></fonts>"
        + "<fills count=\"4\"><fill><patternFill patternType=\"none\"/></fill>"
        + "<fill><patternFill patternType=\"gray125\"/></fill>"
        + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFD9D9D9\"/><bgColor indexed=\"64\"/></patternFill>"
        + "</fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF2F2F2\"/><bgColor indexed=\"64\"/>"
        + "</patternFill></fill></fills>"
        + "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>"
        + "<border><left style=\"thin\"><color auto=\"1\"/></left><right style=\"thin\"><color auto=\"1\"/></right>"
        + "<top style=\"thin\"><color auto=\"1\"/></top><bottom style=\"thin\"><color auto=\"1\"/></bottom>"
        + "<diagonal/></border></borders>"
        + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
        + "<cellXfs count=\"18\">" + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
        + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
        + "<xf numFmtId=\"0\" fontId=\"1\" " + grey + " " + border + " xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\">"
        + "<alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>"
        + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" " + border + " xfId=\"0\" applyAlignment=\"1\">" + top + "</xf>"
        + "<xf numFmtId=\"1\" fontId=\"0\" fillId=\"0\" " + border + " xfId=\"0\" applyNumberFormat=\"1\" "
        + "applyAlignment=\"1\"><alignment vertical=\"top\"/></xf>" + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" "
        + border + " xfId=\"0\" applyNumberFormat=\"1\" " + "applyAlignment=\"1\"><alignment vertical=\"top\"/></xf>"
        + "<xf numFmtId=\"3\" fontId=\"0\" fillId=\"0\" " + border + " xfId=\"0\" applyNumberFormat=\"1\" "
        + "applyAlignment=\"1\"><alignment vertical=\"top\"/></xf>" + "<xf numFmtId=\"0\" fontId=\"1\" " + light + " "
        + border + " xfId=\"0\" applyFont=\"1\"/>" + "<xf numFmtId=\"0\" fontId=\"1\" " + light + " " + border
        + " xfId=\"0\" applyFont=\"1\"/>" + "<xf numFmtId=\"3\" fontId=\"1\" " + light + " " + border
        + " xfId=\"0\" applyFont=\"1\" " + "applyNumberFormat=\"1\"/>"
        + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
        + "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\">"
        + top + "</xf>" + "<xf numFmtId=\"0\" fontId=\"3\" " + grey + " " + border + " xfId=\"0\" applyFont=\"1\" "
        + "applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>"
        + "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" " + border + " xfId=\"0\" applyNumberFormat=\"1\" "
        + "applyAlignment=\"1\"><alignment vertical=\"top\"/></xf>" + "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"0\" "
        + border + " xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\">" + top + "</xf>"
        + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\">" + top + "</xf>"
        + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" " + border + " xfId=\"0\" applyAlignment=\"1\">"
        + "<alignment horizontal=\"center\" vertical=\"top\" wrapText=\"1\"/></xf>"
        + "<xf numFmtId=\"0\" fontId=\"5\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
        + "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
        + "</styleSheet>";
  }

  /**
   * Returns the XML of one worksheet.
   *
   * @param s sheet
   * @return XML
   */
  private static String sheetXml(Sheet s) {
    StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
        + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
        + "<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>");
    sb.append("<sheetViews><sheetView workbookViewId=\"0\" zoomScale=\"90\">");
    if (s.freezeRows > 0 || s.freezeColumns > 0) {
      sb.append("<pane");
      if (s.freezeColumns > 0) {
        sb.append(" xSplit=\"").append(s.freezeColumns).append("\"");
      }
      if (s.freezeRows > 0) {
        sb.append(" ySplit=\"").append(s.freezeRows).append("\"");
      }
      String pane = s.freezeRows > 0 && s.freezeColumns > 0 ? "bottomRight"
          : s.freezeRows > 0 ? "bottomLeft" : "topRight";
      sb.append(" topLeftCell=\"").append(ref(s.freezeRows, s.freezeColumns)).append("\" activePane=\"").append(pane)
          .append("\" state=\"frozen\"/>");
    }
    sb.append("</sheetView></sheetViews>");
    if (s.widths.length > 0) {
      sb.append("<cols>");
      for (int c = 0; c < s.widths.length; c++) {
        sb.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1).append("\" width=\"")
            .append(String.format(Locale.ROOT, "%.1f", s.widths[c])).append("\" customWidth=\"1\"/>");
      }
      sb.append("</cols>");
    }
    sb.append("<sheetData>");
    for (int r = 0; r < s.rows.size(); r++) {
      sb.append("<row r=\"").append(r + 1).append("\"");
      if (s.heights.get(r) > 0) {
        sb.append(" ht=\"").append(String.format(Locale.ROOT, "%.1f", s.heights.get(r)))
            .append("\" customHeight=\"1\"");
      }
      sb.append(">");
      List<Object[]> row = s.rows.get(r);
      for (int c = 0; c < row.size(); c++) {
        Object value = row.get(c)[0];
        int style = (Integer) row.get(c)[1];
        sb.append("<c r=\"").append(ref(r, c)).append("\"");
        if (style != 0) {
          sb.append(" s=\"").append(style).append("\"");
        }
        if (value instanceof Number && !Double.isNaN(((Number) value).doubleValue())
            && !Double.isInfinite(((Number) value).doubleValue())) {
          sb.append("><v>").append(number(((Number) value).doubleValue())).append("</v></c>");
        } else if (value instanceof String && !((String) value).isEmpty()) {
          sb.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml((String) value))
              .append("</t></is></c>");
        } else {
          sb.append("/>");
        }
      }
      sb.append("</row>");
    }
    sb.append("</sheetData>");
    if (!s.merges.isEmpty()) {
      sb.append("<mergeCells count=\"").append(s.merges.size()).append("\">");
      for (String m : s.merges) {
        sb.append("<mergeCell ref=\"").append(m).append("\"/>");
      }
      sb.append("</mergeCells>");
    }
    sb.append("<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/>");
    sb.append("<pageSetup paperSize=\"8\" orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/>");
    sb.append("<headerFooter><oddFooter>&amp;L&amp;8").append(xml(s.footer.replace("&", "&&")))
        .append("&amp;R&amp;8Page &amp;P of &amp;N</oddFooter></headerFooter>");
    return sb.append("</worksheet>").toString();
  }

  /**
   * Returns the A1 reference of a cell.
   *
   * @param row 0-based row
   * @param col 0-based column
   * @return reference
   */
  static String ref(int row, int col) {
    StringBuilder letters = new StringBuilder();
    int c = col + 1;
    while (c > 0) {
      int m = (c - 1) % 26;
      letters.insert(0, (char) ('A' + m));
      c = (c - 1) / 26;
    }
    return letters.toString() + (row + 1);
  }

  /**
   * Formats a number for a cell value.
   *
   * @param v value
   * @return text
   */
  private static String number(double v) {
    if (v == Math.rint(v) && Math.abs(v) < 1e15) {
      return String.valueOf((long) v);
    }
    return String.valueOf(v);
  }

  /**
   * Escapes text for XML and removes characters not allowed in XML.
   *
   * @param text text
   * @return escaped text
   */
  static String xml(String text) {
    StringBuilder sb = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '&') {
        sb.append("&amp;");
      } else if (ch == '<') {
        sb.append("&lt;");
      } else if (ch == '>') {
        sb.append("&gt;");
      } else if (ch == '"') {
        sb.append("&quot;");
      } else if (ch >= 0x20 || ch == '\n' || ch == '\t') {
        sb.append(ch);
      }
    }
    return sb.toString();
  }
}
