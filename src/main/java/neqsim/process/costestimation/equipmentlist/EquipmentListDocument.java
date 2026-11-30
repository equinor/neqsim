package neqsim.process.costestimation.equipmentlist;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;

/**
 * Renders an {@link EquipmentList} as a document: cover with title block and revision table, basis, equipment list
 * grouped by area and category, valve (bulk) list, cost summary and holds register. Formats: Excel workbook, printable
 * HTML and CSV.
 *
 * @author esol
 * @version 1.0
 */
final class EquipmentListDocument {
  /** Column groups of the equipment table: name and number of columns. */
  private static final Object[][] GROUPS = {{"Identification", 6}, {"Process data", 5}, {"Design data", 7},
      {"Size and rating", 8}, {"Code", 1}, {"Weight per unit", 3}, {"Cost", 4}, {"Status", 3}};

  /** Column headers of the equipment table. */
  private static final String[] HEADERS = {"Tag", "Service", "Equipment type", "No. oper.", "No. inst.", "Sparing",
      "Fluid", "Mass flow", "Max. op. press.", "Max. op. temp.", "Min. op. temp.", "Design press.", "Vacuum / ATM",
      "Design temp.", "MDMT", "Material", "Corr. allow.", "Insul.", "Size", "Volume", "Duty", "Area", "Shaft power",
      "Driver rating", "Driver", "Key process data", "Design code", "Dry", "Operating", "Test", "PEC each", "PEC total",
      "Installed cost total", "Man-hours total", "Cost basis", "Data status", "Holds and remarks"};

  /** Units of the equipment table columns. */
  private static final String[] UNITS = {"", "", "", "", "", "", "", "kg/h", "barg", "C", "C", "barg", "", "C", "C", "",
      "mm", "", "", "m3", "kW", "m2", "kW", "kW", "", "", "", "t", "t", "t", "", "", "", "h", "", "", ""};

  /** Column widths of the equipment table in characters. */
  private static final double[] WIDTHS = {13, 26, 24, 6, 6, 9, 14, 10, 8, 8, 8, 8, 7, 8, 7, 11, 6, 6, 18, 8, 9, 8, 9, 9,
      12, 30, 20, 8, 8, 8, 12, 12, 13, 9, 26, 10, 40};

  /** The list. */
  private final EquipmentList list;

  /**
   * Creates a document for a generated list.
   *
   * @param list equipment list
   */
  EquipmentListDocument(EquipmentList list) {
    this.list = list;
  }

  /**
   * Returns the cell values of an equipment row.
   *
   * @param item item
   * @return values (String or Double)
   */
  private Object[] row(EquipmentListItem item) {
    return new Object[] {item.tag, item.service, item.equipmentType, (double) item.operating, (double) item.installed,
        item.sparing, item.fluid, round(item.massFlowKgPerHour, 0), round(item.operatingPressureBarg, 1),
        round(item.operatingTemperatureMaxC, 0), round(item.operatingTemperatureMinC, 0),
        Double.isNaN(item.designPressureBarg) ? (Object) "" : (Object) item.designPressureBarg, item.designPressureMin,
        item.designTemperatureMaxC, item.designTemperatureMinC, item.material, item.corrosionAllowanceMm,
        item.insulation, item.size, round(item.volumeM3, 1), round(item.dutyKw, 0), round(item.areaM2, 0),
        round(item.powerKw, 0), item.driverRatingKw, item.driver, item.keyData, item.designCode,
        round(item.dryWeightTonnes, 1), round(item.operatingWeightTonnes, 1), round(item.testWeightTonnes, 1),
        round(item.purchasedCostEach, 0), round(item.getPurchasedCostTotal(), 0),
        round(item.getBareModuleCostTotal(), 0), round(item.installationManHoursEach * item.installed, 0),
        item.costBasis, item.dataStatus, holdsAndRemarks(item)};
  }

  /**
   * Returns the xlsx style of an equipment column.
   *
   * @param col column index
   * @return style
   */
  private static int style(int col) {
    if (col == 3 || col == 4 || col == 7 || col == 20 || col == 21 || col == 22 || col == 23 || col == 33) {
      return XlsxWriter.MONEY;
    }
    if (col == 8 || col == 9 || col == 10 || col == 11 || col == 13 || col == 14 || col == 16 || col == 19 || col == 27
        || col == 28 || col == 29) {
      return XlsxWriter.DEC1;
    }
    if (col >= 30 && col <= 32) {
      return XlsxWriter.MONEY;
    }
    if (col == 12 || col == 17) {
      return XlsxWriter.CENTER;
    }
    return XlsxWriter.TEXT;
  }

  /**
   * Returns holds (prefixed HOLD) and remarks of an item.
   *
   * @param item item
   * @return text
   */
  private static String holdsAndRemarks(EquipmentListItem item) {
    List<String> parts = new ArrayList<String>();
    for (String h : item.holds) {
      parts.add("HOLD: " + h);
    }
    parts.addAll(item.remarks);
    return EquipmentList.join(parts, "; ");
  }

  /**
   * Rounds a value for display, keeping NaN.
   *
   * @param v value
   * @param decimals decimals
   * @return rounded value
   */
  private static double round(double v, int decimals) {
    if (Double.isNaN(v) || Double.isInfinite(v)) {
      return Double.NaN;
    }
    double f = Math.pow(10, decimals);
    return Math.round(v * f) / f;
  }

