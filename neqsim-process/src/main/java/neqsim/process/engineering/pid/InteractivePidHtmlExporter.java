package neqsim.process.engineering.pid;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.GsonBuilder;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Writes a P&amp;ID set as one HTML file with pan, zoom, tag search and tag data.
 *
 * <p>
 * The file needs no network access. It shows the rendered sheets unchanged and adds the simulated stream values, the
 * equipment sizes, the proposal data and the results of {@link PidDesignRuleCheck} for each tag.
 * </p>
 */
public final class InteractivePidHtmlExporter {
  private static final String TEMPLATE = "/neqsim/process/engineering/pid/pid-viewer.html";

  /** Prevents utility construction. */
  private InteractivePidHtmlExporter() {
  }

  /**
   * Writes the viewer.
   *
   * @param project project with a converged process
   * @param model P&amp;ID model shown on the sheets
   * @param sizing resolved sizes, or null
   * @param svgBySheetId rendered sheets in drawing order
   * @param file output file
   * @throws IOException if the file cannot be written
   */
  public static void write(EngineeringProject project, PidDesignModel model, PidSizing sizing,
      Map<String, String> svgBySheetId, Path file) throws IOException {
    if (project == null || model == null || svgBySheetId == null || svgBySheetId.isEmpty() || file == null) {
      throw new IllegalArgumentException("project, model, at least one sheet and a file are required");
    }
    StringBuilder sheets = new StringBuilder();
    for (Map.Entry<String, String> sheet : svgBySheetId.entrySet()) {
      int start = sheet.getValue().indexOf("<svg");
      if (start < 0) {
        throw new IllegalArgumentException("Sheet has no SVG content: " + sheet.getKey());
      }
      sheets.append("<div class=\"sheet\" hidden data-title=\"").append(escape(sheet.getKey())).append("\">")
          .append(sheet.getValue().substring(start)).append("</div>\n");
    }
    String title = escape(project.getName() + " - P&ID revision " + project.getRevision());
    // Gson escapes markup characters, so tag data cannot close the script element.
    String data = new GsonBuilder().create().toJson(tagData(project.getEngineeringProcessSystem(), model, sizing));
    String page = template();
    int sheetsAt = page.indexOf("@@SHEETS@@");
    int dataAt = page.indexOf("@@DATA@@");
    String result = page.substring(0, sheetsAt).replace("@@TITLE@@", title) + sheets
        + page.substring(sheetsAt + "@@SHEETS@@".length(), dataAt) + data
        + page.substring(dataAt + "@@DATA@@".length());
    Files.write(file, result.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Collects the data shown for each tag.
   *
   * @param process source process
   * @param model P&amp;ID model
   * @param sizing resolved sizes, or null
   * @return displayed values by tag
   */
  static Map<String, Map<String, Object>> tagData(ProcessSystem process, PidDesignModel model, PidSizing sizing) {
    Map<String, Map<String, Object>> result = new LinkedHashMap<String, Map<String, Object>>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      Map<String, Object> values = values(result, unit.getName());
      values.put("Type", unit.getClass().getSimpleName() + ", simulated");
      streams(values, "In", unit.getInletStreams());
      streams(values, "Out", unit.getOutletStreams());
      if (sizing != null) {
        for (Map.Entry<PidSizing.Dimension, Double> size : sizing.dimensions(unit.getName()).entrySet()) {
          values.put(label(size.getKey().name()), String.format(Locale.ROOT, "%.4g %s", size.getValue(),
              size.getKey().getUnit().substring(size.getKey().getUnit().lastIndexOf('.') + 1)));
        }
      }
    }
    for (PidElement element : model.getElements()) {
      Map<String, Object> values = values(result, element.getTag());
      if (!values.containsKey("Type")) {
        values.put("Type", label(element.getType().name()) + ", not simulated");
      }
      values.put("Equipment", element.getEquipmentTag());
      if (!element.getLineTag().isEmpty()) {
        values.put("Line", element.getLineTag());
      }
      values.put("Status", label(element.getStatus().name()));
      for (Map.Entry<String, Object> attribute : element.getAttributes().entrySet()) {
        Object value = attribute.getValue();
        if (value instanceof String || value instanceof Number) {
          values.put(attribute.getKey(), String.valueOf(value));
        }
      }
    }
    for (Map<String, String> row : PidDesignRuleCheck.run(process, model)) {
      for (String tag : row.get("subject").split(" to ")) {
        if (result.containsKey(tag)) {
          @SuppressWarnings("unchecked")
          List<String> findings = (List<String>) result.get(tag).computeIfAbsent("Rule results",
              key -> new ArrayList<String>());
          findings.add(row.get("result") + " " + row.get("rule") + ": " + row.get("message"));
        }
      }
    }
    return result;
  }

  /**
   * Returns the values of one tag.
   *
   * @param all values by tag
   * @param tag tag
   * @return mutable values
   */
  private static Map<String, Object> values(Map<String, Map<String, Object>> all, String tag) {
    return all.computeIfAbsent(tag, key -> new LinkedHashMap<String, Object>());
  }

  /**
   * Adds simulated stream values.
   *
   * @param values target
   * @param side In or Out
   * @param streams streams at that side, or null
   */
  private static void streams(Map<String, Object> values, String side, List<StreamInterface> streams) {
    if (streams == null) {
      return;
    }
    int number = 1;
    for (StreamInterface stream : streams) {
      if (stream != null) {
        values.put(side + " " + number++, String.format(Locale.ROOT, "%s: %.1f C, %.2f bara, %.0f kg/h",
            stream.getName(), stream.getTemperature("C"), stream.getPressure("bara"), stream.getFlowRate("kg/hr")));
      }
    }
  }

  /**
   * Formats an enum name.
   *
   * @param name enum name
   * @return sentence-case text
   */
  private static String label(String name) {
    return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
  }

  /**
   * Escapes text for HTML content and quoted attributes.
   *
   * @param value text
   * @return escaped text
   */
  private static String escape(String value) {
    return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  /**
   * Reads the page template.
   *
   * @return template text
   * @throws IOException if the resource is missing
   */
  private static String template() throws IOException {
    try (InputStream input = InteractivePidHtmlExporter.class.getResourceAsStream(TEMPLATE)) {
      if (input == null) {
        throw new IOException("Missing resource " + TEMPLATE);
      }
      ByteArrayOutputStream buffer = new ByteArrayOutputStream();
      byte[] block = new byte[8192];
      int count = input.read(block);
      while (count >= 0) {
        buffer.write(block, 0, count);
        count = input.read(block);
      }
      return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }
  }
}
