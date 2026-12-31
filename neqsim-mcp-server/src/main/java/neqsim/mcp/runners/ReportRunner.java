package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.FieldUnits;
import neqsim.mcp.model.MarkdownResults;

/**
 * Report generator that transforms simulation results into structured engineering reports.
 *
 * <p>
 * Produces rich Markdown reports with tables, SVG-compatible data (for chart rendering by AI agents), and structured
 * JSON data arrays suitable for plotting. Reports cover process summaries, PVT studies, parametric sweeps, flow
 * assurance analyses, and field development evaluations.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class ReportRunner {

  /** Shared Gson mapper used to parse report inputs and serialize report responses. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Highest number of field names in one warning. */
  private static final int NAMES_IN_WARNING = 10;

  /**
   * Private constructor — all methods are static.
   */
  private ReportRunner() {
  }

  /**
   * Generates a structured engineering report from simulation results.
   *
   * <p>
   * Input JSON format:
   * </p>
   *
   * <pre>
   * {
   *   "reportType": "process_summary" | "pvt_study" | "parametric_sweep" |
   *                  "flow_assurance" | "equipment_design" | "custom",
   *   "title": "HP Compression System Design",
   *   "author": "NeqSim MCP",
   *   "data": { ... the whole reply of a NeqSim tool, or its results ... },
   *   "units": { "wellhead": "bara", "separator.level": "m" },
   *   "conclusions": "text of the author",
   *   "includeValidation": true,
   *   "includeChartData": true
   * }
   * </pre>
   *
   * <p>
   * The unit of a number comes from {@code units}, then from a unit in the data, then from the end of the field name
   * such as {@code _K} or {@code _kg_s}. It is never made up: a temperature, pressure or other quantity without a unit
   * is marked as not stated and gives a warning.
   * </p>
   *
   * @param json the report request JSON
   * @return JSON containing markdown report, tables, chart data, and metadata
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("REPORT_ERROR", "Report JSON is null or empty");
    }

    try {
      JsonObject input = ToolReplyArgument.parseObject(json, "reportJson");
      ToolReplyArgument.parseInPlace(input, "data");
      String reportType = input.has("reportType") ? input.get("reportType").getAsString() : "process_summary";
      String title = input.has("title") ? input.get("title").getAsString() : "NeqSim Simulation Report";
      String author = input.has("author") ? input.get("author").getAsString() : "NeqSim MCP Server";

      JsonObject data = input.has("data") ? input.getAsJsonObject("data") : new JsonObject();

      boolean includeValidation = !input.has("includeValidation") || input.get("includeValidation").getAsBoolean();
      boolean includeChartData = !input.has("includeChartData") || input.get("includeChartData").getAsBoolean();

      boolean reply = isToolReply(data);
      String failure = findFailure(data);
      if (failure != null) {
        return errorJson("SOURCE_FAILED", "The calculation to report has failed: " + failure);
      }
      JsonObject results = reply && data.has("data") && data.get("data").isJsonObject() ? data.getAsJsonObject("data")
          : data;
      // Batch replies keep the case array at the top level to avoid sending it twice.
      if (results != data && results.has("summary") && !results.has("results") && data.has("results")
          && data.get("results").isJsonArray()) {
        results = results.deepCopy();
        results.add("results", data.get("results"));
      }
      List<String> unusedUnits = new ArrayList<>();
      if (input.has("units")) {
        results = results.deepCopy();
        unusedUnits = addCallerUnits(results, input.get("units"));
      }
      StringBuilder resultText = new StringBuilder();
      if (new MarkdownResults(resultText).write(results) == 0) {
        return errorJson("NO_RESULTS",
            "No results found in 'data'. Give the whole reply of a NeqSim tool, or an object "
                + "with result names and values");
      }
      List<String> warnings = findWarnings(data);
      if (!unusedUnits.isEmpty()) {
        warnings.add("'units' has names that are not in the results: " + shortList(unusedUnits));
      }
      JsonArray tables = extractTables(results, reportType);
      addUnitWarning(warnings, tables);

      // Build the report
      JsonObject report = new JsonObject();
      report.addProperty("title", title);
      report.addProperty("author", author);
      report.addProperty("reportType", reportType);
      report.addProperty("generatedAt",
          new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()));

      // Generate markdown
      String markdown = generateMarkdown(reportType, title, author, input, results, resultText, warnings);
      report.addProperty("markdown", markdown);

      // Generate structured tables
      report.add("tables", tables);

      // Generate chart data arrays (for AI to render)
      if (includeChartData) {
        JsonArray chartData = extractChartData(results, reportType);
        report.add("chartData", chartData);
      }

      // Include validation if requested
      if (includeValidation) {
        String validation = EngineeringValidator.validate(GSON.toJson(data), reportType);
        try {
          report.add("validation", JsonParser.parseString(validation));
        } catch (Exception e) {
          report.addProperty("validationError", e.getMessage());
        }
      }

      // Summary statistics
      JsonObject summary = computeSummary(data);
      report.add("summary", summary);
      String verdict = verdict(data);
      if (!warnings.isEmpty() || !"passed".equals(verdict)) {
        report.add("warnings", GSON.toJsonTree(warnings));
        report.add("qualityGate", ApiEnvelope.qualityGate("failed".equals(verdict) ? "failed" : "warning",
            "The report has warnings, see its section on checks and warnings", true));
      }

      return GSON.toJson(report);

    } catch (Exception e) {
      return errorJson("REPORT_ERROR", "Report generation failed: " + ToolReplyArgument.reasonOf(e));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Markdown generation
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Generates a Markdown report.
   *
   * @param reportType the report type
   * @param title the report title
   * @param author the author
   * @param input the report request
   * @param results the results to report
   * @param resultText the results as Markdown
   * @param warnings warnings of the calculation
   * @return Markdown string
   */
  private static String generateMarkdown(String reportType, String title, String author, JsonObject input,
      JsonObject results, StringBuilder resultText, List<String> warnings) {
    JsonObject data = input.getAsJsonObject("data");
    StringBuilder md = new StringBuilder();

    md.append("# ").append(title).append("\n\n");
    md.append("**Author:** ").append(author).append("  \n");
    md.append("**Date:** ").append(new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date()))
        .append("  \n");
    md.append("**Report type:** ").append(reportType).append("\n\n");
    md.append("---\n\n");

    md.append("## 1. Basis\n\n");
    appendJsonAsTable(md, calculationBasis(data), "Item", "Value");
    if (!isToolReply(data) && data.has("fluid") && data.get("fluid").isJsonObject()) {
      md.append("### Fluid\n\n");
      appendJsonAsTable(md, data.getAsJsonObject("fluid"), "Property", "Value");
    }
    for (String field : new String[] {"parameters", "inputs", "input", "inputSummary", "feed"}) {
      JsonObject source = input.has(field) ? input : results;
      if (source.has(field) && source.get(field).isJsonObject()) {
        md.append("### Input\n\n");
        appendJsonAsTable(md, source.getAsJsonObject(field), "Parameter", "Value");
      }
    }
    if (results.has("processDefinition") && results.get("processDefinition").isJsonObject()) {
      appendProcessInput(md, results.getAsJsonObject("processDefinition"));
    }

    md.append("## 2. Results\n\n");
    md.append(resultText);

    md.append("## 3. Checks and warnings\n\n");
    if (warnings.isEmpty()) {
      md.append("The calculation gave no warnings.\n\n");
    } else {
      for (String warning : warnings) {
        md.append("- ").append(warning.replace('\n', ' ')).append('\n');
      }
      md.append('\n');
    }

    md.append("## 4. Conclusions\n\n");
    if (input.has("conclusions")) {
      md.append(input.get("conclusions").getAsString()).append("\n\n");
    } else if (data.has("conclusions")) {
      md.append(data.get("conclusions").getAsString()).append("\n\n");
    } else {
      md.append("No conclusions are given. The results have not been compared with design limits or expected values "
          + "in this report.\n\n");
    }

    md.append("---\n\n");
    md.append("*Generated by the NeqSim MCP server. An engineer must review it before use.*\n");

    return md.toString();
  }

  /**
   * Checks for the reply of a NeqSim tool, which has information about the calculation beside the results.
   *
   * @param data supplied data
   * @return true for a whole reply
   */
  private static boolean isToolReply(JsonObject data) {
    return data.has("provenance") || data.has("apiVersion") || data.has("qualityGate");
  }

  /**
   * Finds out whether the calculation has failed, or was refused by the access policy.
   *
   * @param data supplied data
   * @return reason, or null when it has not failed
   */
  static String findFailure(JsonObject data) {
    String status = isText(data.get("status")) ? data.get("status").getAsString() : "";
    if (!Arrays.asList("error", "failed", "failure", "not_converged", "blocked", "approval_required")
        .contains(status)) {
      return null;
    }
    // The tools do not use one common field for the reason. The most specific text is read first.
    for (String field : new String[] {"message", "error", "reason"}) {
      if (isText(data.get(field))) {
        return data.get(field).getAsString();
      }
    }
    if (data.has("errors") && data.get("errors").isJsonArray() && data.getAsJsonArray("errors").size() > 0) {
      JsonElement first = data.getAsJsonArray("errors").get(0);
      return first.isJsonObject() && first.getAsJsonObject().has("message")
          ? first.getAsJsonObject().get("message").getAsString()
          : first.toString();
    }
    return "status " + status;
  }

  /**
   * Reads the verdict of the quality gate.
   *
   * @param data supplied data
   * @return verdict, "passed" when there is no quality gate
   */
  static String verdict(JsonObject data) {
    return data.has("qualityGate") && data.get("qualityGate").isJsonObject()
        && isText(data.getAsJsonObject("qualityGate").get("verdict"))
            ? data.getAsJsonObject("qualityGate").get("verdict").getAsString()
            : "passed";
  }

  /**
   * Collects the warnings, limitations and assumptions of a calculation.
   *
   * @param data supplied data
   * @return texts without repeats
   */
  static List<String> findWarnings(JsonObject data) {
    Set<String> found = new LinkedHashSet<>();
    if (!"passed".equals(verdict(data))) {
      JsonObject gate = data.getAsJsonObject("qualityGate");
      found.add("Quality gate " + verdict(data)
          + (isText(gate.get("summary")) ? ": " + gate.get("summary").getAsString() : ""));
    }
    addTexts(found, data, "warnings", "");
    if (data.has("data") && data.get("data").isJsonObject()) {
      addTexts(found, data.getAsJsonObject("data"), "warnings", "");
    }
    if (data.has("provenance") && data.get("provenance").isJsonObject()) {
      JsonObject provenance = data.getAsJsonObject("provenance");
      addTexts(found, provenance, "applicabilityWarnings", "");
      if (provenance.has("converged") && !provenance.get("converged").getAsBoolean()) {
        found.add("The calculation has not converged");
      }
    }
    return new ArrayList<>(found);
  }

  /**
   * Adds the texts of a list.
   *
   * @param target texts to extend
   * @param source JSON object
   * @param field field with the list
   * @param prefix text before each entry
   */
  private static void addTexts(Set<String> target, JsonObject source, String field, String prefix) {
    if (source.has(field) && source.get(field).isJsonArray()) {
      for (JsonElement entry : source.getAsJsonArray(field)) {
        if (entry.isJsonPrimitive()) {
          target.add(prefix + entry.getAsString());
        } else if (entry.isJsonObject() && entry.getAsJsonObject().has("message")) {
          target.add(prefix + entry.getAsJsonObject().get("message").getAsString());
        }
      }
    }
  }

  /**
   * Describes the calculation.
   *
   * @param data supplied data
   * @return tool, model, version, status and assumptions
   */
  private static JsonObject calculationBasis(JsonObject data) {
    JsonObject basis = new JsonObject();
    copyText(basis, "Tool", data, "tool");
    JsonObject provenance = data.has("provenance") && data.get("provenance").isJsonObject()
        ? data.getAsJsonObject("provenance")
        : new JsonObject();
    copyText(basis, "Calculation", provenance, "calculationType");
    copyText(basis, "Thermodynamic model", provenance, "thermodynamicModel");
    copyText(basis, "Mixing rule", provenance, "mixingRule");
    copyText(basis, "Calculated", provenance, "timestamp");
    copyText(basis, "Converged", provenance, "converged");
    copyText(basis, "Status", data, "status");
    if (data.has("qualityGate")) {
      basis.addProperty("Quality gate", verdict(data));
    }
    basis.addProperty("NeqSim version of this report", neqsim.util.NeqSimVersion.get());
    Set<String> notes = new LinkedHashSet<>();
    addTexts(notes, provenance, "assumptions", "");
    if (!notes.isEmpty()) {
      basis.addProperty("Assumptions", String.join("; ", notes));
    }
    notes.clear();
    addTexts(notes, provenance, "limitations", "");
    if (!notes.isEmpty()) {
      basis.addProperty("Limitations", String.join("; ", notes));
    }
    return basis;
  }

  /**
   * Copies a value when it is there.
   *
   * @param target object to extend
   * @param name new name
   * @param source source object
   * @param field field in the source
   */
  private static void copyText(JsonObject target, String name, JsonObject source, String field) {
    if (source.has(field) && source.get(field).isJsonPrimitive() && !source.get(field).getAsString().isEmpty()) {
      target.addProperty(name, source.get(field).getAsString());
    }
  }

  /**
   * Writes the fluid and the unit settings of a process definition.
   *
   * @param md text to extend
   * @param definition process definition
   */
  private static void appendProcessInput(StringBuilder md, JsonObject definition) {
    if (definition.has("fluid") && definition.getAsJsonObject("fluid").has("components")) {
      md.append("### Fluid, mole fractions\n\n");
      appendJsonAsTable(md, definition.getAsJsonObject("fluid").getAsJsonObject("components"), "Component",
          "Mole fraction");
    }
    if (definition.has("process") && definition.get("process").isJsonArray()) {
      JsonObject units = new JsonObject();
      for (JsonElement element : definition.getAsJsonArray("process")) {
        JsonObject unit = element.getAsJsonObject();
        List<String> settings = new ArrayList<>();
        if (unit.has("properties") && unit.get("properties").isJsonObject()) {
          for (Map.Entry<String, JsonElement> entry : unit.getAsJsonObject("properties").entrySet()) {
            if (!entry.getValue().isJsonObject()) {
              settings.add(entry.getKey() + " " + MarkdownResults.show(entry.getValue()).replace(", ", " "));
            }
          }
        }
        units.addProperty(unit.get("name").getAsString() + " (" + unit.get("type").getAsString() + ")",
            String.join(", ", settings));
      }
      md.append("### Units\n\n");
      appendJsonAsTable(md, units, "Unit", "Settings");
    }
  }

  /**
   * Appends a flat JSON object as a Markdown table.
   *
   * @param md the StringBuilder
   * @param obj the JSON object
   * @param keyHeader the key column header
   * @param valueHeader the value column header
   */
  private static void appendJsonAsTable(StringBuilder md, JsonObject obj, String keyHeader, String valueHeader) {
    md.append("| ").append(keyHeader).append(" | ").append(valueHeader).append(" |\n");
    md.append("|---|---|\n");
    for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
      String displayVal = MarkdownResults.show(entry.getValue()).replace("|", "\\|").replace('\n', ' ');
      md.append("| ").append(entry.getKey()).append(" | ").append(displayVal).append(" |\n");
    }
    md.append("\n");
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Table extraction
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Extracts structured tables from simulation data.
   *
   * @param data the simulation data
   * @param reportType the report type
   * @return JSON array of table objects
   */
  private static JsonArray extractTables(JsonObject data, String reportType) {
    JsonArray tables = new JsonArray();

    // Extract any flat key-value pairs as a summary table
    JsonObject summaryTable = new JsonObject();
    summaryTable.addProperty("title", "Simulation Summary");
    JsonArray headers = new JsonArray();
    headers.add("Property");
    headers.add("Value");
    headers.add("Unit");
    summaryTable.add("headers", headers);

    JsonArray rows = new JsonArray();
    extractFlatValues(data, "", rows);
    summaryTable.add("rows", rows);
    if (rows.size() > 0) {
      tables.add(summaryTable);
    }

    return tables;
  }

  /**
   * Recursively extracts flat numeric values from JSON into table rows.
   *
   * @param obj the JSON object
   * @param prefix the key prefix
   * @param rows the rows array to populate
   */
  private static void extractFlatValues(JsonObject obj, String prefix, JsonArray rows) {
    for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
      String key = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
      JsonElement val = entry.getValue();

      if (val.isJsonPrimitive() && val.getAsJsonPrimitive().isNumber()) {
        JsonArray row = new JsonArray();
        row.add(key);
        row.add(val.getAsNumber());

        row.add(findUnit(obj, key, entry.getKey(), val.getAsDouble()));
        rows.add(row);
      } else if (val.isJsonObject() && rows.size() < 100) {
        // Limit depth to avoid huge tables
        extractFlatValues(val.getAsJsonObject(), key, rows);
      }
    }
  }

  /**
   * Finds the unit of a number: beside the value, in the {@code units} of its group, or in the field name.
   *
   * @param group object with the number
   * @param path names of the groups and the field, with a point between them
   * @param name field name
   * @param value the number
   * @return unit, "not stated" for a quantity without one, or empty
   */
  private static String findUnit(JsonObject group, String path, String name, double value) {
    if ("value".equals(name) && isText(group.get("unit"))) {
      return group.get("unit").getAsString();
    }
    if (group.has("units") && group.get("units").isJsonObject() && isText(group.getAsJsonObject("units").get(name))) {
      return group.getAsJsonObject("units").get(name).getAsString();
    }
    // The fluid of a process definition has fixed units: a plain number is in kelvin or bara.
    if (path.matches("processDefinition\\.(fluid|fluids\\..+)\\.temperature")) {
      return "K";
    }
    if (path.matches("processDefinition\\.(fluid|fluids\\..+)\\.pressure")) {
      return "bara";
    }
    String unit = FieldUnits.fromName(name);
    return unit.isEmpty() && FieldUnits.lacksUnit(name, value) ? FieldUnits.NOT_STATED : unit;
  }

  /**
   * Checks for a text.
   *
   * @param element JSON value, may be null
   * @return true for a text
   */
  private static boolean isText(JsonElement element) {
    return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
  }

  /**
   * Writes the units of the caller into the {@code units} of each group, where the tables and the text look for them.
   *
   * @param results results to change
   * @param units units by field name, or by the path of a field with points between the names
   * @return names that are not in the results
   */
  private static List<String> addCallerUnits(JsonObject results, JsonElement units) {
    if (!units.isJsonObject()) {
      throw new IllegalArgumentException("'units' must be an object with field names and units");
    }
    Set<String> unused = new LinkedHashSet<>();
    for (Map.Entry<String, JsonElement> entry : units.getAsJsonObject().entrySet()) {
      if (!isText(entry.getValue()) || entry.getValue().getAsString().isBlank()) {
        throw new IllegalArgumentException("the unit of '" + entry.getKey() + "' in 'units' must be non-blank text");
      }
      unused.add(entry.getKey());
    }
    addCallerUnits(results, results, "", units.getAsJsonObject(), unused);
    return new ArrayList<>(unused);
  }

  /**
   * Writes the units for one object and the objects in it.
   *
   * @param group object whose {@code units} apply. For an entry of a list it is the object with the list
   * @param object object with the fields
   * @param prefix path of the object, empty or with a point at the end
   * @param units units of the caller
   * @param unused names that are not found yet
   */
  private static void addCallerUnits(JsonObject group, JsonObject object, String prefix, JsonObject units,
      Set<String> unused) {
    for (Map.Entry<String, JsonElement> entry : new ArrayList<>(object.entrySet())) {
      String path = prefix + entry.getKey();
      JsonElement value = entry.getValue();
      if (value.isJsonObject()) {
        JsonObject child = value.getAsJsonObject();
        if (child.size() == 2 && child.has("value") && child.get("value").isJsonPrimitive()
            && child.get("value").getAsJsonPrimitive().isNumber() && isText(child.get("unit"))) {
          // Keep the pair intact for MarkdownResults and the structured table. The caller's
          // metadata replaces the unit label; it does not convert the numeric value.
          String used = units.has(path + ".value") ? path + ".value"
              : units.has(path) ? path : units.has(entry.getKey()) ? entry.getKey() : "value";
          if (units.has(used)) {
            child.add("unit", units.get(used));
            unused.remove(used);
          }
        } else {
          addCallerUnits(child, child, path + ".", units, unused);
        }
        continue;
      }
      String used = units.has(path) ? path : entry.getKey();
      if (units.has(used)) {
        if (!group.has("units") || !group.get("units").isJsonObject()) {
          group.add("units", new JsonObject());
        }
        group.getAsJsonObject("units").add(entry.getKey(), units.get(used));
        unused.remove(used);
      }
      if (value.isJsonArray()) {
        for (JsonElement part : value.getAsJsonArray()) {
          if (part.isJsonObject()) {
            addCallerUnits(group, part.getAsJsonObject(), path + ".", units, unused);
          }
        }
      }
    }
  }

  /**
   * Adds a warning with the quantities that have no unit.
   *
   * @param warnings warnings to extend
   * @param tables tables of the report
   */
  private static void addUnitWarning(List<String> warnings, JsonArray tables) {
    List<String> names = new ArrayList<>();
    for (JsonElement table : tables) {
      for (JsonElement row : table.getAsJsonObject().getAsJsonArray("rows")) {
        if (FieldUnits.NOT_STATED.equals(row.getAsJsonArray().get(2).getAsString())) {
          names.add(row.getAsJsonArray().get(0).getAsString());
        }
      }
    }
    if (!names.isEmpty()) {
      warnings.add("The unit is not stated for " + shortList(names)
          + ". Give it in 'units' of the report, or at the end of the field name such as temperature_C");
    }
  }

  /**
   * Writes the first names of a list.
   *
   * @param names names to write
   * @return text with the names and the number of names that are left out
   */
  private static String shortList(List<String> names) {
    int shown = Math.min(names.size(), NAMES_IN_WARNING);
    String text = String.join(", ", names.subList(0, shown));
    return shown < names.size() ? text + " and " + (names.size() - shown) + " more" : text;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Chart data extraction
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Extracts chart-ready data arrays from simulation results.
   *
   * @param data the simulation data
   * @param reportType the report type
   * @return JSON array of chart data objects
   */
  private static JsonArray extractChartData(JsonObject data, String reportType) {
    JsonArray charts = new JsonArray();

    // Look for array-type data suitable for plotting
    findPlottableArrays(data, "", charts);

    return charts;
  }

  /**
   * Recursively finds arrays of numbers that could be plotted.
   *
   * @param obj the JSON object
   * @param prefix the key prefix
   * @param charts the charts array to populate
   */
  private static void findPlottableArrays(JsonObject obj, String prefix, JsonArray charts) {
    for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
      String key = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
      JsonElement val = entry.getValue();

      if (val.isJsonArray()) {
        JsonArray arr = val.getAsJsonArray();
        if (arr.size() > 1 && arr.get(0).isJsonPrimitive() && arr.get(0).getAsJsonPrimitive().isNumber()) {
          // Found a numeric array — wrap as chart data
          JsonObject chart = new JsonObject();
          chart.addProperty("name", key);
          chart.addProperty("type", "line");
          chart.addProperty("xLabel", "Index");
          chart.addProperty("yLabel", entry.getKey());
          chart.add("data", arr);
          charts.add(chart);
        }
      } else if (val.isJsonObject() && charts.size() < 20) {
        findPlottableArrays(val.getAsJsonObject(), key, charts);
      }
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Summary computation
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Computes summary statistics from the data.
   *
   * @param data the simulation data
   * @return summary JSON object
   */
  private static JsonObject computeSummary(JsonObject data) {
    JsonObject summary = new JsonObject();

    int numericFieldCount = 0;
    int objectFieldCount = 0;
    int arrayFieldCount = 0;

    for (Map.Entry<String, JsonElement> entry : data.entrySet()) {
      if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
        numericFieldCount++;
      } else if (entry.getValue().isJsonObject()) {
        objectFieldCount++;
      } else if (entry.getValue().isJsonArray()) {
        arrayFieldCount++;
      }
    }

    summary.addProperty("numericFields", numericFieldCount);
    summary.addProperty("objectFields", objectFieldCount);
    summary.addProperty("arrayFields", arrayFieldCount);
    summary.addProperty("totalFields", data.size());

    return summary;
  }

  /**
   * Creates an error JSON string.
   *
   * @param code the error code
   * @param message the error message
   * @return error JSON
   */
  private static String errorJson(String code, String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    errors.add(err);
    error.add("errors", errors);
    if (!"SOURCE_FAILED".equals(code)) {
      ToolReplyArgument.addRefusal(error, message);
    }
    return GSON.toJson(error);
  }
}