  /**
   * Returns the items grouped by area and category, in list order.
   *
   * @param items items
   * @return area to category to items
   */
  private static Map<String, Map<Category, List<EquipmentListItem>>> grouped(List<EquipmentListItem> items) {
    Map<String, Map<Category, List<EquipmentListItem>>> map = new LinkedHashMap<String, Map<Category, List<EquipmentListItem>>>();
    for (EquipmentListItem item : items) {
      String key = item.areaNumber + " - " + item.area;
      if (!map.containsKey(key)) {
        map.put(key, new LinkedHashMap<Category, List<EquipmentListItem>>());
      }
      Map<Category, List<EquipmentListItem>> byCategory = map.get(key);
      if (!byCategory.containsKey(item.category)) {
        byCategory.put(item.category, new ArrayList<EquipmentListItem>());
      }
      byCategory.get(item.category).add(item);
    }
    return map;
  }

  /**
   * Returns the footer text of the pages.
   *
   * @return footer
   */
  private String footer() {
    Map<String, String> doc = list.documentData();
    return EquipmentList.join(java.util.Arrays.asList(doc.get("Document no."), "Rev. " + doc.get("Revision"),
        doc.get("Title"), doc.get("Status")), "  |  ");
  }

  // ------------------------------------------------------------------------------------------ xlsx

  /**
   * Writes the Excel workbook.
   *
   * @param out output stream
   * @throws IOException if writing fails
   */
  void writeXlsx(OutputStream out) throws IOException {
    XlsxWriter book = new XlsxWriter();
    coverSheet(book.sheet("Cover"));
    basisSheet(book.sheet("Basis"));
    equipmentSheet(book.sheet("Equipment list"));
    valveSheet(book.sheet("Valves (bulk)"));
    summarySheet(book.sheet("Cost summary"));
    benchmarkSheet(book.sheet("Cost benchmark"));
    holdsSheet(book.sheet("Holds"));
    book.write(out);
  }

  /**
   * Writes the cover sheet: title block, revision table and contents.
   *
   * @param s sheet
   */
  private void coverSheet(XlsxWriter.Sheet s) {
    Map<String, String> doc = list.documentData();
    s.widths(22, 16, 40, 14, 14, 14).footer(footer());
    s.addRow();
    s.cell(doc.get("Title").toUpperCase(Locale.ROOT), XlsxWriter.TITLE).height(24);
    s.addRow();
    s.addRow();
    for (String key : new String[] {"Project", "Plant", "Document no.", "Revision", "Status", "Date"}) {
      s.addRow();
      s.cell(key, XlsxWriter.LABEL).cell(doc.get(key), XlsxWriter.DEFAULT);
    }
    s.addRow();
    s.addRow();
    s.cell("Revision record", XlsxWriter.SUBTITLE);
    s.addRow();
    for (String h : new String[] {"Rev.", "Date", "Reason for issue", "Prepared", "Checked", "Approved"}) {
      s.cell(h, XlsxWriter.HEADER);
    }
    s.addRow();
    s.cell(doc.get("Revision"), XlsxWriter.CENTER).cell(doc.get("Date"), XlsxWriter.CENTER)
        .cell(doc.get("Reason for issue"), XlsxWriter.TEXT).cell(doc.get("Prepared"), XlsxWriter.CENTER)
        .cell(doc.get("Checked"), XlsxWriter.CENTER).cell(doc.get("Approved"), XlsxWriter.CENTER);
    s.addRow();
    s.addRow();
    s.cell("Contents", XlsxWriter.SUBTITLE);
    String[][] contents = {{"Basis", "Units, design rules, material selection, sizing and cost basis"},
        {"Equipment list", "Major equipment by area and category, with process, design, size, weight and cost data"},
        {"Valves (bulk)", "Control, shutdown, blowdown and safety valves (bulk items)"},
        {"Cost summary", "Installed units, weights, driver power and costs by category and area"},
        {"Holds", "Data to be confirmed"}};
    for (String[] c : contents) {
      s.addRow();
      s.cell(c[0], XlsxWriter.LABEL).cell(c[1], XlsxWriter.DEFAULT);
    }
    s.addRow();
    s.addRow();
    s.cell("Generated from a NeqSim process simulation. Sizes, weights and costs are study-level and must be verified "
        + "before use beyond the stated estimate class.", XlsxWriter.NOTE);
    s.merge(s.rowCount() - 1, 0, s.rowCount() - 1, 5);
  }

  /**
   * Writes the basis sheet.
   *
   * @param s sheet
   */
  private void basisSheet(XlsxWriter.Sheet s) {
    s.widths(28, 130).footer(footer());
    s.addRow();
    s.cell("BASIS", XlsxWriter.TITLE).height(22);
    s.addRow();
    s.addRow();
    s.cell("Topic", XlsxWriter.HEADER).cell("Basis", XlsxWriter.HEADER);
    for (Map.Entry<String, String> e : list.basis().entrySet()) {
      s.addRow();
      s.cell(e.getKey(), XlsxWriter.TEXT).cell(e.getValue(), XlsxWriter.TEXT);
      s.height(Math.max(14, 12.5 * Math.ceil(e.getValue().length() / 150.0)));
    }
  }

