package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Engineering validation layer that checks simulation results against industry design rules, physical constraints, and
 * best-practice ranges.
 *
 * <p>
 * Validation is applied post-simulation to flag issues like compressor efficiency out of range, separator residence
 * time too low, approach temperatures below minimum, hydrate risk, etc. Each check has a severity (ERROR, WARNING,
 * INFO) and a remediation hint.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class EngineeringValidator {

  /** Largest accepted mass balance error as a fraction, the same limit as in the process mass balance check. */
  private static final double MASS_BALANCE_LIMIT = 1.0e-3;

  /** Shared Gson instance used to parse simulation results and serialize findings. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private EngineeringValidator() {
  }

  /**
   * Validates simulation results JSON against engineering rules.
   *
   * @param resultsJson JSON from any runner (process, pipeline, flash, etc.)
   * @param context optional context string ("process", "flash", "pipeline", "compressor", etc.)
   * @return JSON with validation findings
   */
  public static String validate(String resultsJson, String context) {
    List<ValidationFinding> findings = new ArrayList<ValidationFinding>();
    Set<String> checks = new LinkedHashSet<String>();

    try {
      JsonObject response = JsonParser.parseString(resultsJson).getAsJsonObject();
      checkCalculationStatus(response, findings);
      JsonObject results = ResultQuantity.resultsOf(response);

      // Apply all applicable rule sets
      checkTemperatureRanges(results, findings, checks);
      checkPressureRanges(results, findings, checks);
      checkCompressorRules(results, context, findings, checks);
      checkUnits(results, context, findings, checks);
      checkSeparatorRules(results, findings, checks);
      checkPhaseRules(results, findings, checks);
      checkMassBalance(results, findings, checks);
      checkEnergyBalance(results, findings, checks);

    } catch (Exception e) {
      findings.add(new ValidationFinding("PARSE_ERROR", Severity.ERROR,
          "Could not parse results for validation: " + e.getMessage(), "Ensure results JSON is well-formed"));
    }

    return buildReport(findings, checks, context);
  }

  /**
   * Reports a calculation that failed or did not converge, as told by the result itself. This is not counted as a check
   * of the numbers.
   *
   * @param response tool response
   * @param findings the findings list
   */
  private static void checkCalculationStatus(JsonObject response, List<ValidationFinding> findings) {
    String status = textOf(response, "status");
    if ("error".equalsIgnoreCase(status) || "failed".equalsIgnoreCase(status)) {
      findings.add(new ValidationFinding("CALCULATION_FAILED", Severity.ERROR,
          ("The calculation failed. " + textOf(response, "message")).trim(),
          "Correct the input and run the calculation again. There is no result to validate."));
    }
    if (response.has("qualityGate") && response.get("qualityGate").isJsonObject()) {
      JsonObject gate = response.getAsJsonObject("qualityGate");
      String verdict = textOf(gate, "verdict");
      if ("failed".equalsIgnoreCase(verdict)) {
        findings.add(new ValidationFinding("QUALITY_GATE_FAILED", Severity.ERROR,
            ("The calculation failed its own quality gate. " + textOf(gate, "summary")).trim(),
            "Solve what the quality gate reports first."));
      } else if ("warning".equalsIgnoreCase(verdict)) {
        findings.add(new ValidationFinding("QUALITY_GATE_WARNING", Severity.WARNING,
            ("The calculation has a warning from its own quality gate. " + textOf(gate, "summary")).trim(),
            "Read the warnings of the result."));
      }
    }
    if (hasUnconvergedPart(response)) {
      findings.add(new ValidationFinding("NOT_CONVERGED", Severity.ERROR, "Simulation did not converge",
          "Try different initial conditions, relaxation, or a simpler thermodynamic model"));
    }
  }

  /**
   * Reads a text field.
   *
   * @param object JSON object
   * @param field name of the field
   * @return the text, or an empty text when it is not there
   */
  private static String textOf(JsonObject object, String field) {
    return isString(object.get(field)) ? object.get(field).getAsString() : "";
  }

  /**
   * Searches for {@code "converged": false}.
   *
   * @param element JSON element
   * @return true when any part of the result did not converge
   */
  private static boolean hasUnconvergedPart(JsonElement element) {
    if (element.isJsonArray()) {
      for (JsonElement child : element.getAsJsonArray()) {
        if (hasUnconvergedPart(child)) {
          return true;
        }
      }
    } else if (element.isJsonObject()) {
      for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
        boolean flag = "converged".equals(entry.getKey()) && entry.getValue().isJsonPrimitive();
        if (flag && "false".equalsIgnoreCase(entry.getValue().getAsString()) || hasUnconvergedPart(entry.getValue())) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Applies the pressure, temperature and duty rules to one unit at a time.
   *
   * <p>
   * Results without equipment types are read as one unit, of the type that the context names.
   * </p>
   *
   * @param results the results JSON
   * @param context the validation context, or null
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkUnits(JsonObject results, String context, List<ValidationFinding> findings,
      Set<String> checks) {
    Map<String, String> unitTypes = new LinkedHashMap<String, String>();
    collectUnitTypes(results, unitTypes);
    if (unitTypes.isEmpty()) {
      String subject = context == null ? "" : context.toLowerCase(Locale.ROOT);
      if (subject.contains("valve")) {
        checkValve("Valve", results, findings, checks);
      } else if (subject.contains("compressor")) {
        checkCompressorPressures("Compressor", results, findings, checks);
      }
      checkDischargeTemperature("Compressor", results, findings, checks);
      checkHeatExchangerRules(results, findings, checks);
      checkPipelineRules("Pipeline", results, findings, checks);
      return;
    }
    for (Map.Entry<String, String> unit : unitTypes.entrySet()) {
      List<JsonObject> sections = new ArrayList<JsonObject>();
      collectUnitSections(results, unit.getKey(), sections);
      JsonObject values = new JsonObject();
      for (int i = 0; i < sections.size(); i++) {
        values.add("section" + i, sections.get(i));
      }
      String type = unit.getValue().toLowerCase(Locale.ROOT);
      String label = unit.getValue() + " '" + unit.getKey() + "'";
      if (isCompressorType(type)) {
        checkCompressorPressures(label, values, findings, checks);
        checkDischargeTemperature(label, values, findings, checks);
      } else if (type.endsWith("valve")) {
        checkValve(label, values, findings, checks);
      } else if (type.endsWith("heatexchanger")) {
        checkApproach(label, values, findings, checks);
      } else if (type.endsWith("heater") || type.endsWith("cooler")) {
        checkDutySign(label, type.endsWith("cooler"), values, findings, checks);
      } else if (type.contains("pipe")) {
        checkPipelineRules(label, values, findings, checks);
      }
    }
  }

  /**
   * Validates a specific equipment type with targeted rules.
   *
   * @param equipmentJson JSON describing the equipment
   * @param equipmentType the equipment type (compressor, separator, heatExchanger, etc.)
   * @return JSON with validation findings
   */
  public static String validateEquipment(String equipmentJson, String equipmentType) {
    List<ValidationFinding> findings = new ArrayList<ValidationFinding>();
    Set<String> checks = new LinkedHashSet<String>();

    try {
      JsonObject eq = JsonParser.parseString(equipmentJson).getAsJsonObject();

      if ("compressor".equalsIgnoreCase(equipmentType)) {
        checkCompressorDesign(eq, findings, checks);
      } else if ("separator".equalsIgnoreCase(equipmentType)) {
        checkSeparatorRules(eq, findings, checks);
      } else if ("heatExchanger".equalsIgnoreCase(equipmentType) || "cooler".equalsIgnoreCase(equipmentType)
          || "heater".equalsIgnoreCase(equipmentType)) {
        checkHeatExchangerRules(eq, findings, checks);
      } else if ("pipeline".equalsIgnoreCase(equipmentType) || "pipe".equalsIgnoreCase(equipmentType)) {
        checkPipelineRules("Pipeline", eq, findings, checks);
      } else if ("valve".equalsIgnoreCase(equipmentType)) {
        checkValve("Valve", eq, findings, checks);
      }
    } catch (Exception e) {
      findings.add(new ValidationFinding("VALIDATION_ERROR", Severity.WARNING, "Validation failed: " + e.getMessage(),
          "Check equipment JSON format"));
    }

    return buildReport(findings, checks, equipmentType);
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Temperature checks
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks all temperatures against physical and practical limits.
   *
   * @param results the results JSON
   * @param findings the findings list to append to
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkTemperatureRanges(JsonObject results, List<ValidationFinding> findings, Set<String> checks) {
    Map<String, Double> temperatures = ResultQuantity.findAll(results, ResultQuantity.Kind.TEMPERATURE, "temperature",
        "inletTemperature", "outletTemperature", "suctionTemperature", "dischargeTemperature");
    if (temperatures.isEmpty()) {
      return;
    }
    checks.add("TEMPERATURE_RANGE");
    Map.Entry<String, Double> coldest = Collections.min(temperatures.entrySet(), Map.Entry.comparingByValue());
    Map.Entry<String, Double> warmest = Collections.max(temperatures.entrySet(), Map.Entry.comparingByValue());
    if (coldest.getValue() < -273.15 || warmest.getValue() > 1500.0) {
      Map.Entry<String, Double> wrong = coldest.getValue() < -273.15 ? coldest : warmest;
      findings.add(new ValidationFinding(
          "OUT_OF_RANGE", Severity.ERROR, "Temperature out of physical range: " + wrong.getKey() + " = "
              + wrong.getValue() + " C (valid: -273.15 to 1500.0)",
          "Verify temperature input is in correct units (Kelvin vs Celsius)"));
    }
    if (coldest.getValue() < -40.0) {
      findings.add(new ValidationFinding("LOW_TEMPERATURE", Severity.WARNING,
          String.format(Locale.ROOT, "Temperature below -40C (%.1fC, %s) may require special metallurgy ",
              coldest.getValue(), coldest.getKey()) + "(low-temp carbon steel or SS)",
          "Check material selection per NORSOK M-001/ASTM A333"));
    }
  }

  /**
   * Checks the temperature after compression.
   *
   * @param label name of the compressor
   * @param values results of the compressor
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkDischargeTemperature(String label, JsonObject values, List<ValidationFinding> findings,
      Set<String> checks) {
    Double temperature = ResultQuantity.find(values, ResultQuantity.Kind.TEMPERATURE, "dischargeTemperature",
        "outletTemperature");
    if (temperature == null) {
      return;
    }
    checks.add("DISCHARGE_TEMPERATURE");
    if (temperature > 200.0) {
      findings.add(new ValidationFinding("HIGH_DISCHARGE_TEMP", Severity.WARNING,
          label + String.format(Locale.ROOT, " discharge temperature %.1fC exceeds typical limit of 200C", temperature),
          "Consider adding intercooling or reducing compression ratio"));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Pressure checks
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks the lowest and the highest pressure against physical and practical limits.
   *
   * @param results the results JSON
   * @param findings the findings list to append to
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkPressureRanges(JsonObject results, List<ValidationFinding> findings, Set<String> checks) {
    Map<String, Double> pressures = ResultQuantity.findAll(results, ResultQuantity.Kind.PRESSURE, "pressure",
        "inletPressure", "outletPressure", "suctionPressure", "dischargePressure");
    if (pressures.isEmpty()) {
      return;
    }
    checks.add("PRESSURE_RANGE");
    double lowest = Collections.min(pressures.values());
    double highest = Collections.max(pressures.values());
    if (lowest < 0.0) {
      findings.add(new ValidationFinding("NEGATIVE_PRESSURE", Severity.ERROR,
          "Pressure is negative: " + lowest + " bara", "Pressure must be positive. Check units and input values."));
    } else if (lowest < 0.01) {
      findings.add(new ValidationFinding("NEAR_VACUUM", Severity.INFO, "Pressure is near-vacuum: " + lowest + " bara",
          "Verify this is intentional. Near-vacuum conditions may cause convergence issues."));
    }
    if (highest > 1000.0) {
      findings.add(
          new ValidationFinding("VERY_HIGH_PRESSURE", Severity.INFO, "Pressure " + highest + " bara exceeds 1000 bar",
              "Ensure EOS is validated for ultra-high pressure conditions"));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Compressor checks
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks compressor-specific parameters, one compressor at a time.
   *
   * <p>
   * Units are identified by the declared equipment type, so a pump or a driver is never checked as a compressor. A flat
   * JSON object without any typed unit, or without a typed compressor in a compressor context, is read as a single
   * compressor.
   * </p>
   *
   * @param results the results JSON
   * @param context the validation context, or null
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkCompressorRules(JsonObject results, String context, List<ValidationFinding> findings,
      Set<String> checks) {
    Map<String, String> unitTypes = new LinkedHashMap<String, String>();
    collectUnitTypes(results, unitTypes);
    boolean compressorContext = context != null && context.toLowerCase(Locale.ROOT).contains("compressor");
    boolean typedCompressor = unitTypes.values().stream().anyMatch(EngineeringValidator::isCompressorType);
    if (unitTypes.isEmpty() || (compressorContext && !typedCompressor)) {
      checkCompressor("Compressor", findCompressorEfficiency(results), findNumericValue(results, "compressionRatio"),
          findUntypedCompressorPower(results, compressorContext), findings, checks);
      return;
    }

    for (Map.Entry<String, String> unit : unitTypes.entrySet()) {
      if (!isCompressorType(unit.getValue())) {
        continue;
      }
      List<JsonObject> sections = new ArrayList<JsonObject>();
      collectUnitSections(results, unit.getKey(), sections);
      Double efficiency = null;
      Double compressionRatio = null;
      Double power = null;
      for (JsonObject section : sections) {
        efficiency = efficiency != null ? efficiency : findCompressorEfficiency(section);
        compressionRatio = compressionRatio != null ? compressionRatio : findNumericValue(section, "compressionRatio");
        power = power != null ? power : findPowerKW(section, true);
      }
      checkCompressor("Compressor '" + unit.getKey() + "'", efficiency, compressionRatio, power, findings, checks);
    }
  }

  /**
   * Applies the compressor rules to the values of one compressor.
   *
   * @param label the text naming the compressor in the messages
   * @param efficiency the efficiency as a fraction, or null if unknown
   * @param compressionRatio the pressure ratio, or null if unknown
   * @param powerKW the shaft power in kW, or null if unknown
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkCompressor(String label, Double efficiency, Double compressionRatio, Double powerKW,
      List<ValidationFinding> findings, Set<String> checks) {
    if (efficiency != null) {
      checks.add("COMPRESSOR_EFFICIENCY");
      if (efficiency < 0.5) {
        findings.add(new ValidationFinding("LOW_EFFICIENCY", Severity.WARNING,
            label + " efficiency " + String.format("%.1f%%", efficiency * 100) + " is unusually low",
            "Typical polytropic efficiency: 75-88%. Check efficiency input."));
      }
      if (efficiency > 0.95) {
        findings.add(new ValidationFinding("HIGH_EFFICIENCY", Severity.WARNING,
            label + " efficiency " + String.format("%.1f%%", efficiency * 100) + " exceeds practical limits",
            "Maximum practical efficiency is ~92% for centrifugal, ~88% for reciprocating"));
      }
    }

    if (compressionRatio != null) {
      checks.add("COMPRESSION_RATIO");
    }
    if (compressionRatio != null && compressionRatio > 4.5) {
      findings.add(new ValidationFinding("HIGH_COMPRESSION_RATIO", Severity.WARNING,
          label + " compression ratio " + String.format("%.2f", compressionRatio)
              + " exceeds typical single-stage limit (3.5-4.5)",
          "Consider multi-stage compression with intercooling per API 617"));
    }

    if (powerKW != null) {
      checks.add("COMPRESSOR_POWER");
    }
    if (powerKW != null && powerKW > 50000.0) {
      findings.add(new ValidationFinding("HIGH_POWER", Severity.INFO,
          label + " power " + String.format("%.0f", powerKW) + " kW — verify driver selection",
          "Consider gas turbine or electric motor driver per available power"));
    }
  }

  /**
   * Finds the efficiency of a compressor.
   *
   * @param section the JSON section to search
   * @return the polytropic efficiency, else the isentropic efficiency, else null
   */
  private static Double findCompressorEfficiency(JsonObject section) {
    Double efficiency = findNumericValue(section, "polytropicEfficiency");
    return efficiency != null ? efficiency : findNumericValue(section, "isentropicEfficiency");
  }

  /**
   * Finds the compressor power in results that declare no equipment types.
   *
   * <p>
   * The unit of a plain {@code power} field depends on the equipment (a compressor reports kW, a pump W). It is
   * therefore read only when the context or the name of the enclosing section says that the data is for a compressor.
   * </p>
   *
   * @param element the JSON element to search
   * @param compressor true when the element is known to describe a compressor
   * @return the power in kW, or null if there is none
   */
  private static Double findUntypedCompressorPower(JsonElement element, boolean compressor) {
    if (element.isJsonArray()) {
      for (JsonElement child : element.getAsJsonArray()) {
        Double power = findUntypedCompressorPower(child, compressor);
        if (power != null) {
          return power;
        }
      }
      return null;
    }
    if (!element.isJsonObject()) {
      return null;
    }
    JsonObject object = element.getAsJsonObject();
    Double power = compressor ? findPowerKW(object, false) : null;
    if (power != null) {
      return power;
    }
    for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
      String key = entry.getKey().toLowerCase(Locale.ROOT);
      boolean otherUnit = key.contains("pump") || key.contains("expander") || key.contains("turbine");
      power = findUntypedCompressorPower(entry.getValue(), !otherUnit && (compressor || key.contains("compressor")));
      if (power != null) {
        return power;
      }
    }
    return null;
  }

  /**
   * Reads the compressor power of a JSON section in kW.
   *
   * @param section the JSON section of a compressor
   * @param nested true to search nested objects as well
   * @return the power in kW, or null if the section has no power in a known unit
   */
  private static Double findPowerKW(JsonObject section, boolean nested) {
    Double power = nested ? findNumericValue(section, "power_kW") : ResultQuantity.number(section.get("power_kW"));
    if (power != null) {
      return power;
    }
    JsonElement value = section.get("power");
    if (value != null && value.isJsonObject()) {
      JsonObject quantity = value.getAsJsonObject();
      Double number = ResultQuantity.number(quantity.get("value"));
      String unit = quantity.has("unit") && quantity.get("unit").isJsonPrimitive() ? quantity.get("unit").getAsString()
          : "";
      if (number == null) {
        return null;
      }
      switch (unit) {
      case "W":
        return number / 1000.0;
      case "kW":
        return number;
      case "MW":
        return number * 1000.0;
      default:
        return null;
      }
    }
    // The compressor report gives a plain "power" field in kW.
    return ResultQuantity.number(value);
  }

  /**
   * Checks whether an equipment type is a compressor.
   *
   * @param type the declared equipment type
   * @return true for compressor types
   */
  private static boolean isCompressorType(String type) {
    return type.toLowerCase(Locale.ROOT).endsWith("compressor");
  }

  /**
   * Collects the declared type of every named unit.
   *
   * @param element the JSON element to search
   * @param unitTypes map from unit name to equipment type, filled in order of appearance
   */
  private static void collectUnitTypes(JsonElement element, Map<String, String> unitTypes) {
    if (element.isJsonArray()) {
      for (JsonElement child : element.getAsJsonArray()) {
        collectUnitTypes(child, unitTypes);
      }
    } else if (element.isJsonObject()) {
      JsonObject object = element.getAsJsonObject();
      if (isString(object.get("name")) && isString(object.get("type"))) {
        unitTypes.putIfAbsent(object.get("name").getAsString(), object.get("type").getAsString());
      }
      for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
        collectUnitTypes(entry.getValue(), unitTypes);
      }
    }
  }

  /**
   * Collects the JSON sections that describe one unit, either keyed by the unit name or holding it as {@code name}.
   *
   * @param element the JSON element to search
   * @param unitName the unit name
   * @param sections the list to fill
   */
  private static void collectUnitSections(JsonElement element, String unitName, List<JsonObject> sections) {
    if (element.isJsonArray()) {
      for (JsonElement child : element.getAsJsonArray()) {
        collectUnitSections(child, unitName, sections);
      }
    } else if (element.isJsonObject()) {
      JsonObject object = element.getAsJsonObject();
      if (isString(object.get("name")) && unitName.equals(object.get("name").getAsString())) {
        sections.add(object);
        return;
      }
      for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
        if (unitName.equals(entry.getKey()) && entry.getValue().isJsonObject()) {
          sections.add(entry.getValue().getAsJsonObject());
        } else {
          collectUnitSections(entry.getValue(), unitName, sections);
        }
      }
    }
  }

  /**
   * Checks whether a JSON element is a string.
   *
   * @param element the JSON element, or null
   * @return true for a string primitive
   */
  private static boolean isString(JsonElement element) {
    return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
  }

  /**
   * Detailed compressor design validation.
   *
   * @param eq equipment JSON
   * @param findings findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkCompressorDesign(JsonObject eq, List<ValidationFinding> findings, Set<String> checks) {
    checkCompressorRules(eq, "compressor", findings, checks);
    checkCompressorPressures("Compressor", eq, findings, checks);
    checkDischargeTemperature("Compressor", eq, findings, checks);

    Double inlet = findInletPressure(eq);
    Double outlet = findOutletPressure(eq);
    if (inlet != null && outlet != null && inlet > 0.0 && outlet / inlet > 10.0) {
      findings.add(new ValidationFinding("EXTREME_RATIO", Severity.ERROR,
          "Compression ratio " + String.format("%.1f", outlet / inlet) + " requires multi-stage compression",
          "Split into 2-4 stages with intercooling. Max single-stage ratio ~4.5"));
    }
  }

  /**
   * Checks that a compressor raises the pressure.
   *
   * @param label name of the compressor
   * @param values results of the compressor
   * @param findings findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkCompressorPressures(String label, JsonObject values, List<ValidationFinding> findings,
      Set<String> checks) {
    Double inlet = findInletPressure(values);
    Double outlet = findOutletPressure(values);
    if (inlet == null || outlet == null) {
      return;
    }
    checks.add("COMPRESSOR_PRESSURES");
    if (outlet <= inlet) {
      findings.add(new ValidationFinding("PRESSURE_DECREASE", Severity.ERROR,
          label + " outlet pressure " + outlet + " bara is not above the inlet pressure " + inlet + " bara",
          "Compressor must increase pressure. Check connections or use expander instead."));
    }
  }

  /**
   * Finds the inlet pressure of a unit.
   *
   * @param values results of the unit
   * @return pressure in bara, or null
   */
  private static Double findInletPressure(JsonObject values) {
    return ResultQuantity.find(values, ResultQuantity.Kind.PRESSURE, "inletPressure", "suctionPressure");
  }

  /**
   * Finds the outlet pressure of a unit.
   *
   * @param values results of the unit
   * @return pressure in bara, or null
   */
  private static Double findOutletPressure(JsonObject values) {
    return ResultQuantity.find(values, ResultQuantity.Kind.PRESSURE, "outletPressure", "dischargePressure");
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Separator checks
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks separator-specific parameters.
   *
   * @param results the results JSON
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkSeparatorRules(JsonObject results, List<ValidationFinding> findings, Set<String> checks) {
    Double residenceTime = findNumericValue(results, "liquidResidenceTime");
    if (residenceTime != null) {
      checks.add("RESIDENCE_TIME");
      if (residenceTime < 60.0) {
        findings.add(new ValidationFinding("LOW_RESIDENCE_TIME", Severity.WARNING,
            "Liquid residence time " + String.format("%.0f", residenceTime)
                + " seconds is below minimum (60s for 2-phase, 120-180s for 3-phase)",
            "Increase separator volume or reduce liquid flow rate per NORSOK P-001"));
      }
    }

    Double gasVelocity = findNumericValue(results, "gasVelocity");
    if (gasVelocity != null) {
      checks.add("SEPARATOR_GAS_VELOCITY");
    }
    if (gasVelocity != null && gasVelocity > 5.0) {
      findings.add(new ValidationFinding("HIGH_GAS_VELOCITY", Severity.WARNING,
          "Gas velocity " + String.format("%.2f", gasVelocity) + " m/s exceeds typical separator limit",
          "Maximum gas velocity ~3-5 m/s depending on demister type. Consider larger vessel."));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Heat exchanger checks
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks heat exchanger rules for results without equipment types.
   *
   * @param results the results JSON
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkHeatExchangerRules(JsonObject results, List<ValidationFinding> findings,
      Set<String> checks) {
    checkApproach("Heat exchanger", results, findings, checks);
    Double duty = findNumericValue(results, "duty");
    if (duty != null) {
      checks.add("DUTY_SIGN");
    }
    if (duty != null && duty < 0.0) {
      findings.add(new ValidationFinding("NEGATIVE_DUTY", Severity.INFO,
          "Heat duty is negative — heat is being removed (cooling)", "Verify that a cooler (not heater) is intended"));
    }
  }

  /**
   * Checks the smallest temperature difference in a heat exchanger.
   *
   * @param label name of the heat exchanger
   * @param values results of the heat exchanger
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkApproach(String label, JsonObject values, List<ValidationFinding> findings,
      Set<String> checks) {
    Double approach = ResultQuantity.find(values, ResultQuantity.Kind.NUMBER, "approachTemperature",
        "minimumInternalTemperatureDifference");
    if (approach == null) {
      approach = findCounterCurrentApproach(values);
    }
    if (approach == null) {
      return;
    }
    checks.add("APPROACH_TEMPERATURE");
    String text = label + String.format(Locale.ROOT, " approach temperature %.1fC", approach);
    if (approach < 3.0) {
      findings
          .add(new ValidationFinding("LOW_APPROACH_TEMP", Severity.WARNING, text + " is below practical minimum (3-5C)",
              "Minimum approach: ~3C for gas/gas, ~5C for gas/liquid per TEMA"));
    }
    if (approach < 1.0) {
      findings.add(
          new ValidationFinding("INFEASIBLE_APPROACH", Severity.ERROR, text + " is too small for a real heat exchanger",
              "Increase duty split or add heat exchange area. Check temperature cross."));
    }
  }

  /**
   * Calculates the smaller end difference of a counter-current heat exchanger.
   *
   * @param values results with the temperatures of both sides
   * @return difference in kelvin, or null when a temperature is missing
   */
  private static Double findCounterCurrentApproach(JsonObject values) {
    Double in1 = ResultQuantity.find(values, ResultQuantity.Kind.NUMBER, "feedTemperature1");
    Double in2 = ResultQuantity.find(values, ResultQuantity.Kind.NUMBER, "feedTemperature2");
    Double out1 = ResultQuantity.find(values, ResultQuantity.Kind.NUMBER, "dischargeTemperature1");
    Double out2 = ResultQuantity.find(values, ResultQuantity.Kind.NUMBER, "dischargeTemperature2");
    if (in1 == null || in2 == null || out1 == null || out2 == null) {
      return null;
    }
    double sign = in1 >= in2 ? 1.0 : -1.0;
    return Math.min(sign * (in1 - out2), sign * (out1 - in2));
  }

  /**
   * Checks that a heater adds heat and a cooler removes it.
   *
   * @param label name of the unit
   * @param cooler true for a cooler, false for a heater
   * @param values results of the unit
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkDutySign(String label, boolean cooler, JsonObject values, List<ValidationFinding> findings,
      Set<String> checks) {
    Double duty = ResultQuantity.find(values, ResultQuantity.Kind.NUMBER, "duty");
    if (duty == null) {
      return;
    }
    checks.add("DUTY_SIGN");
    // A duty below 1 W is a unit that does nothing.
    if (cooler && duty > 1.0) {
      findings.add(new ValidationFinding("COOLER_ADDS_HEAT", Severity.WARNING, label + " adds heat to the stream",
          "Check the outlet temperature, or use a heater"));
    } else if (!cooler && duty < -1.0) {
      findings.add(new ValidationFinding("NEGATIVE_DUTY", Severity.INFO, label + " removes heat from the stream",
          "Verify that a cooler (not heater) is intended"));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Pipeline checks
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks pipeline-specific parameters.
   *
   * @param label name of the pipeline
   * @param results the results of one pipeline
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkPipelineRules(String label, JsonObject results, List<ValidationFinding> findings,
      Set<String> checks) {
    Double velocity = ResultQuantity.find(results, ResultQuantity.Kind.NUMBER, "fluidVelocity", "velocity");
    if (velocity == null) {
      velocity = findHighestInProfile(results, "gasVelocityMS");
    } else if (velocity < 1.0 && velocity > 0.0) {
      findings.add(new ValidationFinding("LOW_VELOCITY", Severity.INFO,
          label + " velocity " + String.format("%.2f", velocity) + " m/s is low — risk of solids/liquid accumulation",
          "Ensure velocity is above minimum for liquid sweeping (~1-3 m/s)"));
    }
    if (velocity != null) {
      checks.add("PIPE_VELOCITY");
      if (velocity > 25.0) {
        findings.add(new ValidationFinding("HIGH_VELOCITY", Severity.WARNING,
            label + " velocity " + String.format("%.1f", velocity)
                + " m/s exceeds erosional velocity limit (~25 m/s for gas)",
            "Increase pipe diameter or reduce flow rate per API RP 14E"));
      }
    }

    Double inletPressure = findInletPressure(results);
    Double pressureDrop = ResultQuantity.find(results, ResultQuantity.Kind.PRESSURE, "pressureDrop");
    if (pressureDrop == null && label.contains("'") && inletPressure != null && findOutletPressure(results) != null) {
      // Two pressures without an equipment type can belong to a compressor or a valve.
      pressureDrop = inletPressure - findOutletPressure(results);
    }
    if (pressureDrop != null && inletPressure != null && inletPressure > 0.0) {
      checks.add("PIPE_PRESSURE_DROP");
      double dpRatio = pressureDrop / inletPressure;
      if (dpRatio > 0.2) {
        findings.add(new ValidationFinding("HIGH_DP_RATIO", Severity.WARNING,
            label + " pressure drop is " + String.format("%.0f%%", dpRatio * 100) + " of inlet pressure",
            "Consider larger pipe diameter or shorter pipeline length"));
      }
    }
  }

  /**
   * Finds the highest value in a profile along a pipe.
   *
   * @param element JSON element to search
   * @param name name of the list
   * @return highest value, or null when there is no such list
   */
  private static Double findHighestInProfile(JsonElement element, String name) {
    Double highest = null;
    if (element.isJsonObject()) {
      for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
        if (name.equals(entry.getKey()) && entry.getValue().isJsonArray()) {
          for (JsonElement item : entry.getValue().getAsJsonArray()) {
            Double value = ResultQuantity.number(item);
            if (value != null && (highest == null || value > highest)) {
              highest = value;
            }
          }
        } else if (highest == null) {
          highest = findHighestInProfile(entry.getValue(), name);
        }
      }
    }
    return highest;
  }

  /**
   * Checks the pressures of a valve.
   *
   * @param label name of the valve
   * @param values results of the valve
   * @param findings findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkValve(String label, JsonObject values, List<ValidationFinding> findings,
      Set<String> checks) {
    Double inlet = findInletPressure(values);
    Double outlet = findOutletPressure(values);
    if (inlet == null || outlet == null) {
      return;
    }
    checks.add("VALVE_PRESSURES");
    // A negative outlet pressure is always below the inlet pressure, so the comparison further down can not find it.
    if (outlet <= 0.0) {
      findings.add(new ValidationFinding("VALVE_OUTLET_PRESSURE", Severity.ERROR,
          label + " outlet pressure " + outlet + " bara is not above absolute zero",
          "Give a positive absolute outlet pressure. Check whether the value is a gauge pressure."));
      return;
    }
    if (inlet <= 0.0) {
      return;
    }
    if (outlet >= inlet) {
      findings.add(new ValidationFinding("VALVE_NO_DP", Severity.ERROR,
          label + " outlet pressure " + outlet + " bara is not below the inlet pressure " + inlet + " bara",
          "Valve must have a pressure drop. Check connections."));
    }
    double dpRatio = (inlet - outlet) / inlet;
    if (dpRatio > 0.5) {
      findings.add(new ValidationFinding("HIGH_VALVE_DP", Severity.WARNING,
          label + " pressure drop ratio " + String.format("%.0f%%", dpRatio * 100) + " is very high",
          "Check for choked flow conditions. Consider staged pressure reduction."));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Phase, mass balance, energy balance, convergence
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Checks phase-related issues.
   *
   * @param results the results JSON
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkPhaseRules(JsonObject results, List<ValidationFinding> findings, Set<String> checks) {
    Double waterDewPoint = ResultQuantity.find(results, ResultQuantity.Kind.TEMPERATURE, "waterDewPoint");
    Double operatingTemp = ResultQuantity.find(results, ResultQuantity.Kind.TEMPERATURE, "temperature");
    if (waterDewPoint != null && operatingTemp != null) {
      checks.add("WATER_DEW_POINT");
      if (operatingTemp < waterDewPoint) {
        findings.add(new ValidationFinding("WATER_CONDENSATION", Severity.WARNING,
            "Operating temperature is below water dew point — free water will form",
            "Free water increases corrosion and hydrate risk. Consider dehydration."));
      }
    }
  }

  /**
   * Checks mass balance closure.
   *
   * @param results the results JSON
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkMassBalance(JsonObject results, List<ValidationFinding> findings, Set<String> checks) {
    Double massBalanceError = findNumericValue(results, "massBalanceError");
    Double evaluatedUnits = findNumericValue(results, "evaluatedUnitCount");
    if (massBalanceError != null || evaluatedUnits != null && evaluatedUnits > 0.0) {
      checks.add("MASS_BALANCE");
    }
    if (massBalanceError != null && Math.abs(massBalanceError) > MASS_BALANCE_LIMIT) {
      findings.add(new ValidationFinding("MASS_BALANCE", Severity.ERROR,
          "Mass balance error: " + String.format("%.4f%%", massBalanceError * 100),
          "Mass balance should close within 0.1%. Check for leaks in the process."));
    }
    Double failedUnits = findNumericValue(results, "failedUnitCount");
    if (failedUnits != null && failedUnits > 0.0) {
      findings.add(new ValidationFinding("MASS_BALANCE", Severity.ERROR,
          "Mass balance does not close for " + failedUnits.intValue() + " unit(s)",
          "See massBalanceEvidence in the result for the units."));
    }
  }

  /**
   * Checks energy balance closure.
   *
   * @param results the results JSON
   * @param findings the findings list
   * @param checks receives the names of the rules that had something to check
   */
  private static void checkEnergyBalance(JsonObject results, List<ValidationFinding> findings, Set<String> checks) {
    Double energyBalanceError = findNumericValue(results, "energyBalanceError");
    if (energyBalanceError != null) {
      checks.add("ENERGY_BALANCE");
    }
    if (energyBalanceError != null && Math.abs(energyBalanceError) > 0.05) {
      findings.add(new ValidationFinding("ENERGY_BALANCE", Severity.WARNING,
          "Energy balance error: " + String.format("%.4f%%", energyBalanceError * 100),
          "Energy balance should close within 5%. Check heat duties and stream connections."));
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Utility methods
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Recursively searches a JSON object for a numeric field by key name.
   *
   * @param obj the JSON object
   * @param fieldName the field name to search for
   * @return the numeric value, or null if not found
   */
  private static Double findNumericValue(JsonObject obj, String fieldName) {
    if (obj.has(fieldName) && obj.get(fieldName).isJsonPrimitive() && obj.getAsJsonPrimitive(fieldName).isNumber()) {
      return obj.get(fieldName).getAsDouble();
    }

    // Search nested objects
    for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
      if (entry.getValue().isJsonObject()) {
        Double found = findNumericValue(entry.getValue().getAsJsonObject(), fieldName);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  /**
   * Builds the validation report JSON.
   *
   * @param findings the list of findings
   * @param checks names of the rules that had something to check
   * @param context the validation context
   * @return JSON report string
   */
  private static String buildReport(List<ValidationFinding> findings, Set<String> checks, String context) {
    JsonObject report = new JsonObject();
    report.addProperty("validationContext", context != null ? context : "general");

    int errors = 0;
    int warnings = 0;
    int infos = 0;
    for (ValidationFinding f : findings) {
      if (f.severity == Severity.ERROR) {
        errors++;
      } else if (f.severity == Severity.WARNING) {
        warnings++;
      } else {
        infos++;
      }
    }

    report.addProperty("totalFindings", findings.size());
    report.addProperty("errors", errors);
    report.addProperty("warnings", warnings);
    report.addProperty("infos", infos);
    // The response envelope has its own "warnings" list, which replaces the number above.
    report.addProperty("warningCount", warnings);
    report.addProperty("checksRun", checks.size());
    report.add("checks", GSON.toJsonTree(checks));
    report.addProperty("passed", errors == 0 && !checks.isEmpty());

    String verdict;
    if (errors > 0) {
      verdict = "FAIL — " + errors + " error(s) found. Fix before proceeding.";
    } else if (checks.isEmpty()) {
      verdict = "NOT_CHECKED — No rule found a value that it can check. This is not an approval of the result.";
    } else if (warnings > 0) {
      verdict = "PASS_WITH_WARNINGS — " + warnings + " warning(s). Review before finalizing design.";
    } else {
      verdict = "PASS — No issues found in " + checks.size() + " check(s).";
    }
    report.addProperty("verdict", verdict);

    JsonArray findingsArray = new JsonArray();
    for (ValidationFinding f : findings) {
      JsonObject fObj = new JsonObject();
      fObj.addProperty("code", f.code);
      fObj.addProperty("severity", f.severity.name());
      fObj.addProperty("message", f.message);
      fObj.addProperty("remediation", f.remediation);
      findingsArray.add(fObj);
    }
    report.add("findings", findingsArray);

    return GSON.toJson(report);
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Inner types
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Severity levels for validation findings.
   */
  enum Severity {
    /** Blocking issue — design is incorrect or physically impossible. */
    ERROR,
    /** Non-blocking but important — outside recommended ranges. */
    WARNING,
    /** Informational — worth noting for the engineer. */
    INFO
  }

  /**
   * A single validation finding.
   */
  static class ValidationFinding {
    /** Finding code (machine-readable). */
    final String code;
    /** Severity level. */
    final Severity severity;
    /** Human-readable message. */
    final String message;
    /** Actionable fix suggestion. */
    final String remediation;

    /**
     * Creates a validation finding.
     *
     * @param code the finding code
     * @param severity the severity
     * @param message the message
     * @param remediation the remediation hint
     */
    ValidationFinding(String code, Severity severity, String message, String remediation) {
      this.code = code;
      this.severity = severity;
      this.message = message;
      this.remediation = remediation;
    }
  }
}
