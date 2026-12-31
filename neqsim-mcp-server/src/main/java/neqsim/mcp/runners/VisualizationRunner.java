package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.SvgChart;
import neqsim.util.NeqSimVersion;

/**
 * Generates inline visual content (SVG charts, Mermaid diagrams, HTML tables) that can be rendered directly in chat
 * interfaces supporting rich content.
 *
 * <p>
 * Output types:
 * <ul>
 * <li>Phase envelope SVG — PT diagram with phase boundaries</li>
 * <li>Process flowsheet — Mermaid diagram of equipment connections</li>
 * <li>Compressor map SVG — performance curves with operating point</li>
 * <li>Property comparison — styled HTML table comparing multi-case results</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class VisualizationRunner {

  /** Shared Gson mapper used to parse visualization inputs and serialize rendered output. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private VisualizationRunner() {
  }

  /**
   * Main entry point for visualization generation.
   *
   * @param json JSON with visualization type and data
   * @return JSON with rendered content (SVG, Mermaid, HTML)
   */
  public static String run(String json) {
    try {
      JsonObject input = JsonParser.parseString(json).getAsJsonObject();
      String type = input.has("type") ? input.get("type").getAsString() : "";

      switch (type) {
      case "phaseEnvelope":
        return generatePhaseEnvelopeSVG(input);
      case "flowsheet":
      case "flowsheetDiagram":
        return generateFlowsheetDiagram(input);
      case "compressorMap":
        return generateCompressorMapSVG(input);
      case "propertyTable":
      case "styledTable":
      case "table":
        return generateStyledTable(input);
      case "barChart":
        return generateBarChartSVG(input);
      case "pieChart":
        return generatePieChartSVG(input);
      case "lineChart":
        return generateLineChartSVG(input);
      default:
        return errorJson("Unknown visualization type: " + type
            + ". Use: phaseEnvelope, flowsheet (alias flowsheetDiagram), compressorMap, "
            + "propertyTable (aliases styledTable and table), barChart, pieChart, lineChart");
      }
    } catch (Exception e) {
      return errorJson("Visualization failed: " + e.getMessage());
    }
  }

  /**
   * Generates an SVG phase envelope (PT diagram) from the same calculation as the phase envelope tool.
   *
   * @param input JSON with components and model, and optional title, points and limits
   * @return JSON with SVG string, data points and critical points
   */
  private static String generatePhaseEnvelopeSVG(JsonObject input) {
    JsonObject reply = JsonParser.parseString(PhaseEnvelopeRunner.run(input.toString())).getAsJsonObject();
    if (!"success".equals(reply.get("status").getAsString())) {
      return errorJson("Phase envelope calculation failed: " + reply.get("message").getAsString());
    }
    JsonObject data = reply.getAsJsonObject("data");
    JsonArray envelope = data.getAsJsonArray("envelope");
    if (envelope.size() < 3) {
      return errorJson("Not enough valid phase envelope points");
    }
    String model = data.get("model").getAsString();
    SvgChart chart = new SvgChart(text(input, "title", "Phase envelope, " + model), "Temperature (°C)",
        "Pressure (bara)");
    addBranch(chart, "Dew point", "dew", envelope);
    addBranch(chart, "Bubble point", "bubble", envelope);
    JsonObject extremes = data.has("criticalPoints") ? data.getAsJsonObject("criticalPoints") : new JsonObject();
    String[][] names = {{"criticalPoint", "Critical point"}, {"cricondenbar", "Cricondenbar"},
        {"cricondentherm", "Cricondentherm"}};
    for (String[] name : names) {
      if (extremes.has(name[0])) {
        JsonObject point = extremes.getAsJsonObject(name[0]);
        double temperature = point.get("temperature_C").getAsDouble();
        double pressure = point.get("pressure_bara").getAsDouble();
        chart.addPoint(String.format(Locale.US, "%s %.1f °C, %.1f bara", name[1], temperature, pressure), temperature,
            pressure);
      }
    }
    addPointsAndLimits(chart, input);
    chart.setFooter(rendererFooter("Calculated with " + model));

    JsonObject response = chartResponse(chart, "phaseEnvelope");
    response.add("chartProvenance", chartProvenance("phaseEnvelopeCalculation", model));
    response.add("dataPoints", envelope);
    response.addProperty("pointCount", envelope.size());
    response.add("criticalPoints", extremes);
    response.add("feed", data.get("feed"));
    return GSON.toJson(response);
  }

  /**
   * Adds one branch of the phase envelope.
   *
   * @param chart chart to extend
   * @param name name in the legend
   * @param branch branch name of the points
   * @param envelope calculated points
   */
  private static void addBranch(SvgChart chart, String name, String branch, JsonArray envelope) {
    List<double[]> values = new ArrayList<double[]>();
    for (JsonElement element : envelope) {
      JsonObject point = element.getAsJsonObject();
      if (branch.equals(point.get("branch").getAsString())) {
        values.add(new double[] {point.get("temperature_C").getAsDouble(), point.get("pressure_bara").getAsDouble()});
      }
    }
    chart.addLine(name, column(values, 0), column(values, 1));
  }

  /**
   * Reads one column.
   *
   * @param rows rows of values
   * @param index column number
   * @return values of the column
   */
  private static double[] column(List<double[]> rows, int index) {
    double[] values = new double[rows.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = rows.get(i)[index];
    }
    return values;
  }

  /**
   * Adds the operating points and limits of the user.
   *
   * @param chart chart to extend
   * @param input JSON with optional "points" (label, x, y) and "limits" (label, axis, value)
   */
  private static void addPointsAndLimits(SvgChart chart, JsonObject input) {
    if (input.has("points")) {
      for (JsonElement element : input.getAsJsonArray("points")) {
        JsonObject point = element.getAsJsonObject();
        chart.addPoint(text(point, "label", "Point"), required(point, "x"), required(point, "y"));
      }
    }
    if (input.has("limits")) {
      for (JsonElement element : input.getAsJsonArray("limits")) {
        JsonObject limit = element.getAsJsonObject();
        chart.addLimit(text(limit, "label", "Limit"), text(limit, "axis", "y"), required(limit, "value"));
      }
    }
  }

  /**
   * Reads a text.
   *
   * @param input JSON object
   * @param field field name
   * @param defaultValue value when the field is missing
   * @return text
   */
  private static String text(JsonObject input, String field, String defaultValue) {
    return input.has(field) ? input.get(field).getAsString() : defaultValue;
  }

  /**
   * Reads a finite number that must be given.
   *
   * @param input JSON object
   * @param field field name
   * @return number
   */
  private static double required(JsonObject input, String field) {
    if (!input.has(field)) {
      throw new IllegalArgumentException("'" + field + "' is missing in " + input);
    }
    double value = input.get(field).getAsDouble();
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("'" + field + "' must be a finite number");
    }
    return value;
  }

  /**
   * Reads an array of numbers.
   *
   * @param array JSON array
   * @return numbers
   */
  private static double[] numbers(JsonArray array) {
    double[] values = new double[array.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = array.get(i).isJsonNull() ? Double.NaN : array.get(i).getAsDouble();
    }
    return values;
  }

  /**
   * Makes the reply for a chart.
   *
   * @param chart finished chart
   * @param type visualization type
   * @return reply with the SVG text
   */
  private static JsonObject chartResponse(SvgChart chart, String type) {
    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.addProperty("visualizationType", type);
    response.addProperty("svg", chart.toSvg());
    response.addProperty("mimeType", "image/svg+xml");
    response.add("chartData", chart.toChartData());
    response.add("chartProvenance", chartProvenance("callerSupplied", null));
    return response;
  }

  /**
   * Identifies the renderer and distinguishes calculated values from caller-supplied data.
   *
   * @param source origin of plotted values
   * @param calculatedModel actual calculation model, or null for supplied data
   * @return chart-specific provenance (not an engineering quality verdict)
   */
  private static JsonObject chartProvenance(String source, String calculatedModel) {
    JsonObject provenance = new JsonObject();
    provenance.addProperty("dataOrigin", source);
    provenance.addProperty("rendererNeqSimVersion", NeqSimVersion.get());
    if (calculatedModel != null) {
      provenance.addProperty("calculationModel", calculatedModel);
    }
    return provenance;
  }

  /**
   * Adds the running renderer version while retaining supplied footer text.
   *
   * @param details optional additional footer
   * @return version and details
   */
  private static String rendererFooter(String details) {
    return (details.isBlank() ? "" : details + " | ") + "Rendered by NeqSim " + NeqSimVersion.get();
  }

  /**
   * Returns the category values used to draw a bar or pie chart.
   *
   * @param title chart title
   * @param yLabel unit-bearing value label
   * @param labels category names
   * @param values plotted values
   * @return data for client-side plotting
   */
  private static JsonObject categoryData(String title, String yLabel, JsonArray labels, List<Double> values) {
    JsonObject data = new JsonObject();
    data.addProperty("kind", "category");
    data.addProperty("title", title);
    data.addProperty("valueLabel", yLabel);
    data.add("labels", labels.deepCopy());
    data.add("values", GSON.toJsonTree(values));
    return data;
  }

  /**
   * Generates a Mermaid flowsheet diagram from process simulation results.
   *
   * @param input JSON with equipment list and connections
   * @return JSON with Mermaid diagram string
   */
  private static String generateFlowsheetDiagram(JsonObject input) {
    String title = text(input, "title", "Process Flowsheet");
    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.addProperty("visualizationType", "flowsheet");
    response.addProperty("title", title);

    JsonElement equipmentElement = input.get("equipment");
    if (equipmentElement == null || !equipmentElement.isJsonArray() || equipmentElement.getAsJsonArray().isEmpty()) {
      String message = "Provide a non-empty 'equipment' array with name and type. "
          + "The 'process' definition is not an equipment list.";
      JsonArray warnings = new JsonArray();
      warnings.add(message);
      response.add("warnings", warnings);
      response.add("qualityGate", ApiEnvelope.qualityGate("warning", message, true));
      return GSON.toJson(response);
    }

    StringBuilder mermaid = new StringBuilder("graph LR\n");
    JsonArray equipment = equipmentElement.getAsJsonArray();
    Map<String, String> ids = new LinkedHashMap<>();
    String previous = null;
    for (int i = 0; i < equipment.size(); i++) {
      JsonObject eq = equipment.get(i).getAsJsonObject();
      String name = text(eq, "name", "Unit" + i);
      if (name.isBlank() || ids.containsKey(name)) {
        return errorJson("Equipment names must be non-blank and unique (equipment index " + i + ")");
      }
      String id = "n" + i;
      ids.put(name, id);
      String type = text(eq, "type", "Equipment");
      mermaid.append("    ").append(id).append(getEquipmentShape(type).replace("NAME", mermaidLabel(name)))
          .append("\n");
      if ("Stream".equalsIgnoreCase(type)) {
        mermaid.append("    style ").append(id).append(" fill:#e3f2fd,stroke:#1976D2\n");
      }
      if (!input.has("connections") && previous != null) {
        mermaid.append("    ").append(previous).append(" --> ").append(id).append("\n");
      }
      previous = id;
    }

    if (input.has("connections")) {
      if (!input.get("connections").isJsonArray()) {
        return errorJson("'connections' must be an array of from/to objects");
      }
      JsonArray connections = input.getAsJsonArray("connections");
      for (int i = 0; i < connections.size(); i++) {
        JsonObject conn = connections.get(i).getAsJsonObject();
        String from = ids.get(text(conn, "from", ""));
        String to = ids.get(text(conn, "to", ""));
        if (from == null || to == null) {
          return errorJson("Connection " + i + " must reference declared equipment names in 'from' and 'to'");
        }
        String label = text(conn, "label", "");
        mermaid.append("    ").append(from).append(" -->");
        if (!label.isBlank()) {
          mermaid.append("|").append(mermaidLabel(label)).append("|");
        }
        mermaid.append(" ").append(to).append("\n");
      }
    }

    response.addProperty("mermaid", mermaid.toString());
    response.addProperty("mimeType", "text/x-mermaid");
    response.addProperty("renderHint", "Render this Mermaid diagram in a Mermaid-capable viewer");
    return GSON.toJson(response);
  }

  /**
   * Quotes label text and uses Mermaid entities for characters with special meaning.
   *
   * @param label equipment or connection label
   * @return quoted Mermaid label
   */
  private static String mermaidLabel(String label) {
    String escaped = label.replace("#", "#35;").replace("\"", "#quot;").replace("|", "#124;").replace("<", "#60;")
        .replace(">", "#62;").replace("&", "#38;").replace("`", "#96;").replaceAll("\\R", " ");
    return "\"" + escaped + "\"";
  }

  /**
   * Reads the names of a bar or pie chart.
   *
   * @param input JSON with labels, or categories, which is another name for them
   * @return names, empty when not given
   */
  private static JsonArray labels(JsonObject input) {
    String field = input.has("labels") ? "labels" : "categories";
    return input.has(field) ? input.getAsJsonArray(field) : new JsonArray();
  }

  /**
   * Generates an SVG bar chart for comparing values.
   *
   * @param input JSON with labels and values
   * @return JSON with SVG string
   */
  private static String generateBarChartSVG(JsonObject input) {
    String title = input.has("title") ? input.get("title").getAsString() : "Comparison Chart";
    String yLabel = input.has("yLabel") ? input.get("yLabel").getAsString() : "Value";

    JsonArray labels = labels(input);
    JsonArray values = input.has("values") ? input.getAsJsonArray("values") : new JsonArray();

    if (labels.size() == 0 || values.size() == 0) {
      return errorJson("Provide 'labels' and 'values' arrays for bar chart");
    }
    if (labels.size() != values.size()) {
      return errorJson("Bar chart 'labels' and 'values' arrays must have the same length");
    }

    int n = labels.size();
    List<Double> vals = new ArrayList<Double>();
    double lowest = 0.0;
    double highest = 0.0;
    for (int i = 0; i < n; i++) {
      double v = values.get(i).getAsDouble();
      if (!Double.isFinite(v)) {
        return errorJson("Bar chart values must be finite numbers");
      }
      vals.add(v);
      lowest = Math.min(lowest, v);
      highest = Math.max(highest, v);
    }
    double[] ticks = SvgChart.ticks(new double[] {lowest, highest});
    double axisMin = ticks[0];
    double axisSpan = ticks[ticks.length - 1] - axisMin;

    int longest = 0;
    for (JsonElement label : labels) {
      longest = Math.max(longest, label.getAsString().length());
    }
    int barPitch = Math.max(70, Math.min(180, 6 * longest + 14));
    int left = 80;
    int top = 45;
    int plotH = 260;
    int width = Math.max(360, left + 20 + n * barPitch + 20);
    int height = top + plotH + 65;
    double zero = top + plotH - (0.0 - axisMin) / axisSpan * plotH;

    StringBuilder svg = new StringBuilder();
    svg.append("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ").append(width).append(' ').append(height);
    svg.append("' width='").append(width).append("' height='").append(height);
    svg.append("' font-family='Arial, sans-serif'>\n<rect width='100%' height='100%' fill='white'/>\n");
    svg.append("<text x='").append(width / 2).append("' y='24' text-anchor='middle' font-size='15'>");
    svg.append(escapeXml(title)).append("</text>\n");
    svg.append("<text x='18' y='").append(top + plotH / 2).append("' text-anchor='middle' font-size='12' ");
    svg.append("transform='rotate(-90,18,").append(top + plotH / 2).append(")'>");
    svg.append(escapeXml(yLabel)).append("</text>\n");
    for (double tick : ticks) {
      double y = top + plotH - (tick - axisMin) / axisSpan * plotH;
      svg.append(
          String.format(Locale.US,
              "<line x1='%d' y1='%.1f' x2='%d' y2='%.1f' stroke='#dddddd'/>%n<text x='%d' y='%.1f' text-anchor='end' "
                  + "font-size='11'>%s</text>%n",
              left, y, width - 20, y, left - 6, y + 4, SvgChart.format(tick, ticks)));
    }
    for (int i = 0; i < n; i++) {
      double v = vals.get(i);
      double end = top + plotH - (v - axisMin) / axisSpan * plotH;
      double centre = left + 20 + (i + 0.5) * barPitch;
      double barWidth = Math.min(50.0, barPitch - 20.0);
      svg.append(
          String.format(Locale.US, "<rect class='bar' x='%.1f' y='%.1f' width='%.1f' height='%.1f' fill='#0072B2'/>%n",
              centre - barWidth / 2, Math.min(zero, end), barWidth, Math.abs(zero - end)));
      svg.append(String.format(Locale.US, "<text x='%.1f' y='%.1f' text-anchor='middle' font-size='11'>%s</text>%n",
          centre, v < 0.0 ? end + 13 : end - 5, escapeXml(values.get(i).getAsString())));
      svg.append(String.format(Locale.US, "<text x='%.1f' y='%d' text-anchor='middle' font-size='11'>%s</text>%n",
          centre, top + plotH + 30, escapeXml(labels.get(i).getAsString())));
    }
    svg.append(String.format(Locale.US, "<line x1='%d' y1='%.1f' x2='%d' y2='%.1f' stroke='black'/>%n", left, zero,
        width - 20, zero));
    svg.append(String.format(Locale.US, "<line x1='%d' y1='%d' x2='%d' y2='%d' stroke='black'/>%n", left, top, left,
        top + plotH));

    appendRendererFooter(svg, width, height);
    svg.append("</svg>");

    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.addProperty("visualizationType", "barChart");
    response.add("chartData", categoryData(title, yLabel, labels, vals));
    response.add("chartProvenance", chartProvenance("callerSupplied", null));
    response.addProperty("svg", svg.toString());
    response.addProperty("mimeType", "image/svg+xml");
    return GSON.toJson(response);
  }

  /**
   * Generates a compressor map. With speeds, flows and heads (also as "compressorChart" of a process definition) it
   * draws the speed lines, the surge line and the stonewall line. Without them it needs the operating point.
   *
   * @param input JSON with chart data, operating point or both
   * @return JSON with SVG
   */
  private static String generateCompressorMapSVG(JsonObject input) {
    JsonObject map = input.has("compressorChart") ? input.getAsJsonObject("compressorChart") : input;
    boolean curves = map.has("flows") && map.has("heads");
    boolean pressures = input.has("pressureRatio") || input.has("inletPressure") && input.has("outletPressure");
    if (!curves && !(input.has("inletFlow") && pressures)) {
      return errorJson("compressorMap needs data: 'speeds', 'flows' and 'heads' (one list per speed, also inside "
          + "'compressorChart'), or 'inletFlow' and 'pressureRatio' of the operating point");
    }
    String title = text(input, "title", "Compressor map");
    SvgChart chart;
    List<String> notShown = new ArrayList<String>();
    if (curves) {
      chart = new SvgChart(title, "Inlet flow (Am3/hr)", "Polytropic head (" + text(map, "headUnit", "kJ/kg") + ")");
      JsonArray speeds = map.has("speeds") ? map.getAsJsonArray("speeds") : new JsonArray();
      JsonArray flows = map.getAsJsonArray("flows");
      JsonArray heads = map.getAsJsonArray("heads");
      if (flows.size() == 0 || flows.size() != heads.size() || flows.size() != speeds.size()) {
        return errorJson("compressorMap needs one list of flows and one of heads for each speed, but has "
            + speeds.size() + " speeds, " + flows.size() + " flows and " + heads.size() + " heads");
      }
      for (int i = 0; i < flows.size(); i++) {
        chart.addLine(speeds.get(i).getAsString() + " rpm", numbers(flows.get(i).getAsJsonArray()),
            numbers(heads.get(i).getAsJsonArray()));
      }
      addBoundary(chart, "Surge line", map, "surgeCurve");
      addBoundary(chart, "Stonewall", map, "stoneWallCurve");
      if (input.has("inletFlow") && input.has("polytropicHead")) {
        chart.addPoint("Operating point", required(input, "inletFlow"), required(input, "polytropicHead"));
      } else if (input.has("inletFlow")) {
        notShown.add("The operating point is not drawn, because polytropicHead is not given");
      }
    } else {
      double ratio = input.has("pressureRatio") ? required(input, "pressureRatio")
          : required(input, "outletPressure") / required(input, "inletPressure");
      chart = new SvgChart(title, "Inlet flow (Am3/hr)", "Pressure ratio");
      chart.addPoint("Operating point", required(input, "inletFlow"), ratio);
      notShown.add("Speed lines are not drawn, because speeds, flows and heads are not given");
    }
    if (input.has("surgeFlow")) {
      chart.addLimit("Surge", "x", required(input, "surgeFlow"));
    }
    if (input.has("stonewallFlow")) {
      chart.addLimit("Stonewall", "x", required(input, "stonewallFlow"));
    }
    addPointsAndLimits(chart, input);
    StringBuilder operating = new StringBuilder();
    if (input.has("efficiency")) {
      operating.append(String.format(Locale.US, "Efficiency %.1f %%  ", 100.0 * required(input, "efficiency")));
    }
    if (input.has("power_kW")) {
      operating.append(String.format(Locale.US, "Power %.0f kW", required(input, "power_kW")));
    }
    chart.setFooter(rendererFooter(operating.toString().trim()));
    JsonObject response = chartResponse(chart, "compressorMap");
    if (!notShown.isEmpty()) {
      response.add("warnings", GSON.toJsonTree(notShown));
    }
    return GSON.toJson(response);
  }

  /**
   * Adds the surge line or the stonewall line of a compressor map.
   *
   * @param chart chart to extend
   * @param name name in the legend
   * @param map compressor map data
   * @param field name of the curve in the data
   */
  private static void addBoundary(SvgChart chart, String name, JsonObject map, String field) {
    if (map.has(field) && map.get(field).isJsonObject()) {
      JsonObject curve = map.getAsJsonObject(field);
      if (curve.has("flow") && curve.has("head") && curve.getAsJsonArray("flow").size() > 1) {
        chart.addLine(name, numbers(curve.getAsJsonArray("flow")), numbers(curve.getAsJsonArray("head")));
      }
    }
  }

  /**
   * Generates a styled HTML table for property comparisons.
   *
   * @param input JSON with headers and rows
   * @return JSON with HTML table string
   */
  private static String generateStyledTable(JsonObject input) {
    String title = input.has("title") ? input.get("title").getAsString()
        : input.has("caption") ? input.get("caption").getAsString() : "Results Table";
    JsonArray headers = input.has("headers") ? input.getAsJsonArray("headers") : new JsonArray();
    JsonArray rows = input.has("rows") ? input.getAsJsonArray("rows") : new JsonArray();

    StringBuilder html = new StringBuilder();
    html.append("<table style='border-collapse:collapse;width:100%;font-family:sans-serif;");
    html.append("font-size:13px;'>\n");
    html.append("<caption style='font-weight:bold;font-size:14px;padding:8px;'>");
    html.append(escapeHtml(title)).append("</caption>\n");

    // Header row
    html.append("<tr style='background:#1976D2;color:white;'>\n");
    for (int i = 0; i < headers.size(); i++) {
      html.append("  <th style='padding:8px 12px;text-align:left;border:1px solid #ddd;'>");
      html.append(escapeHtml(headers.get(i).getAsString()));
      html.append("</th>\n");
    }
    html.append("</tr>\n");

    // Data rows
    for (int r = 0; r < rows.size(); r++) {
      JsonArray row = rows.get(r).getAsJsonArray();
      String bg = r % 2 == 0 ? "#f5f5f5" : "white";
      html.append("<tr style='background:").append(bg).append(";'>\n");
      for (int c = 0; c < row.size(); c++) {
        html.append("  <td style='padding:6px 12px;border:1px solid #ddd;'>");
        html.append(escapeHtml(row.get(c).getAsString()));
        html.append("</td>\n");
      }
      html.append("</tr>\n");
    }
    html.append("</table>");

    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.addProperty("visualizationType", "propertyTable");
    response.addProperty("html", html.toString());
    response.addProperty("mimeType", "text/html");
    return GSON.toJson(response);
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Helpers
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Maps equipment type to Mermaid shape syntax.
   *
   * @param type the equipment type
   * @return the Mermaid shape string with NAME placeholder
   */
  private static String getEquipmentShape(String type) {
    String lower = type != null ? type.toLowerCase(Locale.ROOT) : "";
    if (lower.contains("stream") || lower.contains("feed")) {
      return "([NAME])";
    }
    if (lower.contains("separator") || lower.contains("vessel")) {
      return "{{NAME}}";
    }
    if (lower.contains("compressor")) {
      return ">NAME]";
    }
    if (lower.contains("valve") || lower.contains("throttl")) {
      return "{NAME}";
    }
    if (lower.contains("heat") || lower.contains("cooler") || lower.contains("heater")) {
      return "[[NAME]]";
    }
    if (lower.contains("mixer")) {
      return "((NAME))";
    }
    if (lower.contains("splitter")) {
      return "((NAME))";
    }
    if (lower.contains("column") || lower.contains("distill")) {
      return "[/NAME\\]";
    }
    return "[NAME]";
  }

  /**
   * Escapes XML special characters.
   *
   * @param text the text to escape
   * @return escaped text
   */
  private static String escapeXml(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;").replace("\"",
        "&quot;");
  }

  /**
   * Escapes HTML special characters.
   *
   * @param text the text to escape
   * @return escaped text
   */
  private static String escapeHtml(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  /**
   * Creates a standard error JSON response.
   *
   * @param message the error message
   * @return the JSON string
   */
  private static String errorJson(String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    error.addProperty("message", message);
    return GSON.toJson(error);
  }

  /**
   * Generates an SVG pie chart showing proportions.
   *
   * @param input JSON with categories and values arrays
   * @return JSON with SVG string
   */
  private static String generatePieChartSVG(JsonObject input) {
    String title = input.has("title") ? input.get("title").getAsString() : "Pie Chart";
    JsonArray categories = labels(input);
    JsonArray values = input.has("values") ? input.getAsJsonArray("values") : new JsonArray();

    if (categories.size() == 0 || values.size() == 0) {
      return errorJson("Provide 'categories' and 'values' arrays for pie chart");
    }
    if (categories.size() != values.size()) {
      return errorJson("Pie chart 'categories' and 'values' arrays must have the same length");
    }

    int n = categories.size();
    double total = 0;
    List<Double> vals = new ArrayList<Double>();
    for (int i = 0; i < n; i++) {
      double v = values.get(i).getAsDouble();
      if (!Double.isFinite(v) || v < 0.0) {
        return errorJson("Pie chart values must be finite and non-negative");
      }
      vals.add(v);
      total += v;
    }
    if (!Double.isFinite(total) || total <= 0.0) {
      return errorJson("Pie chart needs a finite positive total");
    }

    int width = 460;
    for (JsonElement category : categories) {
      width = Math.max(width, 350 + 7 * category.getAsString().length() + 60);
    }
    int height = Math.max(340, 90 + n * 22);
    int cx = 160;
    int cy = 170;
    int r = 120;

    String[] colors = {"#2196F3", "#4CAF50", "#FF9800", "#E91E63", "#9C27B0", "#00BCD4", "#795548", "#607D8B"};

    StringBuilder svg = new StringBuilder();
    svg.append("<svg xmlns='http://www.w3.org/2000/svg' ");
    svg.append("viewBox='0 0 ").append(width).append(' ').append(height).append("' width='").append(width)
        .append("' height='").append(height).append("' font-family='Arial, sans-serif'>\n");
    svg.append("<rect width='100%' height='100%' fill='white'/>\n");

    // Title
    svg.append("<text x='").append(width / 2).append("' y='25' ");
    svg.append("text-anchor='middle' font-size='14' font-weight='bold'>");
    svg.append(escapeXml(title)).append("</text>\n");

    double startAngle = 0;
    for (int i = 0; i < n; i++) {
      double fraction = vals.get(i) / total;
      if (fraction == 0.0) {
        continue;
      }
      if (fraction == 1.0) {
        svg.append("<circle class='pie-slice' cx='").append(cx).append("' cy='").append(cy).append("' r='").append(r)
            .append("' fill='").append(colors[i % colors.length]).append("'/>\n");
        continue;
      }
      double angle = fraction * 2 * Math.PI;
      double endAngle = startAngle + angle;

      double x1 = cx + r * Math.cos(startAngle);
      double y1 = cy + r * Math.sin(startAngle);
      double x2 = cx + r * Math.cos(endAngle);
      double y2 = cy + r * Math.sin(endAngle);
      int largeArc = angle > Math.PI ? 1 : 0;

      svg.append("<path d='M ").append(cx).append(",").append(cy);
      svg.append(" L ").append(String.format(Locale.US, "%.1f", x1)).append(",");
      svg.append(String.format(Locale.US, "%.1f", y1));
      svg.append(" A ").append(r).append(",").append(r).append(" 0 ");
      svg.append(largeArc).append(",1 ");
      svg.append(String.format(Locale.US, "%.1f", x2)).append(",");
      svg.append(String.format(Locale.US, "%.1f", y2)).append(" Z'");
      svg.append(" fill='").append(colors[i % colors.length]).append("'/>\n");

      startAngle = endAngle;
    }

    // Legend
    int legendX = 310;
    int legendY = 60;
    for (int i = 0; i < n; i++) {
      svg.append("<rect x='").append(legendX).append("' y='").append(legendY + i * 22);
      svg.append("' width='12' height='12' fill='").append(colors[i % colors.length]);
      svg.append("'/>\n");
      svg.append("<text x='").append(legendX + 18).append("' y='").append(legendY + i * 22 + 11);
      svg.append("' font-size='10'>");
      svg.append(escapeXml(categories.get(i).getAsString()));
      svg.append(" (").append(String.format(Locale.US, "%.1f%%", vals.get(i) / total * 100)).append(")");
      svg.append("</text>\n");
    }

    appendRendererFooter(svg, width, height);
    svg.append("</svg>");

    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.addProperty("visualizationType", "pieChart");
    response.add("chartData", categoryData(title, text(input, "yLabel", "Value"), categories, vals));
    response.add("chartProvenance", chartProvenance("callerSupplied", null));
    response.addProperty("title", title);
    response.addProperty("svg", svg.toString());
    response.addProperty("mimeType", "image/svg+xml");
    return GSON.toJson(response);
  }

  /**
   * Writes the version footer below a category chart.
   *
   * @param svg SVG to extend
   * @param width chart width
   * @param height chart height
   */
  private static void appendRendererFooter(StringBuilder svg, int width, int height) {
    svg.append("<text x='").append(width - 12).append("' y='").append(height - 6)
        .append("' text-anchor='end' font-size='9' fill='#555555'>").append(escapeXml(rendererFooter("")))
        .append("</text>\n");
  }

  /**
   * Generates an SVG line chart with one or several series.
   *
   * @param input JSON with xValues and yValues, or series (name, x, y), and optional title, axis titles, points and
   * limits
   * @return JSON with SVG string
   */
  private static String generateLineChartSVG(JsonObject input) {
    SvgChart chart = new SvgChart(text(input, "title", "Line chart"), text(input, "xLabel", "X"),
        text(input, "yLabel", "Y"));
    int count = 0;
    JsonArray series = new JsonArray();
    if (input.has("series")) {
      series = input.getAsJsonArray("series");
    } else if (input.has("xValues") && input.has("yValues")) {
      JsonObject single = new JsonObject();
      single.addProperty("name", text(input, "yLabel", "Y"));
      single.add("x", input.get("xValues"));
      single.add("y", input.get("yValues"));
      series.add(single);
    }
    for (int i = 0; i < series.size(); i++) {
      JsonObject one = series.get(i).getAsJsonObject();
      if (!one.has("y") || !one.has("x") && !input.has("xValues")) {
        return errorJson("Each series needs 'x' and 'y', or 'y' with a common 'xValues'");
      }
      JsonArray x = one.has("x") ? one.getAsJsonArray("x") : input.getAsJsonArray("xValues");
      JsonArray y = one.getAsJsonArray("y");
      chart.addLine(text(one, "name", "Series " + (i + 1)), numbers(x), numbers(y));
      count += y.size();
    }
    if (chart.isEmpty()) {
      return errorJson("Provide 'xValues' and 'yValues' arrays, or 'series' with x and y, for line chart");
    }
    addPointsAndLimits(chart, input);
    chart.setFooter(rendererFooter(text(input, "footer", "")));
    JsonObject response = chartResponse(chart, "lineChart");
    response.addProperty("title", text(input, "title", "Line chart"));
    response.addProperty("dataPointCount", count);
    return GSON.toJson(response);
  }
}