  /**
   * Writes the equipment sheet with group, header and unit rows, area and category groups and totals.
   *
   * @param s sheet
   */
  private void equipmentSheet(XlsxWriter.Sheet s) {
    Map<String, String> doc = list.documentData();
    s.widths(WIDTHS).footer(footer());
    s.addRow();
    s.cell("EQUIPMENT LIST", XlsxWriter.TITLE).height(22);
    s.addRow();
    s.cell(EquipmentList.join(java.util.Arrays.asList(doc.get("Project"), doc.get("Plant")), " - "), XlsxWriter.LABEL);
    for (int c = 1; c < 30; c++) {
      s.cell("", XlsxWriter.DEFAULT);
    }
    s.cell("Doc. no. " + doc.get("Document no.") + "   Rev. " + doc.get("Revision") + "   " + doc.get("Date"),
        XlsxWriter.LABEL);
    int groupRow = s.addRow();
    int col = 0;
    for (Object[] g : GROUPS) {
      int n = (Integer) g[1];
      s.cell(g[0], XlsxWriter.HEADER);
      for (int k = 1; k < n; k++) {
        s.cell("", XlsxWriter.HEADER);
      }
      if (n > 1) {
        s.merge(groupRow, col, groupRow, col + n - 1);
      }
      col += n;
    }
    s.addRow();
    for (int c = 0; c < HEADERS.length; c++) {
      String h = HEADERS[c];
      if (c >= 30 && c <= 32) {
        h = h + " (" + list.getCurrencyCode() + ")";
      }
      s.cell(h, XlsxWriter.HEADER);
    }
    s.height(30);
    int unitRow = s.addRow();
    for (String u : UNITS) {
      s.cell(u, XlsxWriter.UNITS);
    }
    s.freeze(unitRow + 1, 2).printTitles(groupRow, unitRow);
    for (Map.Entry<String, Map<Category, List<EquipmentListItem>>> area : grouped(list.getItems()).entrySet()) {
      int r = s.addRow();
      s.cell("Area " + area.getKey(), XlsxWriter.GROUP);
      for (int c = 1; c < HEADERS.length; c++) {
        s.cell("", XlsxWriter.GROUP);
      }
      s.merge(r, 0, r, HEADERS.length - 1);
      for (Map.Entry<Category, List<EquipmentListItem>> cat : area.getValue().entrySet()) {
        s.addRow();
        s.cell(cat.getKey().getHeading(), XlsxWriter.LABEL);
        for (EquipmentListItem item : cat.getValue()) {
          s.addRow();
          Object[] values = row(item);
          for (int c = 0; c < values.length; c++) {
            int st = style(c);
            if (c == values.length - 1 && !item.holds.isEmpty()) {
              st = XlsxWriter.HOLD;
            }
            s.cell(values[c], st);
          }
        }
      }
    }
    Map<String, Object> totals = list.totals();
    s.addRow();
    s.addRow();
    s.cell("TOTAL major equipment", XlsxWriter.TOTAL_TEXT);
    for (int c = 1; c < HEADERS.length; c++) {
      Object v = "";
      if (c == 4) {
        v = ((Number) totals.get("installedUnits")).doubleValue();
      } else if (c == 23) {
        v = totals.get("installedDriverPower_kW");
      } else if (c == 27) {
        v = Math.round((Double) totals.get("dryWeight_t") * 10.0) / 10.0;
      } else if (c == 31) {
        v = totals.get("purchasedEquipmentCost");
      } else if (c == 32) {
        v = totals.get("bareModuleCost");
      } else if (c == 33) {
        v = totals.get("installationManHours");
      }
      s.cell(v, XlsxWriter.TOTAL_MONEY);
    }
    s.addRow();
    s.addRow();
    s.cell("Notes: dry weight total includes installed spares. Installed cost = bare-module cost (equipment, materials"
        + " and labour for installation); bulks, indirects and contingency are not included. HOLD = to be confirmed."
        + " Abbreviations: PEC purchased equipment cost; MDMT minimum design metal temperature; FV full vacuum; ATM "
        + "atmospheric; PP personnel protection; CC cold conservation; CS carbon steel; LTCS low-temperature carbon "
        + "steel.", XlsxWriter.NOTE);
    s.merge(s.rowCount() - 1, 0, s.rowCount() - 1, 20);
    s.height(36);
  }

  /**
   * Writes the valve (bulk) sheet.
   *
   * @param s sheet
   */
  private void valveSheet(XlsxWriter.Sheet s) {
    s.widths(14, 30, 24, 14, 9, 9, 9, 9, 12, 14, 12, 14, 30, 40).footer(footer());
    s.addRow();
    s.cell("VALVES (BULK ITEMS)", XlsxWriter.TITLE).height(22);
    s.addRow();
    s.cell("Listed for information and MTO; normally covered by bulk factors and not in the equipment total.",
        XlsxWriter.NOTE);
    int header = s.addRow();
    String[] h = {"Tag", "Service", "Type", "Fluid", "Max. op. press.", "Max. op. temp.", "Design press.",
        "Design temp.", "Material", "Size (est.)", "Key data", "PEC each (" + list.getCurrencyCode() + ")",
        "Design code", "Holds and remarks"};
    for (String x : h) {
      s.cell(x, XlsxWriter.HEADER);
    }
    s.height(30);
    int unitRow = s.addRow();
    for (String u : new String[] {"", "", "", "", "barg", "C", "barg", "C", "", "mm", "", "", "", ""}) {
      s.cell(u, XlsxWriter.UNITS);
    }
    s.freeze(unitRow + 1, 1).printTitles(header, unitRow);
    String area = null;
    for (EquipmentListItem v : list.getValves()) {
      String key = v.areaNumber + " - " + v.area;
      if (!key.equals(area)) {
        area = key;
        int r = s.addRow();
        s.cell("Area " + key, XlsxWriter.GROUP);
        for (int c = 1; c < h.length; c++) {
          s.cell("", XlsxWriter.GROUP);
        }
        s.merge(r, 0, r, h.length - 1);
      }
      s.addRow();
      s.cell(v.tag, XlsxWriter.TEXT).cell(v.service, XlsxWriter.TEXT).cell(v.equipmentType, XlsxWriter.TEXT)
          .cell(v.fluid, XlsxWriter.TEXT).cell(round(v.operatingPressureBarg, 1), XlsxWriter.DEC1)
          .cell(round(v.operatingTemperatureMaxC, 0), XlsxWriter.DEC1).cell(v.designPressureBarg, XlsxWriter.DEC1)
          .cell(v.designTemperatureMaxC, XlsxWriter.DEC1).cell(v.material, XlsxWriter.TEXT)
          .cell(v.size, XlsxWriter.TEXT).cell(v.keyData, XlsxWriter.TEXT)
          .cell(round(v.purchasedCostEach, 0), XlsxWriter.MONEY).cell(v.designCode, XlsxWriter.TEXT)
          .cell(holdsAndRemarks(v), v.holds.isEmpty() ? XlsxWriter.TEXT : XlsxWriter.HOLD);
    }
  }

