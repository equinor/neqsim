package neqsim.mcp.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Writes the results of a calculation as Markdown tables: single values, lists of objects, columns of numbers and
 * nested groups.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class MarkdownResults {
  /** Fields that are about the reply and not results. */
  private static final Set<String> SKIPPED = new LinkedHashSet<>(
      Arrays.asList("status", "provenance", "validation", "qualityGate", "warnings", "errors", "apiVersion", "tool",
          "schemaVersion", "timestamp", "processDefinition", "pythonScript", "svg", "conclusions", "units", "input",
          "inputs", "inputSummary", "feed", "parameters", "designReport", "utilizationSnapshot", "tagName"));

  /** Highest number of rows in one table. */
  private static final int TABLE_ROWS = 40;

  /** Highest number of rows in all tables. */
  private static final int ALL_ROWS = 400;

  /** Highest number of columns in one table. */
  private static final int COLUMNS = 8;

  /** Deepest group that is written. */
  private static final int DEEPEST = 5;

  /** Markdown text. */
  private final StringBuilder text;

  /** Rows that are written. */
  private int rows;

  /** True when something is left out. */
  private boolean shortened;

  /**
   * Creates a writer.
   *
   * @param text Markdown text to extend
   */
  public MarkdownResults(StringBuilder text) {
    this.text = text;
  }

  /**
   * Writes the results.
   *
   * @param results result object
   * @return number of table rows that are written
   */
  public int write(JsonObject results) {
    JsonObject rest = results.deepCopy();
    if (rest.has("report") && rest.get("report").isJsonObject()) {
      writeProcess(rest.getAsJsonObject("report"));
      rest.remove("report");
    }
    writeGroup("", rest, 3);
    if (shortened) {
      text.append(
          "_Long tables and deep groups are shortened. The full result is in the data of the calculation._\n\n");
    }
    return rows;
  }

  /**
   * Writes the report of a process: streams, results of each unit and mass balance.
   *
   * @param report report by unit name
   */
  private void writeProcess(JsonObject report) {
    JsonArray streams = new JsonArray();
    JsonObject units = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : report.entrySet()) {
      if (!entry.getValue().isJsonObject()) {
        continue;
      }
      JsonObject unit = entry.getValue().getAsJsonObject();
      addStream(streams, entry.getKey(), unit);
      JsonObject own = new JsonObject();
      for (Map.Entry<String, JsonElement> field : unit.entrySet()) {
        boolean stream = field.getValue().isJsonObject() && field.getValue().getAsJsonObject().has("conditions");
        if (stream) {
          addStream(streams, entry.getKey() + ", " + field.getKey(), field.getValue().getAsJsonObject());
        } else if (!Arrays.asList("conditions", "properties", "composition", "name").contains(field.getKey())) {
          own.add(field.getKey(), field.getValue());
        }
      }
      units.add(entry.getKey(), own);
    }
    if (streams.size() > 0) {
      text.append("### Streams\n\n");
      writeObjects(streams, new JsonObject());
    }
    writeGroup("", units, 3);
  }

  /**
   * Adds the conditions of a stream.
   *
   * @param streams rows to extend
   * @param name stream name
   * @param stream stream report
   */
  private static void addStream(JsonArray streams, String name, JsonObject stream) {
    if (!stream.has("conditions") || !stream.get("conditions").isJsonObject()
        || !stream.getAsJsonObject("conditions").has("overall")) {
      return;
    }
    JsonObject overall = stream.getAsJsonObject("conditions").getAsJsonObject("overall");
    JsonObject row = new JsonObject();
    row.addProperty("stream", name);
    for (String field : new String[] {"temperature", "pressure", "mass flow", "molar flow", "enthalpy"}) {
      if (overall.has(field)) {
        JsonObject value = overall.getAsJsonObject(field);
        row.add(field + " (" + value.get("unit").getAsString() + ")", value.get("value"));
      }
    }
    streams.add(row);
  }

  /**
   * Writes one group and the groups inside it.
   *
   * @param name group name, empty for the outer group
   * @param group values of the group
   * @param level heading level
   */
  private void writeGroup(String name, JsonObject group, int level) {
    JsonObject units = group.has("units") && group.get("units").isJsonObject() ? group.getAsJsonObject("units")
        : new JsonObject();
    List<String[]> values = new ArrayList<>();
    Map<Integer, Map<String, JsonArray>> columns = new LinkedHashMap<>();
    Map<String, JsonElement> inner = new LinkedHashMap<>();
    for (Map.Entry<String, JsonElement> entry : group.entrySet()) {
      JsonElement value = entry.getValue();
      if (SKIPPED.contains(entry.getKey()) || value.isJsonNull()) {
        continue;
      }
      if (value.isJsonPrimitive()) {
        values.add(new String[] {entry.getKey(), show(value), valueUnit(entry.getKey(), value, units)});
      } else if (isValueWithUnit(value)) {
        JsonObject pair = value.getAsJsonObject();
        values.add(new String[] {entry.getKey(), show(pair.get("value")), show(pair.get("unit"))});
      } else if (value.isJsonArray() && value.getAsJsonArray().size() > 0) {
        JsonArray array = value.getAsJsonArray();
        if (array.get(0).isJsonObject()) {
          inner.put(entry.getKey(), value);
        } else if (isNumber(array.get(0)) && array.size() > 1) {
          columns.computeIfAbsent(array.size(), size -> new LinkedHashMap<>()).put(entry.getKey(), array);
        } else {
          values.add(new String[] {entry.getKey(), show(value), unit(entry.getKey(), units)});
        }
      } else if (value.isJsonObject() && value.getAsJsonObject().size() > 0) {
        inner.put(entry.getKey(), value);
      }
    }
    if (values.isEmpty() && columns.isEmpty() && inner.isEmpty()) {
      return;
    }
    if (!name.isEmpty()) {
      text.append("######".substring(0, Math.min(level, 6))).append(' ').append(name).append("\n\n");
    }
    if (!values.isEmpty()) {
      startTable(Arrays.asList("Result", "Value", "Unit"));
      for (String[] value : values) {
        addRow(Arrays.asList(value));
      }
      text.append('\n');
    }
    for (Map<String, JsonArray> table : columns.values()) {
      writeColumns(table, units);
    }
    for (Map.Entry<String, JsonElement> entry : inner.entrySet()) {
      int next = name.isEmpty() ? level : level + 1;
      if (next > 3 + DEEPEST || rows >= ALL_ROWS) {
        shortened = true;
      } else if (entry.getValue().isJsonArray()) {
        text.append("######".substring(0, Math.min(next, 6))).append(' ').append(entry.getKey()).append("\n\n");
        writeObjects(entry.getValue().getAsJsonArray(), units);
      } else {
        writeGroup(entry.getKey(), entry.getValue().getAsJsonObject(), next);
      }
    }
  }

  /**
   * Writes a list of objects as a table with one row for each.
   *
   * @param objects list of objects
   * @param units units by field name
   */
  private void writeObjects(JsonArray objects, JsonObject units) {
    Map<String, Boolean> names = new LinkedHashMap<>();
    for (JsonElement element : objects) {
      if (element.isJsonObject()) {
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
          boolean simple = entry.getValue().isJsonPrimitive() || isValueWithUnit(entry.getValue());
          if (simple && !SKIPPED.contains(entry.getKey())) {
            names.put(entry.getKey(), true);
          }
        }
      }
    }
    List<String> shown = new ArrayList<>(names.keySet());
    if (shown.size() > COLUMNS) {
      shown = shown.subList(0, COLUMNS);
      shortened = true;
    }
    if (shown.isEmpty()) {
      writeInnerGroups(objects);
      return;
    }
    List<String> headers = new ArrayList<>();
    for (String name : shown) {
      String unit = unit(name, units);
      headers.add(unit.isEmpty() ? name : name + " (" + unit + ")");
    }
    startTable(headers);
    for (int i = 0; i < objects.size(); i++) {
      if (i >= TABLE_ROWS || rows >= ALL_ROWS) {
        shortened = true;
        break;
      }
      List<String> cells = new ArrayList<>();
      for (String name : shown) {
        JsonElement value = objects.get(i).isJsonObject() ? objects.get(i).getAsJsonObject().get(name) : null;
        if (value != null && isValueWithUnit(value)) {
          JsonObject pair = value.getAsJsonObject();
          cells.add(show(pair.get("value")) + " " + show(pair.get("unit")));
        } else {
          cells.add(value == null ? "" : show(value));
        }
      }
      addRow(cells);
    }
    text.append('\n');
    writeInnerGroups(objects);
  }

  /**
   * Writes the groups and lists inside each object of a list, which have no place in the table.
   *
   * @param objects list of objects
   */
  private void writeInnerGroups(JsonArray objects) {
    for (int i = 0; i < objects.size(); i++) {
      if (!objects.get(i).isJsonObject()) {
        continue;
      }
      JsonObject inner = new JsonObject();
      for (Map.Entry<String, JsonElement> entry : objects.get(i).getAsJsonObject().entrySet()) {
        if (!entry.getValue().isJsonPrimitive() && !isValueWithUnit(entry.getValue())) {
          inner.add(entry.getKey(), entry.getValue());
        }
      }
      if (rows >= ALL_ROWS) {
        shortened |= inner.size() > 0;
      } else {
        writeGroup("Case " + (i + 1), inner, 5);
      }
    }
  }

  /**
   * Writes lists of numbers with the same length as columns. A long table is written with evenly spread rows.
   *
   * @param table lists by name
   * @param units units by field name
   */
  private void writeColumns(Map<String, JsonArray> table, JsonObject units) {
    List<String> names = new ArrayList<>(table.keySet());
    for (int start = 0; start < names.size(); start += COLUMNS) {
      List<String> shown = names.subList(start, Math.min(start + COLUMNS, names.size()));
      List<String> headers = new ArrayList<>();
      headers.add("No.");
      for (String name : shown) {
        String unit = unit(name, units);
        headers.add(unit.isEmpty() ? name : name + " (" + unit + ")");
      }
      startTable(headers);
      int size = table.get(names.get(0)).size();
      int count = Math.min(size, 25);
      shortened |= size > count;
      for (int i = 0; i < count; i++) {
        int index = count == 1 ? 0 : (int) Math.round(i * (size - 1.0) / (count - 1.0));
        List<String> cells = new ArrayList<>();
        cells.add(Integer.toString(index + 1));
        for (String name : shown) {
          cells.add(show(table.get(name).get(index)));
        }
        addRow(cells);
      }
      text.append('\n');
    }
  }

  /**
   * Starts a table.
   *
   * @param headers column titles
   */
  private void startTable(List<String> headers) {
    addCells(headers);
    text.append('|');
    for (int i = 0; i < headers.size(); i++) {
      text.append("---|");
    }
    text.append('\n');
  }

  /**
   * Writes a table row.
   *
   * @param cells texts of the row
   */
  private void addRow(List<String> cells) {
    addCells(cells);
    rows++;
  }

  /**
   * Writes cells.
   *
   * @param cells texts of the cells
   */
  private void addCells(List<String> cells) {
    text.append('|');
    for (String cell : cells) {
      text.append(' ').append(cell.replace("|", "\\|").replace("\r", "").replace('\n', ' ')).append(" |");
    }
    text.append('\n');
  }

  /**
   * Shows a value. Numbers get at most six significant digits.
   *
   * @param value JSON value
   * @return text
   */
  public static String show(JsonElement value) {
    if (value == null || value.isJsonNull()) {
      return "-";
    }
    if (value.isJsonArray()) {
      List<String> parts = new ArrayList<>();
      for (JsonElement part : value.getAsJsonArray()) {
        parts.add(show(part));
      }
      return String.join(", ", parts);
    }
    if (!value.isJsonPrimitive()) {
      return value.toString();
    }
    String raw = value.getAsString();
    try {
      double number = Double.parseDouble(raw);
      if (!Double.isFinite(number) || number == Math.rint(number) && Math.abs(number) < 1.0e9) {
        return Double.isFinite(number) ? Long.toString((long) number) : "not available";
      }
      double size = Math.abs(number);
      if (size < 1.0e-4 || size >= 1.0e9) {
        return String.format(java.util.Locale.US, "%.5e", number);
      }
      return new java.math.BigDecimal(number).round(new java.math.MathContext(6)).stripTrailingZeros().toPlainString();
    } catch (NumberFormatException ex) {
      return raw;
    }
  }

  /**
   * Finds the unit of a field.
   *
   * @param name field name
   * @param units units by field name
   * @return unit, empty when it is only in the field name
   */
  private static String unit(String name, JsonObject units) {
    return units.has(name) && units.get(name).isJsonPrimitive() ? units.get(name).getAsString() : "";
  }

  /**
   * Finds the unit of a single value, given in the results or said by the field name.
   *
   * @param name field name
   * @param value value of the field
   * @param units units by field name
   * @return unit, empty when it is not known
   */
  private static String valueUnit(String name, JsonElement value, JsonObject units) {
    String given = unit(name, units);
    if (!given.isEmpty() || !isNumber(value)) {
      return given;
    }
    String stated = FieldUnits.fromName(name);
    return stated.isEmpty() && FieldUnits.lacksUnit(name, value.getAsDouble()) ? FieldUnits.NOT_STATED : stated;
  }

  /**
   * Checks for a number.
   *
   * @param value JSON value
   * @return true for a number
   */
  private static boolean isNumber(JsonElement value) {
    return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber();
  }

  /**
   * Checks for an object with only value and unit.
   *
   * @param value JSON value
   * @return true for a value with unit
   */
  private static boolean isValueWithUnit(JsonElement value) {
    return value.isJsonObject() && value.getAsJsonObject().size() == 2 && value.getAsJsonObject().has("value")
        && value.getAsJsonObject().has("unit") && value.getAsJsonObject().get("value").isJsonPrimitive();
  }
}
