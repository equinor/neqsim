package neqsim.mcp.runners;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import neqsim.mcp.model.FieldUnits;

/**
 * Takes the key results out of the reply of a calculation tool, for the {@code key_results} and {@code tables} of a
 * task_solve results.json.
 *
 * <p>
 * Each tool writes its reply in its own form, so there is one method for each supported tool. The names of the results
 * end with the unit, because the report reads the unit from there. Values are copied. The only conversions are K to C
 * and W to kW, so that one flowsheet does not mix them. A number whose unit is not known is left out of the process
 * results, because a wrong unit is worse than a missing number.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class TaskKeyResults {
  /** Offset from kelvin to degrees Celsius. */
  private static final double ZERO_CELSIUS_IN_KELVIN = 273.15;

  /**
   * Quantities of an equipment report that are key results. A temperature approach is left out, because a difference in
   * K must not be changed to C like a temperature.
   */
  private static final Pattern KEY_QUANTITY = Pattern
      .compile("(?i)(?!.*(approach|difference)).*(flow|rate|temperature|pressure|duty|power|heat release).*");

  /** Conditions that are already given for the outlet of the unit upstream. */
  private static final Pattern INLET_CONDITION = Pattern.compile("(?i)(inlet|suction|feed).*");

  /** Machine and heater loads. The other numbers of an operating report are checks and dimensions. */
  private static final Pattern LOAD = Pattern.compile("(?i).*(duty|power|energy).*");

  /** Plain numbers of the equipment reports, which do not state their unit: name in the report, new name and unit. */
  private static final Map<String, String[]> PLAIN_NUMBERS = plainNumbers();

  /** Original tool reply from which values are extracted. */
  private final JsonObject reply;
  /** Selected scalar results for the task report. */
  private final JsonObject keyResults = new JsonObject();
  /** Selected tabular results for the task report. */
  private final JsonArray tables = new JsonArray();

  /**
   * Starts with no results.
   *
   * @param reply reply of the calculation tool
   */
  private TaskKeyResults(JsonObject reply) {
    this.reply = reply;
  }

  /**
   * Reads the key results of a reply.
   *
   * @param reply reply of the calculation tool
   * @param tool name of the tool that made the reply
   * @return the results, which are empty when the reply has none of the expected fields
   */
  static TaskKeyResults read(JsonObject reply, String tool) {
    TaskKeyResults results = new TaskKeyResults(reply);
    switch (tool) {
    case "runFlash":
      results.readFlash();
      break;
    case "runProcess":
      results.readProcess();
      break;
    case "runPVT":
      results.readPvt();
      break;
    case "runPipeline":
      results.readPipeline();
      break;
    case "calculateStandard":
      results.readStandard();
      break;
    case "runFieldEconomics":
      results.readEconomics();
      break;
    default:
      results.keyResults.addProperty("status", text(reply, "status", "n/a"));
      break;
    }
    return results;
  }

  /**
   * Returns the single values.
   *
   * @return values by name, with the unit at the end of the name
   */
  JsonObject getKeyResults() {
    return keyResults;
  }

  /**
   * Returns the results that are curves and not single values.
   *
   * @return tables with a title, headers and rows
   */
  JsonArray getTables() {
    return tables;
  }

  /**
   * Checks whether the reply gave any number.
   *
   * @return true when there is a table or at least one numeric value
   */
  boolean hasNumbers() {
    return !tables.isEmpty()
        || keyResults.entrySet().stream().anyMatch(entry -> ResultQuantity.number(entry.getValue()) != null);
  }

  /** Reads the conditions, density, molar mass and phase count of a flash. */
  private void readFlash() {
    JsonObject fluid = object(reply, "fluid");
    JsonObject conditions = object(fluid, "conditions");
    JsonObject overall = object(conditions, "overall");
    if (conditions.has("temperature_K")) {
      copyNumber("temperature_K", conditions, "temperature_K");
    } else {
      copyPair("temperature", overall.get("temperature"));
    }
    Double pressure = ResultQuantity.number(conditions.get("pressure_bara"));
    JsonObject reported = object(overall, "pressure");
    if (pressure == null && "bara".equals(text(reported, "unit", ""))) {
      pressure = ResultQuantity.number(reported.get("value"));
    }
    if (pressure != null) {
      keyResults.addProperty("pressure_bar", pressure);
    } else {
      copyPair("pressure", overall.get("pressure"));
    }

    JsonObject properties = object(fluid, "properties");
    copyNumber("density_kgm3", properties, "density_kgm3");
    copyNumber("molar_mass_kgmol", properties, "molarMass_kgmol");
    JsonObject molarMass = object(object(properties, "overall"), "molar mass");
    if (!keyResults.has("molar_mass_kgmol") && "kg/mol".equals(text(molarMass, "unit", ""))) {
      copyNumber("molar_mass_kgmol", molarMass, "value");
    }
    JsonObject flash = object(reply, "flash");
    if (flash.has("numberOfPhases")) {
      keyResults.add("number_of_phases", flash.get("numberOfPhases"));
    }
  }

  /**
   * Reads a flowsheet, a plant with several areas, or a pipe network.
   *
   * <p>
   * The full reply has a {@code report} with one entry for each unit. A request for a compact reply gives an
   * {@code operatingReport} instead. In a plant, both have one more level with the names of the areas.
   * </p>
   */
  private void readProcess() {
    if (field("nodes").isJsonArray() && field("elements").isJsonArray()) {
      readNetwork();
      return;
    }
    boolean plant = field("areas").isJsonArray();
    readShaftPower();
    JsonObject report = asObject(field("report"));
    JsonObject operating = asObject(field("operatingReport"));
    if (plant) {
      for (JsonElement element : field("areas").getAsJsonArray()) {
        String area = element.getAsString();
        readFlowsheet(area + ".", object(report, area), object(operating, area));
      }
    } else {
      readFlowsheet("", report, operating);
    }
  }

  /**
   * Reads the units of one flowsheet.
   *
   * @param prefix start of the result names, empty or the name of the area
   * @param report full report by unit name
   * @param operating operating report, used only when there is no full report
   */
  private void readFlowsheet(String prefix, JsonObject report, JsonObject operating) {
    for (Map.Entry<String, JsonElement> unit : report.entrySet()) {
      // The report also has the mass balance check, which is not a unit and has no name field.
      if (unit.getValue().isJsonObject() && unit.getValue().getAsJsonObject().has("name")) {
        readUnit(prefix + unit.getKey(), unit.getValue().getAsJsonObject());
      }
    }
    if (report.isEmpty()) {
      readOperatingReport(prefix, operating);
    }
  }

  /**
   * Reads one unit of a full report.
   *
   * <p>
   * There are three forms: a stream with its conditions, a list of values with their units, and plain numbers. A
   * separator has one stream for each outlet.
   * </p>
   *
   * @param unit name of the unit, with its area
   * @param entry report of the unit
   */
  private void readUnit(String unit, JsonObject entry) {
    readStream(unit, entry);
    for (Map.Entry<String, JsonElement> part : entry.entrySet()) {
      if (part.getValue().isJsonObject() && !INLET_CONDITION.matcher(part.getKey()).matches()) {
        readStream(unit + "." + part.getKey(), part.getValue().getAsJsonObject());
      }
    }
    JsonObject pairs = object(entry, "data");
    for (Map.Entry<String, JsonElement> pair : pairs.entrySet()) {
      // The duty of a pump is its shaft power, which is already there.
      if (isKeyResult(pair.getKey()) && !("duty".equals(pair.getKey()) && pairs.has("power"))) {
        copyPair(unit + "." + pair.getKey().replace(' ', '_'), pair.getValue());
      }
    }
    if (pairs.isEmpty()) {
      readPlainNumbers(unit, entry);
    }
  }

  /**
   * Reads the numbers of a unit report that has no units beside its values.
   *
   * @param unit name of the unit, with its area
   * @param entry report of the unit
   */
  private void readPlainNumbers(String unit, JsonObject entry) {
    for (Map.Entry<String, JsonElement> field : entry.entrySet()) {
      Double value = ResultQuantity.number(field.getValue());
      if (value == null) {
        continue;
      }
      String[] nameAndUnit = PLAIN_NUMBERS.get(field.getKey());
      if (nameAndUnit != null) {
        add(unit + "." + nameAndUnit[0], value, nameAndUnit[1]);
      } else if (isKeyResult(field.getKey()) && !FieldUnits.fromName(field.getKey()).isEmpty()) {
        keyResults.addProperty(unit + "." + field.getKey(), value);
      }
    }
  }

  /**
   * Reads the total flow, temperature and pressure of a stream.
   *
   * @param stream name of the stream
   * @param entry report of the stream
   */
  private void readStream(String stream, JsonObject entry) {
    JsonObject overall = object(object(entry, "conditions"), "overall");
    copyPair(stream + ".mass_flow", overall.get("mass flow"));
    copyPair(stream + ".temperature", overall.get("temperature"));
    copyPair(stream + ".pressure", overall.get("pressure"));
  }

  /**
   * Reads the compact report. It lists all streams, so only the loads of the equipment are added to them.
   *
   * @param prefix start of the result names, empty or the name of the area
   * @param operating operating report
   */
  private void readOperatingReport(String prefix, JsonObject operating) {
    for (Map.Entry<String, JsonElement> stream : object(operating, "streams").entrySet()) {
      JsonObject row = asObject(stream.getValue());
      String name = prefix + stream.getKey();
      addIfPresent(name + ".mass_flow", row.get("massFlow_kg_h"), "kg/hr");
      copyNumber(name + ".temperature_K", row, "temperature_K");
      copyNumber(name + ".pressure_bara", row, "pressure_bara");
    }
    for (Map.Entry<String, JsonElement> unit : object(operating, "equipment").entrySet()) {
      for (Map.Entry<String, JsonElement> value : asObject(unit.getValue()).entrySet()) {
        if (LOAD.matcher(value.getKey()).matches() && !FieldUnits.fromName(value.getKey()).isEmpty()) {
          copyNumber(prefix + unit.getKey() + "." + value.getKey(), asObject(unit.getValue()), value.getKey());
        }
      }
    }
  }

  /**
   * Reads the shaft power of compressors, expanders and pumps. The full report gives it without a unit, in kW for a
   * compressor and in W for a pump, so it is taken from the utilization snapshot, where it is always in kW.
   */
  private void readShaftPower() {
    JsonElement units = asObject(field("utilizationSnapshot")).get("units");
    if (units == null || !units.isJsonArray()) {
      return;
    }
    for (JsonElement element : units.getAsJsonArray()) {
      JsonObject unit = asObject(element);
      String area = text(unit, "area", "");
      String name = (area.isEmpty() ? "" : area + ".") + text(unit, "name", "");
      copyNumber(name + ".power_kW", unit, "power_kW");
    }
  }

  /** Reads a pipe or well network: the rate, the node conditions, and the flow and pressure drop of each element. */
  private void readNetwork() {
    JsonObject network = new JsonObject();
    network.add("netSourceRate_kg_s", field("netSourceRate_kg_s"));
    network.add("totalWellRate_kg_s", field("totalWellRate_kg_s"));
    copyNumber("net_source_rate_kg_s", network, "netSourceRate_kg_s");
    copyNumber("total_well_rate_kg_s", network, "totalWellRate_kg_s");
    for (JsonElement element : field("nodes").getAsJsonArray()) {
      JsonObject node = asObject(element);
      copyNumber(text(node, "name", "node") + ".pressure_bara", node, "pressure_bara");
      copyNumber(text(node, "name", "node") + ".temperature_C", node, "temperature_C");
    }
    for (JsonElement element : field("elements").getAsJsonArray()) {
      JsonObject pipe = asObject(element);
      copyNumber(text(pipe, "name", "element") + ".mass_flow_kg_s", pipe, "flow_kg_s");
      copyNumber(text(pipe, "name", "element") + ".pressure_drop_bar", pipe, "pressureDrop_bar");
    }
  }

  /** Reads the saturation point, the separator test results and the curves of a PVT experiment. */
  private void readPvt() {
    JsonObject data = object(reply, "data");
    copyText("experiment_type", reply, "experiment");
    copyText("saturation_point_type", data, "saturationPointType");
    copyNumber("saturation_pressure_bar", data, "saturationPressure_bara");
    copyNumber("saturation_temperature_C", data, "saturationTemperature_C");
    copyNumber("total_GOR_Sm3_m3", data, "totalGOR");
    copyNumber("stock_tank_GOR_Sm3_m3", data, "stockTankGOR");
    copyNumber("stock_tank_oil_density_kg_m3", data, "stockTankOilDensity");
    copyNumber("stock_tank_gas_gravity", data, "stockTankGasGravity");
    copyNumber("Bo_at_bubble_point", data, "BoAtBubblePoint");
    addCurveTable(text(reply, "experiment", "PVT") + " results", data);
  }

  /**
   * Makes one table of all curves with the same number of points as the pressure steps, or as the injection steps of a
   * swelling test.
   *
   * @param title title of the table
   * @param data experiment results
   */
  private void addCurveTable(String title, JsonObject data) {
    String steps = data.has("cumulativeMolePercInjected") ? "cumulativeMolePercInjected" : "pressures_bara";
    if (!data.has(steps) || !data.get(steps).isJsonArray() || data.getAsJsonArray(steps).isEmpty()) {
      return;
    }
    int size = data.getAsJsonArray(steps).size();
    Set<String> columns = new LinkedHashSet<>();
    columns.add(steps);
    for (Map.Entry<String, JsonElement> entry : data.entrySet()) {
      // "Yf actor" is an old misspelling of Yfactor, and the reply has both.
      if (entry.getValue().isJsonArray() && entry.getValue().getAsJsonArray().size() == size
          && !"Yf actor".equals(entry.getKey())) {
        columns.add(entry.getKey());
      }
    }
    if (columns.size() == 1) {
      return;
    }
    JsonArray headers = new JsonArray();
    for (String column : columns) {
      String unit = text(object(data, "units"), column, "");
      boolean stated = unit.isEmpty() || !FieldUnits.fromName(column).isEmpty();
      headers.add(stated ? column : column + " [" + unit + "]");
    }
    JsonArray rows = new JsonArray();
    for (int i = 0; i < size; i++) {
      JsonArray row = new JsonArray();
      for (String column : columns) {
        // A property of a phase that is not there is null, and gives an empty cell.
        Double value = ResultQuantity.number(data.getAsJsonArray(column).get(i));
        row.add(value == null ? new JsonPrimitive("") : new JsonPrimitive(value));
      }
      rows.add(row);
    }
    JsonObject table = new JsonObject();
    table.addProperty("title", title);
    table.add("headers", headers);
    table.add("rows", rows);
    tables.add(table);
  }

  /** Reads the end conditions of a pipeline. The two solvers use different names for them. */
  private void readPipeline() {
    JsonObject data = object(reply, "data");
    copyNumber("inlet_pressure_bar", data, "inletPressure_bara", "inletPressureBara");
    copyNumber("outlet_pressure_bar", data, "outletPressure_bara", "outletPressureBara");
    copyNumber("pressure_drop_bar", data, "pressureDrop_bara", "pressureDropBar");
    copyNumber("inlet_temperature_C", data, "inletTemperature_C", "inletTemperatureC");
    copyNumber("outlet_temperature_C", data, "outletTemperature_C", "outletTemperatureC");
    copyNumber("maximum_mixture_velocity_m_s", data, "maximumMixtureVelocityMS");
    copyNumber("erosional_velocity_ratio", data, "erosionalVelocityRatio");
    copyNumber("liquid_inventory_m3", data, "liquidInventoryM3");
  }

  /** Copies all results of a standard, which already have the names of the standard. */
  private void readStandard() {
    JsonObject results = object(reply, "results");
    if (results.isEmpty()) {
      results = object(reply, reply.has("properties") ? "properties" : "data");
    }
    for (Map.Entry<String, JsonElement> entry : results.entrySet()) {
      keyResults.add(entry.getKey(), entry.getValue());
    }
  }

  /** Reads the economic indicators of a cash flow, or the volume of a production profile. */
  private void readEconomics() {
    JsonObject data = object(reply, "data");
    copyNumber("npv_musd", data, "npv_Musd");
    Double rateOfReturn = ResultQuantity.number(data.get("irr"));
    if (rateOfReturn != null) {
      keyResults.addProperty("irr_pct", 100.0 * rateOfReturn);
    }
    copyNumber("payback_years", data, "paybackYears");
    copyNumber("total_revenue_musd", data, "totalRevenue_Musd");
    copyNumber("total_capex_musd", data, "totalCapex_Musd");
    copyNumber("total_tax_musd", data, "totalTax_Musd");
    copyNumber("breakeven_oil_price_usd_per_bbl", data, "breakevenOilPrice_usdPerBbl");
    copyNumber("breakeven_gas_price_usd_per_Sm3", data, "breakevenGasPrice_usdPerSm3");
    copyText("decline_type", data, "declineType");
    copyNumber("initial_rate_bbl_per_day", data, "initialRate_bblPerDay");
    copyNumber("total_volume_MMbbl", data, "totalVolume_MMbbl");
  }

  /**
   * Checks whether a field of an equipment report is an outlet condition or a load.
   *
   * @param name field name
   * @return true for a key result
   */
  private static boolean isKeyResult(String name) {
    return KEY_QUANTITY.matcher(name).matches() && !INLET_CONDITION.matcher(name).matches();
  }

  /**
   * Lists the plain numbers of the equipment reports in {@code neqsim.process.util.monitor}.
   *
   * @return new name and unit, by the name in the report
   */
  private static Map<String, String[]> plainNumbers() {
    Map<String, String[]> numbers = new LinkedHashMap<>();
    // Compressors, expanders and pumps
    numbers.put("massflow", new String[] {"mass_flow", "kg/hr"});
    numbers.put("dischargeTemperature", new String[] {"discharge_temperature", "C"});
    numbers.put("dischargePressure", new String[] {"discharge_pressure", "bara"});
    // Pipes
    numbers.put("outletMassFlow", new String[] {"outlet_mass_flow", "kg/hr"});
    numbers.put("outletTemperature", new String[] {"outlet_temperature", "C"});
    numbers.put("outletPressure", new String[] {"outlet_pressure", "bara"});
    // Heat exchangers with two streams
    numbers.put("dischargeTemperature1", new String[] {"discharge_temperature_1", "C"});
    numbers.put("dischargeTemperature2", new String[] {"discharge_temperature_2", "C"});
    numbers.put("duty", new String[] {"duty", "W"});
    // Turboexpanders. "compresor" is the spelling in the report.
    numbers.put("powerExpander", new String[] {"expander_power", "W"});
    numbers.put("powerCompressor", new String[] {"compressor_power", "W"});
    numbers.put("expanderDischargeTemperature", new String[] {"expander_discharge_temperature", "C"});
    numbers.put("expanderDischargePressure", new String[] {"expander_discharge_pressure", "bara"});
    numbers.put("compresorDischargeTemperature", new String[] {"compressor_discharge_temperature", "C"});
    numbers.put("compresorDischargePressure", new String[] {"compressor_discharge_pressure", "bara"});
    return numbers;
  }

  /**
   * Adds a {@code {value, unit}} pair. A pair without a unit is left out.
   *
   * @param name result name without the unit
   * @param pair value and unit, or null
   */
  private void copyPair(String name, JsonElement pair) {
    JsonObject quantity = asObject(pair);
    String unit = text(quantity, "unit", "");
    if (!unit.isEmpty()) {
      addIfPresent(name, quantity.get("value"), unit);
    }
  }

  /**
   * Copies the first finite number that is found. A target name in K is changed to C.
   *
   * @param target result name with the unit
   * @param source object to read
   * @param names accepted field names
   */
  private void copyNumber(String target, JsonObject source, String... names) {
    for (String name : names) {
      Double value = ResultQuantity.number(source.get(name));
      if (value != null) {
        if (target.endsWith("_K")) {
          add(target.substring(0, target.length() - 2), value, "K");
        } else {
          keyResults.addProperty(target, value);
        }
        return;
      }
    }
  }

  /**
   * Copies a text.
   *
   * @param target result name
   * @param source object to read
   * @param name field name
   */
  private void copyText(String target, JsonObject source, String name) {
    String value = text(source, name, "");
    if (!value.isEmpty()) {
      keyResults.addProperty(target, value);
    }
  }

  /**
   * Adds a number when it is there and finite.
   *
   * @param name result name without the unit
   * @param value number, also as text, or null
   * @param unit unit of the number
   */
  private void addIfPresent(String name, JsonElement value, String unit) {
    Double number = ResultQuantity.number(value);
    if (number != null) {
      add(name, number, unit);
    }
  }

  /**
   * Adds a number with its unit at the end of the name.
   *
   * @param name result name without the unit
   * @param value number
   * @param unit unit of the number
   */
  private void add(String name, double value, String unit) {
    if ("K".equals(unit)) {
      keyResults.addProperty(name + "_C", value - ZERO_CELSIUS_IN_KELVIN);
    } else if ("W".equals(unit)) {
      keyResults.addProperty(name + "_kW", value / 1000.0);
    } else {
      keyResults.addProperty(name + "_" + unit.replace('/', '_'), value);
    }
  }

  /**
   * Finds a field of the reply. The response envelope can hold it at the top, in {@code data}, or in both.
   *
   * @param name field name
   * @return the value, or JSON null
   */
  private JsonElement field(String name) {
    JsonElement value = reply.has(name) ? reply.get(name) : object(reply, "data").get(name);
    return value == null ? JsonNull.INSTANCE : value;
  }

  /**
   * Reads an object field.
   *
   * @param source object to read
   * @param name field name
   * @return the object, or an empty one
   */
  private static JsonObject object(JsonObject source, String name) {
    return asObject(source.get(name));
  }

  /**
   * Reads an element as an object.
   *
   * @param element JSON element, or null
   * @return the object, or an empty one when the element is something else
   */
  private static JsonObject asObject(JsonElement element) {
    return element != null && element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
  }

  /**
   * Reads a text field.
   *
   * @param source object to read
   * @param name field name
   * @param fallback text for a field that is absent or is not a single value
   * @return the text
   */
  private static String text(JsonObject source, String name, String fallback) {
    JsonElement value = source.get(name);
    return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
  }
}