  /**
   * Returns summary rows: label, installed units, dry weight, driver power, PEC, installed cost, man-hours.
   *
   * @param byArea true to group by area, false by category
   * @return rows
   */
  private List<Object[]> summary(boolean byArea) {
    Map<String, double[]> map = new LinkedHashMap<String, double[]>();
    for (EquipmentListItem item : list.getItems()) {
      String key = byArea ? item.areaNumber + " - " + item.area : item.category.getHeading();
      double[] v = map.get(key);
      if (v == null) {
        v = new double[6];
        map.put(key, v);
      }
      v[0] += item.installed;
      v[1] += EquipmentList.nz(item.dryWeightTonnes) * item.installed;
      v[2] += EquipmentList.nz(item.driverRatingKw) * item.operating;
      v[3] += EquipmentList.nz(item.purchasedCostEach) * item.installed;
      v[4] += EquipmentList.nz(item.bareModuleCostEach) * item.installed;
      v[5] += EquipmentList.nz(item.installationManHoursEach) * item.installed;
    }
    List<Object[]> rows = new ArrayList<Object[]>();
    if (byArea) {
      for (Map.Entry<String, double[]> e : map.entrySet()) {
        rows.add(new Object[] {e.getKey(), e.getValue()});
      }
    } else {
      for (Category category : Category.values()) {
        if (map.containsKey(category.getHeading())) {
          rows.add(new Object[] {category.getHeading(), map.get(category.getHeading())});
        }
      }
    }
    return rows;
  }

  /**
   * Writes the cost summary sheet.
   *
   * @param s sheet
   */
  private void summarySheet(XlsxWriter.Sheet s) {
    s.widths(40, 12, 14, 16, 18, 20, 14, 12).footer(footer());
    s.addRow();
    s.cell("COST SUMMARY - MAJOR EQUIPMENT", XlsxWriter.TITLE).height(22);
    s.addRow();
    s.cell("AACE " + list.getEstimateClass().name().replace('_', ' ') + " (" + accuracy() + "). Currency "
        + list.getCurrencyCode() + ". Valves and bulks excluded.", XlsxWriter.NOTE);
    for (int pass = 0; pass < 2; pass++) {
      s.addRow();
      s.addRow();
      s.cell(pass == 0 ? "By category" : "By area", XlsxWriter.SUBTITLE);
      s.addRow();
      for (String h : new String[] {pass == 0 ? "Category" : "Area", "Installed units", "Dry weight (t)",
          "Driver power (kW)", "PEC (" + list.getCurrencyCode() + ")",
          "Installed cost (" + list.getCurrencyCode() + ")", "Man-hours", "Share of installed cost"}) {
        s.cell(h, XlsxWriter.HEADER);
      }
      s.height(30);
      List<Object[]> rows = summary(pass == 1);
      double total = 0;
      double[] sum = new double[6];
      for (Object[] r : rows) {
        double[] v = (double[]) r[1];
        total += v[4];
        for (int k = 0; k < 6; k++) {
          sum[k] += v[k];
        }
      }
      for (Object[] r : rows) {
        double[] v = (double[]) r[1];
        s.addRow();
        s.cell(r[0], XlsxWriter.TEXT).cell(v[0], XlsxWriter.MONEY).cell(round(v[1], 1), XlsxWriter.DEC1)
            .cell(v[2], XlsxWriter.MONEY).cell(round(v[3], 0), XlsxWriter.MONEY).cell(round(v[4], 0), XlsxWriter.MONEY)
            .cell(round(v[5], 0), XlsxWriter.MONEY)
            .cell(total > 0 ? round(v[4] / total, 3) : Double.NaN, XlsxWriter.DEC2);
      }
      s.addRow();
      s.cell("Total", XlsxWriter.TOTAL_TEXT).cell(sum[0], XlsxWriter.TOTAL_MONEY)
          .cell(round(sum[1], 0), XlsxWriter.TOTAL_MONEY).cell(sum[2], XlsxWriter.TOTAL_MONEY)
          .cell(round(sum[3], 0), XlsxWriter.TOTAL_MONEY).cell(round(sum[4], 0), XlsxWriter.TOTAL_MONEY)
          .cell(round(sum[5], 0), XlsxWriter.TOTAL_MONEY).cell(1.0, XlsxWriter.TOTAL_MONEY);
    }
  }

  /** Headers of the benchmark table. */
  private static final String[] BENCH_HEADERS = {"Tag", "Service", "Category", "Size", "Design press. (barg)",
      "Material", "NeqSim", "Towler & Sinnott", "Seider et al.", "Median", "NeqSim vs median", "Within class band",
      "Purchased cost (list)", "Installed cost (list)", "NeqSim installed (bare module)"};

