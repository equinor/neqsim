package neqsim.mcp.runners;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.costestimation.equipmentlist.PackedColumnSpecification;

/**
 * Creates a portable report from the final process results before transport size trimming.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class FullProcessReport {
  /** JSON serializer used to build portable process reports. */
  private static final Gson GSON = new GsonBuilder().serializeSpecialFloatingPointValues().create();

  /** Process-result sections retained in the portable report. */
  private static final List<String> SECTIONS = Arrays.asList("processSystemName", "processModelName", "metadata",
      "status", "qualityGate", "validation", "warnings", "errors", "provenance", "areas", "convergenceSummary",
      "convergenceReport", "report", "operatingReport", "reliefCases", "autoSizing", "antiSurgeSystems", "designReport",
      "utilizationSnapshot", "bottleneckRanking", "processDefinition");

  /** Utility class. */
  private FullProcessReport() {
  }

  /**
   * Checks whether the process tool should build its mechanical equipment register.
   *
   * @param request validated request
   * @return true when requested
   */
  static boolean wantsEquipment(JsonObject request) {
    return request.has("includeEquipmentList") && request.get("includeEquipmentList").getAsBoolean();
  }

  /**
   * Adds the archive at the top level only. Simulation, drawing and report delivery have separate statuses.
   *
   * @param request validated process definition
   * @param response final process results prior to transport normalization
   * @param equipment solved model equipment list when requested
   */
  static void attachIfRequested(JsonObject request, JsonObject response, EquipmentList equipment) {
    if (!wantsEquipment(request)
        && (!request.has("includeFullReport") || !request.get("includeFullReport").getAsBoolean())) {
      return;
    }
    JsonObject artifact = new JsonObject();
    response.add("fullReport", artifact);
    if (!response.has("report") || !response.get("report").isJsonObject()) {
      artifact.addProperty("status", "UNAVAILABLE");
      artifact.addProperty("message", "No structured process report was produced by this run.");
      return;
    }
    JsonObject snapshot = new JsonObject();
    for (String key : SECTIONS) {
      if (response.has(key)) {
        snapshot.add(key, response.get(key));
      }
    }
    if (wantsEquipment(request) && equipment == null) {
      artifact.addProperty("status", "UNAVAILABLE");
      artifact.addProperty("message", "A solved process is required for the equipment report.");
      return;
    }
    try {
      ByteArrayOutputStream buffer = new ByteArrayOutputStream();
      try (ZipOutputStream archive = new ZipOutputStream(buffer)) {
        JsonObject register = null;
        if (equipment != null) {
          JsonObject options = request.has("equipmentListOptions") ? request.getAsJsonObject("equipmentListOptions")
              : new JsonObject();
          applyEquipmentOptions(equipment, options);
          if (options.has("packedColumns")) {
            for (PackedColumnSpecification tower : PackedColumnOptions.read(request)) {
              equipment.addPackedColumn(tower);
            }
          }
          String json = equipment.toJson();
          register = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
          addEntry(archive, "equipment-list.json", json);
          addEntry(archive, "equipment-list.html", equipment.toHtml());
          ZipEntry workbook = new ZipEntry("equipment-list.xlsx");
          workbook.setTime(0L);
          archive.putNextEntry(workbook);
          ByteArrayOutputStream xlsx = new ByteArrayOutputStream();
          equipment.writeXlsx(xlsx);
          xlsx.writeTo(archive);
          archive.closeEntry();
        }
        addEntry(archive, "report.json", GSON.toJson(snapshot));
        addEntry(archive, "index.html", html(snapshot, register));
      }
      artifact.addProperty("status", "AVAILABLE");
      artifact.addProperty("fileName", "process-report.zip");
      artifact.addProperty("mediaType", "application/zip");
      artifact.addProperty("encoding", "base64");
      artifact.addProperty("byteLength", buffer.size());
      artifact.addProperty("content", Base64.getEncoder().encodeToString(buffer.toByteArray()));
    } catch (IOException | RuntimeException ex) {
      artifact.addProperty("status", "UNAVAILABLE");
      artifact.addProperty("message", "Could not encode the process report.");
    }
  }

  /**
   * Applies project tags and explicit scope decisions before sizing and costing.
   *
   * @param equipment mechanical equipment register from the solved model
   * @param options validated report options
   */
  static void applyEquipmentOptions(EquipmentList equipment, JsonObject options) {
    equipment.setVesselSizeBasis(EquipmentList.VesselSizeBasis.SIZED)
        .setDesignPressureRule(EquipmentList.DesignPressureRule.NORSOK_P002).setDesignFlowFactor(1.10)
        .setCostBasis(neqsim.process.costestimation.CostEstimationCalculator.CEPCI_2025, 2025, 1.3,
            "Norway offshore (assumed)")
        .setEstimateClass(neqsim.process.costestimation.EstimateClass.CLASS_5);
    if (options.has("costBasis")) {
      JsonObject basis = options.getAsJsonObject("costBasis");
      equipment.setCostBasis(basis.get("cepci").getAsDouble(), basis.get("year").getAsInt(),
          basis.get("locationFactor").getAsDouble(),
          basis.get("location").getAsString() + " (" + basis.get("status").getAsString() + ")");
      equipment.setCurrency(basis.get("currency").getAsString(), basis.get("perUSD").getAsDouble());
    }
    if (options.has("projectName")) {
      equipment.setProjectName(options.get("projectName").getAsString());
    }
    if (options.has("tags")) {
      for (Map.Entry<String, JsonElement> tag : options.getAsJsonObject("tags").entrySet()) {
        equipment.setTag(tag.getKey(), tag.getValue().getAsString());
      }
    }
    if (options.has("excludeUnits")) {
      for (Map.Entry<String, JsonElement> scope : options.getAsJsonObject("excludeUnits").entrySet()) {
        equipment.excludeModelUnit(scope.getKey(), scope.getValue().getAsString());
      }
    }
  }

  /**
   * Writes a UTF-8 entry using a fixed timestamp.
   *
   * @param archive output archive
   * @param name fixed entry name
   * @param content text to write
   * @throws IOException when the archive cannot be written
   */
  private static void addEntry(ZipOutputStream archive, String name, String content) throws IOException {
    ZipEntry entry = new ZipEntry(name);
    entry.setTime(0L);
    archive.putNextEntry(entry);
    archive.write(content.getBytes(StandardCharsets.UTF_8));
    archive.closeEntry();
  }

  /**
   * Renders the run as browsable offline HTML with expandable sections for each unit and phase.
   *
   * @param results original engineering results, including units and diagnostic findings
   * @param register optional cost and weight register
   * @return complete UTF-8 HTML document
   */
  private static String html(JsonObject results, JsonObject register) {
    StringBuilder out = new StringBuilder("<!doctype html><html lang=\"en\"><meta charset=\"utf-8\">"
        + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>NeqSim process report</title>"
        + "<style>@page{size:A4;margin:16mm}body{max-width:68rem;margin:2rem auto;padding:0 1rem;"
        + "font:16px/1.45 system-ui;color:#173647}h1{border-top:5px solid #00716f;padding-top:1rem}"
        + "h2{margin-top:1.6rem;color:#164657}caption{text-align:left;font-weight:bold}th{background:#eef5f5}"
        + "@media print{body{margin:0;font-size:10pt}h2,tr{break-inside:avoid}h2{break-after:avoid}}"
        + "summary{cursor:pointer;padding:.25rem}details{margin:.35rem 0 .35rem .6rem}table{border-collapse:collapse;"
        + "margin:.3rem 0 1rem}th,td{text-align:left;vertical-align:top;border-bottom:1px solid #ccd9da;"
        + "padding:.2rem .65rem;overflow-wrap:anywhere}h2{font-size:1.25rem}</style><main><h1>NeqSim process report</h1>"
        + "<p>Open a section to inspect its values. <a href=\"report.json\">Download the full JSON report</a>.</p>");
    if (results.has("metadata") && results.get("metadata").isJsonObject()) {
      JsonObject meta = results.getAsJsonObject("metadata");
      if (meta.has("metadata") && meta.get("metadata").isJsonObject()) {
        meta = meta.getAsJsonObject("metadata");
      }
      for (String key : Arrays.asList("title", "basis")) {
        if (meta.has(key) && meta.get(key).isJsonPrimitive()) {
          out.append("<p>").append(text(meta.get(key).getAsString())).append("</p>");
        }
      }
    }
    JsonObject units = results.getAsJsonObject("report");
    if (units.has("massBalanceEvidence") && units.get("massBalanceEvidence").isJsonObject()) {
      JsonObject balance = units.getAsJsonObject("massBalanceEvidence");
      if (balance.has("failedUnitCount") && balance.has("evaluatedUnitCount")) {
        out.append("<h2>Material balance review</h2><p>Unit balance checks over their configured threshold: <b>")
            .append(text(balance.get("failedUnitCount").getAsString())).append(" of ")
            .append(text(balance.get("evaluatedUnitCount").getAsString()))
            .append("</b>. Review the per-unit evidence and the facility boundary separately.</p>");
      }
    }
    if (register != null) {
      out.append("<section><h2>Equipment, weight and cost</h2><p>"
          + "<a href=\"equipment-list.html\">Printable equipment report</a> &middot; "
          + "<a href=\"equipment-list.xlsx\">Excel register</a> &middot; "
          + "<a href=\"equipment-list.json\">Structured equipment data</a></p>"
          + "<p>See the estimate basis, valve register, scope exclusions and outstanding holds in the register.</p></section>");
      JsonObject totals = register.getAsJsonObject("totals");
      out.append("<table><caption>Estimated major equipment, excluding bulk valves</caption>");
      for (String field : Arrays.asList("installedUnits", "dryWeight_t", "purchasedEquipmentCost", "bareModuleCost",
          "currency")) {
        out.append("<tr><th>").append(text(field)).append("</th><td>");
        renderValue(out, totals.get(field));
        out.append("</td></tr>");
      }
      out.append("</table><p>").append(text(register.getAsJsonObject("basis").get("Cost basis").getAsString()))
          .append("</p>");
    }
    appendStreams(out, units);
    for (Map.Entry<String, JsonElement> section : results.entrySet()) {
      out.append("<section><h2>").append(text(section.getKey())).append("</h2>");
      renderValue(out, section.getValue());
      out.append("</section>");
    }
    return out.append("</main></html>").toString();
  }

  /**
   * Renders the named material streams in a flat table using each reported quantity and unit.
   *
   * @param out report buffer
   * @param units equipment and stream report
   */
  private static void appendStreams(StringBuilder out, JsonObject units) {
    boolean header = false;
    for (Map.Entry<String, JsonElement> entry : units.entrySet()) {
      if (!entry.getValue().isJsonObject() || !entry.getValue().getAsJsonObject().has("conditions")) {
        continue;
      }
      JsonObject conditions = entry.getValue().getAsJsonObject().getAsJsonObject("conditions");
      if (conditions == null || !conditions.has("overall") || !conditions.get("overall").isJsonObject()) {
        continue;
      }
      if (!header) {
        out.append("<h2>Named material streams</h2><table><tr><th>Stream</th><th>Mass flow</th>"
            + "<th>Pressure</th><th>Temperature</th></tr>");
        header = true;
      }
      out.append("<tr><th>").append(text(entry.getKey())).append("</th>");
      for (String key : Arrays.asList("mass flow", "pressure", "temperature")) {
        JsonElement quantity = conditions.getAsJsonObject("overall").get(key);
        out.append("<td>");
        if (quantity != null) {
          renderValue(out, quantity);
        }
        out.append("</td>");
      }
      out.append("</tr>");
    }
    if (header) {
      out.append("</table>");
    }
  }

  /**
   * Escapes user and model values for HTML text nodes.
   *
   * @param value model text
   * @return escaped text
   */
  private static String text(String value) {
    return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }

  /**
   * Renders quantities with their original units and keeps nested result groups individually expandable.
   *
   * @param out HTML document buffer
   * @param value scalar, array or result group
   */
  private static void renderValue(StringBuilder out, JsonElement value) {
    if (value.isJsonObject()) {
      JsonObject object = value.getAsJsonObject();
      if (object.size() == 2 && object.has("value") && object.get("value").isJsonPrimitive() && object.has("unit")
          && object.get("unit").isJsonPrimitive()) {
        out.append(text(object.get("value").getAsString())).append(' ').append(text(object.get("unit").getAsString()));
        return;
      }
      out.append("<table>");
      for (Map.Entry<String, JsonElement> e : object.entrySet()) {
        out.append("<tr><th>").append(text(e.getKey())).append("</th><td>");
        JsonElement child = e.getValue();
        boolean group = child.isJsonObject() && !child.getAsJsonObject().has("value");
        if (group) {
          out.append("<details><summary>Details</summary>");
        }
        renderValue(out, child);
        if (group) {
          out.append("</details>");
        }
        out.append("</td></tr>");
      }
      out.append("</table>");
    } else if (value.isJsonArray()) {
      out.append("<ol>");
      for (JsonElement item : value.getAsJsonArray()) {
        out.append("<li>");
        renderValue(out, item);
        out.append("</li>");
      }
      out.append("</ol>");
    } else {
      out.append(value.isJsonNull() ? "null" : text(value.getAsString()));
    }
  }
}