  /**
   * Returns the benchmark rows: one per equipment item with references.
   *
   * @return rows of values
   */
  private List<Object[]> benchmarkRows() {
    List<Object[]> rows = new ArrayList<Object[]>();
    for (EquipmentListItem item : list.getItems()) {
      double ts = item.benchmarkTowler;
      double sd = item.benchmarkSeider;
      String tsNote = !Double.isNaN(ts) && !item.towlerInRange ? " (ext.)" : "";
      String sdNote = !Double.isNaN(sd) && !item.seiderInRange ? " (ext.)" : "";
      String band = Double.isNaN(item.benchmarkDeviation) ? "n/a"
          : item.benchmarkDeviation <= 0.5 && item.benchmarkDeviation >= -0.3 ? "Yes" : "No";
      rows.add(new Object[] {item.tag, item.service, item.category.getHeading(), item.size,
          round(item.designPressureBarg, 1), item.material, round(item.neqsimCostAtPressure, 0),
          Double.isNaN(ts) ? (Object) "" : (Object) (round(ts, 0)),
          Double.isNaN(sd) ? (Object) "" : (Object) round(sd, 0), round(item.benchmarkMedian, 0),
          Double.isNaN(item.benchmarkDeviation) ? Double.NaN : round(item.benchmarkDeviation, 3), band,
          round(item.purchasedCostEach, 0), round(item.bareModuleCostEach, 0), round(item.neqsimBareModuleCost, 0),
          tsNote, sdNote});
    }
    return rows;
  }

  /**
   * Writes the cost benchmark sheet: every reference per item, deviation of NeqSim from the median and totals.
   *
   * @param s sheet
   */
  private void benchmarkSheet(XlsxWriter.Sheet s) {
    s.widths(13, 26, 18, 20, 9, 12, 13, 15, 15, 13, 10, 9, 14, 14, 15).footer(footer());
    s.addRow();
    s.cell("COST BENCHMARK", XlsxWriter.TITLE).height(22);
    s.addRow();
    s.cell("Purchased cost of carbon-steel equipment at design pressure, FOB, with driver (" + list.getCurrencyCode()
        + "). NeqSim: Turton et al. correlations with Turton vessel pressure factor; Towler & Sinnott (2013) Table "
        + "7.2; Seider et al. (2016) Section 16.5. (ext.) = outside the correlation range, not used in the median "
        + "when another reference is in range. Class band = within -30%/+50% of the median.", XlsxWriter.NOTE);
    s.merge(1, 0, 1, BENCH_HEADERS.length - 1);
    s.height(36);
    int header = s.addRow();
    for (String h : BENCH_HEADERS) {
      s.cell(h, XlsxWriter.HEADER);
    }
    s.height(30);
    s.freeze(header + 1, 1).printTitles(header, header);
    double[] tot = new double[5];
    int outliers = 0;
    int compared = 0;
    for (Object[] r : benchmarkRows()) {
      s.addRow();
      for (int c = 0; c < BENCH_HEADERS.length; c++) {
        Object v = r[c];
        int st = c >= 6 && c <= 9 || c >= 12 ? XlsxWriter.MONEY
            : c == 4 ? XlsxWriter.DEC1 : c == 10 ? XlsxWriter.DEC2 : c == 11 ? XlsxWriter.CENTER : XlsxWriter.TEXT;
        if (c == 7 && !"".equals(r[15]) && v instanceof Double) {
          s.cell(String.format(Locale.ROOT, "%,.0f%s", (Double) v, r[15]), XlsxWriter.TEXT);
          continue;
        }
        if (c == 8 && !"".equals(r[16]) && v instanceof Double) {
          s.cell(String.format(Locale.ROOT, "%,.0f%s", (Double) v, r[16]), XlsxWriter.TEXT);
          continue;
        }
        s.cell(v, st);
      }
      if ("No".equals(r[11])) {
        outliers++;
      }
      if (!"n/a".equals(r[11])) {
        compared++;
        tot[0] += EquipmentList.nz((Double) r[6]);
        tot[1] += EquipmentList.nz((Double) r[9]);
      }
      tot[2] += EquipmentList.nz((Double) r[12]);
      tot[3] += EquipmentList.nz((Double) r[13]);
      tot[4] += EquipmentList.nz((Double) r[14]);
    }
    s.addRow();
    s.cell("Total (per unit, benchmarked items)", XlsxWriter.TOTAL_TEXT);
    for (int c = 1; c < BENCH_HEADERS.length; c++) {
      Object v = c == 6 ? round(tot[0], 0)
          : c == 9 ? round(tot[1], 0)
              : c == 10 && tot[1] > 0 ? round(tot[0] / tot[1] - 1.0, 3)
                  : c == 12 ? round(tot[2], 0) : c == 13 ? round(tot[3], 0) : c == 14 ? round(tot[4], 0) : (Object) "";
      s.cell(v, c == 10 ? XlsxWriter.DEC2 : XlsxWriter.TOTAL_MONEY);
    }
    s.addRow();
    s.addRow();
    s.cell(String.format(Locale.ROOT, "%d of %d benchmarked items outside the class band; cost method: %s.", outliers,
        compared, list.getCostMethod() == EquipmentList.CostMethod.MEDIAN_OF_METHODS ? "median of methods" : "NeqSim"),
        XlsxWriter.NOTE);
    s.merge(s.rowCount() - 1, 0, s.rowCount() - 1, 10);
  }

  /**
   * Writes the holds register.
   *
   * @param s sheet
   */
  private void holdsSheet(XlsxWriter.Sheet s) {
    s.widths(8, 14, 34, 90).footer(footer());
    s.addRow();
    s.cell("HOLDS REGISTER", XlsxWriter.TITLE).height(22);
    s.addRow();
    s.addRow();
    s.cell("No.", XlsxWriter.HEADER).cell("Tag", XlsxWriter.HEADER).cell("Service", XlsxWriter.HEADER).cell("Hold",
        XlsxWriter.HEADER);
    int n = 0;
    List<EquipmentListItem> all = new ArrayList<EquipmentListItem>(list.getItems());
    all.addAll(list.getValves());
    for (EquipmentListItem item : all) {
      for (String h : item.holds) {
        s.addRow();
        s.cell((double) ++n, XlsxWriter.INT).cell(item.tag, XlsxWriter.TEXT).cell(item.service, XlsxWriter.TEXT).cell(h,
            XlsxWriter.TEXT);
      }
    }
    if (n == 0) {
      s.addRow();
      s.cell("No holds.", XlsxWriter.DEFAULT);
    }
  }

  /**
   * Returns the accuracy range of the estimate class.
   *
   * @return text
   */
  private String accuracy() {
    switch (list.getEstimateClass()) {
    case CLASS_5:
      return "-50% / +100%";
    case CLASS_4:
      return "-30% / +50%";
    case CLASS_3:
      return "-20% / +30%";
    case CLASS_2:
      return "-15% / +20%";
    default:
      return "-10% / +15%";
    }
  }

  // ------------------------------------------------------------------------------------------ html

  /**
   * Returns the printable HTML document.
   *
   * @return HTML
   */
  String toHtml() {
    Map<String, String> doc = list.documentData();
    StringBuilder sb = new StringBuilder();
    sb.append("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>")
        .append(h(doc.get("Title") + " " + doc.get("Document no."))).append("</title>\n<style>\n")
        .append("@page{size:A3 landscape;margin:10mm}\n")
        .append("body{font-family:Arial,Helvetica,sans-serif;font-size:8pt;color:#000;margin:12px}\n")
        .append("h1{font-size:16pt;margin:0 0 4px}h2{font-size:11pt;margin:18px 0 6px;"
            + "border-bottom:1.5px solid #000;padding-bottom:2px}\n")
        .append("table{border-collapse:collapse;width:100%}th,td{border:0.6px solid #000;padding:2px 3px;"
            + "vertical-align:top}\n")
        .append("th{background:#d9d9d9;font-weight:bold;text-align:center}td.n{text-align:right;"
            + "white-space:nowrap}td.c{text-align:center}\n")
        .append("tr.units th{font-weight:normal;font-style:italic;font-size:7pt}tr.area td{background:#f2f2f2;"
            + "font-weight:bold}tr.cat td{font-weight:bold;border-left:none;border-right:none}\n")
        .append("tr.total td{background:#f2f2f2;font-weight:bold}.hold{color:#c00000;font-weight:bold}\n")
        .append("table.tb{width:auto;margin-bottom:8px}table.tb td{padding:3px 8px}table.tb td.k{font-weight:bold;"
            + "background:#f2f2f2}\n")
        .append(".note{font-style:italic;font-size:7.5pt;margin-top:6px}thead{display:table-header-group}"
            + "tr{page-break-inside:avoid}.page{page-break-before:always}\n")
        .append("</style></head><body>\n");
    sb.append("<h1>").append(h(doc.get("Title").toUpperCase(Locale.ROOT))).append("</h1>\n<table class=\"tb\">");
    String[][] block = {{"Project", doc.get("Project"), "Document no.", doc.get("Document no.")},
        {"Plant", doc.get("Plant"), "Revision", doc.get("Revision")},
        {"Status", doc.get("Status"), "Date", doc.get("Date")}};
    for (String[] b : block) {
      sb.append("<tr><td class=\"k\">").append(h(b[0])).append("</td><td>").append(h(b[1]))
          .append("</td><td class=\"k\">").append(h(b[2])).append("</td><td>").append(h(b[3])).append("</td></tr>");
    }
    sb.append("</table>\n<table class=\"tb\"><tr><th>Rev.</th><th>Date</th><th>Reason for issue</th><th>Prepared</th>"
        + "<th>Checked</th><th>Approved</th></tr><tr><td class=\"c\">").append(h(doc.get("Revision")))
        .append("</td><td class=\"c\">").append(h(doc.get("Date"))).append("</td><td>")
        .append(h(doc.get("Reason for issue"))).append("</td><td class=\"c\">").append(h(doc.get("Prepared")))
        .append("</td><td class=\"c\">").append(h(doc.get("Checked"))).append("</td><td class=\"c\">")
        .append(h(doc.get("Approved"))).append("</td></tr></table>\n");

    sb.append("<h2>1 Basis</h2>\n<table><tr><th style=\"width:16%\">Topic</th><th>Basis</th></tr>");
    for (Map.Entry<String, String> e : list.basis().entrySet()) {
      sb.append("<tr><td><b>").append(h(e.getKey())).append("</b></td><td>").append(h(e.getValue()))
          .append("</td></tr>");
    }
    sb.append("</table>\n");

    sb.append("<h2 class=\"page\">2 Equipment list</h2>\n<table><thead><tr>");
    for (Object[] g : GROUPS) {
      sb.append("<th colspan=\"").append(g[1]).append("\">").append(h((String) g[0])).append("</th>");
    }
    sb.append("</tr><tr>");
    for (int c = 0; c < HEADERS.length; c++) {
      String head = HEADERS[c] + (c >= 30 && c <= 32 ? " (" + list.getCurrencyCode() + ")" : "");
      sb.append("<th>").append(h(head)).append("</th>");
    }
    sb.append("</tr><tr class=\"units\">");
    for (String u : UNITS) {
      sb.append("<th>").append(h(u)).append("</th>");
    }
    sb.append("</tr></thead><tbody>\n");
    for (Map.Entry<String, Map<Category, List<EquipmentListItem>>> area : grouped(list.getItems()).entrySet()) {
      sb.append("<tr class=\"area\"><td colspan=\"").append(HEADERS.length).append("\">Area ").append(h(area.getKey()))
          .append("</td></tr>\n");
      for (Map.Entry<Category, List<EquipmentListItem>> cat : area.getValue().entrySet()) {
        sb.append("<tr class=\"cat\"><td colspan=\"").append(HEADERS.length).append("\">")
            .append(h(cat.getKey().getHeading())).append("</td></tr>\n");
        for (EquipmentListItem item : cat.getValue()) {
          sb.append("<tr>");
          Object[] values = row(item);
          for (int c = 0; c < values.length; c++) {
            sb.append(cellHtml(values[c], c, c == values.length - 1 && !item.holds.isEmpty()));
          }
          sb.append("</tr>\n");
        }
      }
    }
    Map<String, Object> totals = list.totals();
    sb.append("<tr class=\"total\">");
    for (int c = 0; c < HEADERS.length; c++) {
      Object v = "";
      if (c == 0) {
        v = "TOTAL";
      } else if (c == 4) {
        v = ((Number) totals.get("installedUnits")).doubleValue();
      } else if (c == 23) {
        v = totals.get("installedDriverPower_kW");
      } else if (c == 27) {
        v = totals.get("dryWeight_t");
      } else if (c == 31) {
        v = totals.get("purchasedEquipmentCost");
      } else if (c == 32) {
        v = totals.get("bareModuleCost");
      } else if (c == 33) {
        v = totals.get("installationManHours");
      }
      sb.append(cellHtml(v, c, false));
    }
    sb.append("</tr></tbody></table>\n<p class=\"note\">Installed cost = bare-module cost; bulks, indirects and "
        + "contingency excluded. HOLD = to be confirmed. PEC purchased equipment cost; MDMT minimum design metal "
        + "temperature; FV full vacuum; ATM atmospheric; PP personnel protection; CC cold conservation; CS carbon "
        + "steel; LTCS low-temperature carbon steel.</p>\n");

    sb.append("<h2 class=\"page\">3 Valves (bulk items)</h2>\n<table><thead><tr><th>Tag</th><th>Service</th>"
        + "<th>Type</th><th>Fluid</th><th>Max. op. press. barg</th><th>Max. op. temp. C</th><th>Design press. barg"
        + "</th><th>Design temp. C</th><th>Material</th><th>Size (est.)</th><th>Key data</th><th>PEC each (")
        .append(h(list.getCurrencyCode()))
        .append(")</th><th>Design code</th><th>Holds and remarks</th></tr></thead>" + "<tbody>\n");
    for (EquipmentListItem v : list.getValves()) {
      sb.append("<tr><td>").append(h(v.tag)).append("</td><td>").append(h(v.service)).append("</td><td>")
          .append(h(v.equipmentType)).append("</td><td>").append(h(v.fluid)).append("</td>")
          .append(cellHtml(round(v.operatingPressureBarg, 1), 8, false))
          .append(cellHtml(round(v.operatingTemperatureMaxC, 0), 9, false))
          .append(cellHtml(v.designPressureBarg, 11, false)).append(cellHtml(v.designTemperatureMaxC, 13, false))
          .append("<td>").append(h(v.material)).append("</td><td>").append(h(v.size)).append("</td><td>")
          .append(h(v.keyData)).append("</td>").append(cellHtml(round(v.purchasedCostEach, 0), 30, false))
          .append("<td>").append(h(v.designCode)).append("</td>")
          .append(cellHtml(holdsAndRemarks(v), 36, !v.holds.isEmpty())).append("</tr>\n");
    }
    sb.append("</tbody></table>\n");

    sb.append("<h2 class=\"page\">4 Cost summary - major equipment</h2>\n<p>AACE ")
        .append(h(list.getEstimateClass().name().replace('_', ' '))).append(" (").append(h(accuracy()))
        .append("). Currency ").append(h(list.getCurrencyCode())).append(". Valves and bulks excluded.</p>\n");
    for (int pass = 0; pass < 2; pass++) {
      sb.append("<table style=\"width:70%;margin-bottom:12px\"><tr><th>").append(pass == 0 ? "Category" : "Area")
          .append("</th><th>Installed units</th><th>Dry weight (t)</th><th>Driver power (kW)</th><th>PEC</th>"
              + "<th>Installed cost</th><th>Man-hours</th><th>Share</th></tr>");
      List<Object[]> rows = summary(pass == 1);
      double[] sum = new double[6];
      for (Object[] r : rows) {
        double[] v = (double[]) r[1];
        for (int k = 0; k < 6; k++) {
          sum[k] += v[k];
        }
      }
      for (Object[] r : rows) {
        double[] v = (double[]) r[1];
        sb.append("<tr><td>").append(h((String) r[0])).append("</td>").append(num(v[0], 0)).append(num(v[1], 1))
            .append(num(v[2], 0)).append(num(v[3], 0)).append(num(v[4], 0)).append(num(v[5], 0))
            .append(
                sum[4] > 0 ? "<td class=\"n\">" + String.format(Locale.ROOT, "%.1f%%", 100 * v[4] / sum[4]) + "</td>"
                    : "<td></td>")
            .append("</tr>");
      }
      sb.append("<tr class=\"total\"><td>Total</td>").append(num(sum[0], 0)).append(num(sum[1], 1))
          .append(num(sum[2], 0)).append(num(sum[3], 0)).append(num(sum[4], 0)).append(num(sum[5], 0))
          .append("<td class=\"n\">100%</td></tr></table>\n");
    }

    sb.append("<h2 class=\"page\">5 Cost benchmark</h2>\n<p>Purchased cost of carbon-steel equipment at design "
        + "pressure, FOB, with driver (").append(h(list.getCurrencyCode()))
        .append("). NeqSim: Turton et al. "
            + "correlations with Turton vessel pressure factor; Towler &amp; Sinnott (2013) Table 7.2; Seider et al. "
            + "(2016) Section 16.5. (ext.) = outside the correlation range. Class band = within -30%/+50% of the "
            + "median.</p>\n<table><thead><tr>");
    for (String head : BENCH_HEADERS) {
      sb.append("<th>").append(h(head)).append("</th>");
    }
    sb.append("</tr></thead><tbody>\n");
    for (Object[] r : benchmarkRows()) {
      sb.append("<tr>");
      for (int c = 0; c < BENCH_HEADERS.length; c++) {
        Object v = r[c];
        if (c == 10 && v instanceof Double && !Double.isNaN((Double) v)) {
          sb.append("<td class=\"n\">").append(String.format(Locale.ROOT, "%+.0f%%", 100 * (Double) v)).append("</td>");
        } else if (v instanceof Double) {
          String note = c == 7 ? (String) r[15] : c == 8 ? (String) r[16] : "";
          sb.append(Double.isNaN((Double) v) ? "<td></td>"
              : "<td class=\"n\">"
                  + String.format(Locale.ROOT, c == 4 ? "%,.1f" : "%,.0f", (Double) v).replace(",", "&#8201;") + h(note)
                  + "</td>");
        } else {
          String text = v == null ? "" : v.toString();
          sb.append("No".equals(text) && c == 11 ? "<td class=\"c\"><span class=\"hold\">No</span></td>"
              : "<td" + (c == 11 ? " class=\"c\"" : "") + ">" + h(text) + "</td>");
        }
      }
      sb.append("</tr>\n");
    }
    sb.append("</tbody></table>\n");

    sb.append("<h2>6 Holds</h2>\n<table style=\"width:70%\"><tr><th>No.</th><th>Tag</th><th>Service</th><th>Hold</th>"
        + "</tr>");
    int n = 0;
    List<EquipmentListItem> all = new ArrayList<EquipmentListItem>(list.getItems());
    all.addAll(list.getValves());
    for (EquipmentListItem item : all) {
      for (String hold : item.holds) {
        sb.append("<tr><td class=\"c\">").append(++n).append("</td><td>").append(h(item.tag)).append("</td><td>")
            .append(h(item.service)).append("</td><td>").append(h(hold)).append("</td></tr>");
      }
    }
    if (n == 0) {
      sb.append("<tr><td colspan=\"4\">No holds.</td></tr>");
    }
    sb.append("</table>\n<p class=\"note\">").append(h(footer()))
        .append(" - generated from a NeqSim process simulation.</p>\n</body></html>\n");
    return sb.toString();
  }

  /**
   * Returns an HTML table cell for a value of an equipment column.
   *
   * @param value String or number
   * @param col column index (formats numbers)
   * @param hold true to mark as hold
   * @return cell HTML
   */
  private static String cellHtml(Object value, int col, boolean hold) {
    if (value instanceof Number) {
      double v = ((Number) value).doubleValue();
      if (Double.isNaN(v) || Double.isInfinite(v)) {
        return "<td></td>";
      }
      int decimals = style(col) == XlsxWriter.DEC1 ? 1 : 0;
      return num(v, decimals);
    }
    String text = value == null ? "" : value.toString();
    String cls = col == 12 || col == 17 ? " class=\"c\"" : "";
    if (hold) {
      return "<td" + cls + "><span class=\"hold\">" + h(text) + "</span></td>";
    }
    return "<td" + cls + ">" + h(text) + "</td>";
  }

  /**
   * Returns a right-aligned number cell with thousands separators.
   *
   * @param v value
   * @param decimals decimals
   * @return cell HTML
   */
  private static String num(double v, int decimals) {
    if (Double.isNaN(v)) {
      return "<td></td>";
    }
    return "<td class=\"n\">" + String.format(Locale.ROOT, "%,." + decimals + "f", v).replace(",", "&#8201;") + "</td>";
  }

  /**
   * Escapes text for HTML.
   *
   * @param text text
   * @return escaped text
   */
  private static String h(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  // ------------------------------------------------------------------------------------------ csv

  /**
   * Returns the equipment and valve items as CSV with a units row.
   *
   * @return CSV
   */
  String toCsv() {
    StringBuilder sb = new StringBuilder();
    sb.append("Area,Category");
    for (int c = 0; c < HEADERS.length; c++) {
      String unit = UNITS[c].isEmpty() ? "" : " [" + UNITS[c] + "]";
      if (c >= 30 && c <= 32) {
        unit = " [" + list.getCurrencyCode() + "]";
      }
      sb.append(',').append(csv(HEADERS[c] + unit));
    }
    sb.append('\n');
    List<EquipmentListItem> all = new ArrayList<EquipmentListItem>(list.getItems());
    all.addAll(list.getValves());
    for (EquipmentListItem item : all) {
      sb.append(csv(item.areaNumber + " - " + item.area)).append(',').append(csv(item.category.getHeading()));
      for (Object v : row(item)) {
        sb.append(',');
        if (v instanceof Number) {
          double d = ((Number) v).doubleValue();
          if (!Double.isNaN(d) && !Double.isInfinite(d)) {
            sb.append(d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d));
          }
        } else {
          sb.append(csv(v == null ? "" : v.toString()));
        }
      }
      sb.append('\n');
    }
    return sb.toString();
  }

  /**
   * Quotes a CSV field when needed.
   *
   * @param text text
   * @return field
   */
  private static String csv(String text) {
    if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
      return "\"" + text.replace("\"", "\"\"") + "\"";
    }
    return text;
  }
}
