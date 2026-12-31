package neqsim.mcp.runners;

import java.util.Locale;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;

/**
 * Quick equipment sizing runner for MCP integration.
 *
 * <p>
 * Performs approximate sizing for common process equipment based on thermodynamic flash results. Supports separators
 * (API 12J approach) and compressors (polytropic head / power). Results include dimensions, duty/power, and design
 * basis summary.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class EquipmentSizingRunner {

  /** Margin on the vessel diameter from the gas velocity. */
  private static final double DIAMETER_MARGIN = 1.5;

  /** Shared Gson instance used to parse sizing inputs and serialize results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private EquipmentSizingRunner() {
  }

  /**
   * Runs an equipment sizing calculation from a JSON definition.
   *
   * @param json JSON with equipmentType, components, conditions, and sizing parameters
   * @return JSON string with sizing results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("JSON input is null or empty");
    }

    try {
      JsonObject input = JsonParser.parseString(json).getAsJsonObject();
      String equipmentType = input.has("equipmentType") ? input.get("equipmentType").getAsString() : "";

      switch (equipmentType) {
      case "separator":
        return sizeSeparator(input);
      case "compressor":
        return sizeCompressor(input);
      default:
        return errorJson("Unknown equipmentType: " + equipmentType + ". Supported: separator, compressor");
      }
    } catch (Exception e) {
      return errorJson("Equipment sizing failed: " + e.getMessage());
    }
  }

  /**
   * Sizes a separator vessel using flash results and retention time approach.
   *
   * @param input JSON input with fluid definition and sizing parameters
   * @return JSON string with separator dimensions
   */
  private static String sizeSeparator(JsonObject input) {
    SystemInterface fluid = buildFluid(input);
    JsonArray assumptions = new JsonArray();
    double retentionTimeMin = numberOrDefault(input, "liquidRetentionTime_min", 5.0, "min", assumptions);
    require(retentionTimeMin > 0.0, "liquidRetentionTime_min must be above zero, was " + retentionTimeMin);
    String orientation = input.has("orientation") ? input.get("orientation").getAsString() : "horizontal";
    require("horizontal".equals(orientation) || "vertical".equals(orientation),
        "Unknown orientation '" + orientation + "'. Use horizontal or vertical");

    // Build and run a simple stream + separator process
    Stream feed = new Stream("feed", fluid);
    setFlowRate(feed, input);
    Separator sep = new Separator("Sizing Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    SystemInterface feedFluid = feed.getFluid();
    require(feedFluid.hasPhaseType("gas"),
        "The feed has no gas at these conditions. This tool sizes vessels that separate gas from liquid");
    JsonArray warnings = new JsonArray();
    double gasDensity = sep.getGasOutStream().getFluid().getDensity("kg/m3");
    double gasFlowM3s = sep.getGasOutStream().getFlowRate("m3/hr") / 3600.0;
    double liquidFlowM3s = 0.0;
    double liquidDensity = 800.0;
    if (feedFluid.getNumberOfPhases() > 1) {
      liquidDensity = sep.getLiquidOutStream().getFluid().getDensity("kg/m3");
      liquidFlowM3s = sep.getLiquidOutStream().getFlowRate("m3/hr") / 3600.0;
    } else {
      warnings.add("The feed has no liquid at these conditions. The diameter is for drops of 800 kg/m3, and the length "
          + "follows from the diameter only.");
    }

    // Souders-Brown approach for gas velocity
    double kFactor = "horizontal".equals(orientation) ? 0.12 : 0.07;
    double maxGasVelocity = kFactor * Math.sqrt((liquidDensity - gasDensity) / gasDensity);
    if (maxGasVelocity < 0.01) {
      maxGasVelocity = 0.5; // fallback
    }
    double minGasArea = gasFlowM3s / maxGasVelocity;
    double vesselDiameter = Math.sqrt(4.0 * minGasArea / Math.PI) * DIAMETER_MARGIN;
    vesselDiameter = Math.max(vesselDiameter, 0.5); // minimum 0.5 m

    // Liquid volume for retention time. A horizontal vessel is half full.
    boolean horizontal = "horizontal".equals(orientation);
    double liquidArea = Math.PI * vesselDiameter * vesselDiameter / (horizontal ? 8.0 : 4.0);
    double vesselLength = Math.max(liquidFlowM3s * retentionTimeMin * 60.0 / liquidArea, vesselDiameter * 3.0);

    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    result.addProperty("equipmentType", "separator");
    result.addProperty("orientation", orientation);

    JsonObject sizing = new JsonObject();
    sizing.addProperty("vesselDiameter_m", round(vesselDiameter, 3));
    // Length between the tangent lines
    sizing.addProperty(horizontal ? "vesselLength_m" : "vesselHeight_m", round(vesselLength, 3));
    if (horizontal) {
      sizing.addProperty("liquidLevel_m", round(vesselDiameter * 0.5, 3));
    }
    sizing.addProperty("maxGasVelocity_m_s", round(maxGasVelocity, 3));
    sizing.addProperty("liquidRetentionTime_min", retentionTimeMin);
    result.add("sizing", sizing);

    JsonObject basis = new JsonObject();
    basis.addProperty("massFlowRate_kg_hr", round(feed.getFlowRate("kg/hr"), 1));
    basis.addProperty("gasDensity_kg_m3", round(gasDensity, 2));
    basis.addProperty("liquidDensity_kg_m3", round(liquidDensity, 2));
    basis.addProperty("gasVolumetricFlow_m3_s", round(gasFlowM3s, 4));
    basis.addProperty("liquidVolumetricFlow_m3_s", round(liquidFlowM3s, 4));
    basis.addProperty("kFactor", kFactor);
    basis.addProperty("diameterMargin", DIAMETER_MARGIN);
    result.add("designBasis", basis);
    result.add("assumptions", assumptions);
    result.add("warnings", warnings);
    return GSON.toJson(result);
  }

  /**
   * Sizes a compressor using polytropic calculations.
   *
   * @param input JSON input with fluid definition and compressor parameters
   * @return JSON string with compressor sizing results
   */
  private static String sizeCompressor(JsonObject input) {
    SystemInterface fluid = buildFluid(input);
    JsonArray assumptions = new JsonArray();
    require(input.has("outletPressure_bara"), "outletPressure_bara is required for a compressor");
    double outletPressure = input.get("outletPressure_bara").getAsDouble();
    double inletPressure = fluid.getPressure("bara");
    require(outletPressure > inletPressure,
        "outletPressure_bara (" + outletPressure + ") must be above the inlet pressure (" + inletPressure + ")");
    double efficiency = numberOrDefault(input, "polytropicEfficiency", 0.75, "", assumptions);
    require(efficiency > 0.0 && efficiency <= 1.0,
        "polytropicEfficiency " + efficiency + " must be above 0 and at most 1. Use 0.75 for 75 %");

    // Build and run compressor
    Stream feed = new Stream("feed", fluid);
    setFlowRate(feed, input);
    Compressor comp = new Compressor("Sizing Comp", feed);
    comp.setOutletPressure(outletPressure);
    comp.setPolytropicEfficiency(efficiency);
    comp.setUsePolytropicCalc(true);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(comp);
    process.run();

    double powerKW = comp.getPower("kW");
    double outletTemp = comp.getOutletStream().getTemperature("C");
    require(feed.getFluid().hasPhaseType("gas"), "The feed has no gas at these conditions. Use a pump for liquid");
    JsonArray warnings = new JsonArray();
    if (feed.getFluid().getNumberOfPhases() > 1) {
      warnings.add("The feed contains liquid. Separate it before the compressor.");
    }
    double pressureRatio = outletPressure / inletPressure;

    // Calculate number of stages needed (max ratio ~4 per stage)
    int stages = 1;
    if (pressureRatio > 4.0) {
      stages = (int) Math.ceil(Math.log(pressureRatio) / Math.log(3.5));
    }

    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    result.addProperty("equipmentType", "compressor");

    JsonObject sizing = new JsonObject();
    sizing.addProperty("power_kW", round(powerKW, 1));
    sizing.addProperty("power_HP", round(powerKW * 1.341, 1));
    sizing.addProperty("outletTemperature_C", round(outletTemp, 1));
    sizing.addProperty("pressureRatio", round(pressureRatio, 2));
    sizing.addProperty("recommendedStages", stages);
    sizing.addProperty("polytropicEfficiency", comp.getPolytropicEfficiency());
    result.add("sizing", sizing);

    JsonObject basis = new JsonObject();
    basis.addProperty("inletPressure_bara", round(inletPressure, 2));
    basis.addProperty("outletPressure_bara", outletPressure);
    basis.addProperty("inletTemperature_C", round(feed.getTemperature("C"), 1));
    basis.addProperty("massFlowRate_kg_hr", round(feed.getFlowRate("kg/hr"), 1));
    result.add("designBasis", basis);
    result.add("assumptions", assumptions);
    result.add("warnings", warnings);

    return GSON.toJson(result);
  }

  /**
   * Builds a fluid from JSON input.
   *
   * @param input JSON object with model, temperature, pressure, components
   * @return configured SystemInterface
   * @throws IllegalArgumentException if a field is missing or the model is unknown
   */
  private static SystemInterface buildFluid(JsonObject input) {
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase(Locale.ROOT) : "SRK";
    require(input.has("temperature_C") && input.has("pressure_bara"), "temperature_C and pressure_bara are required");
    require(input.has("components") && input.get("components").isJsonObject(), "components is required");
    double pressure = input.get("pressure_bara").getAsDouble();
    require(pressure > 0.0, "pressure_bara must be above zero, was " + pressure);

    SystemInterface fluid = FlashRunner.createFluid(model, 273.15 + input.get("temperature_C").getAsDouble(), pressure);
    JsonObject components = input.getAsJsonObject("components");
    for (String compName : components.keySet()) {
      fluid.addComponent(compName, components.get(compName).getAsDouble());
    }
    fluid.setMixingRule(FluidDefaults.resolveMixingRule(input, model));
    return fluid;
  }

  /**
   * Sets the flow rate of the feed with the unit from the input.
   *
   * @param feed feed stream
   * @param input JSON with flowRate as value and unit
   * @throws IllegalArgumentException if the flow is missing or not positive, or the unit is unknown
   */
  private static void setFlowRate(Stream feed, JsonObject input) {
    require(
        input.has("flowRate") && input.get("flowRate").isJsonObject() && input.getAsJsonObject("flowRate").has("value"),
        "flowRate with value and unit is required");
    JsonObject flowRate = input.getAsJsonObject("flowRate");
    double value = flowRate.get("value").getAsDouble();
    require(value > 0.0 && Double.isFinite(value), "flowRate must be above zero, was " + value);
    String unit = flowRate.has("unit") ? flowRate.get("unit").getAsString() : "kg/hr";
    if (unit.matches("(t|ton|tonne|tonnes)/(h|hr)")) {
      value *= 1000.0;
      unit = "kg/hr";
    }
    try {
      feed.setFlowRate(value, unit);
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("Unknown flowRate unit '" + unit
          + "'. Use for example kg/hr, kg/sec, tonnes/hr, Sm3/hr, MSm3/day, mole/sec or m3/hr", e);
    }
  }

  /**
   * Reads a number, and reports when a standard value is used.
   *
   * @param input JSON input
   * @param field name of the field
   * @param standard value when the field is missing
   * @param unit unit of the value, or an empty text
   * @param assumptions receives a text when the field is missing
   * @return value of the field, or the standard value
   */
  private static double numberOrDefault(JsonObject input, String field, double standard, String unit,
      JsonArray assumptions) {
    if (input.has(field)) {
      return input.get(field).getAsDouble();
    }
    assumptions.add((field + " was not given. " + standard + " " + unit).trim() + " is used.");
    return standard;
  }

  /**
   * Refuses input that can not be used.
   *
   * @param valid true when the input can be used
   * @param message what is wrong
   * @throws IllegalArgumentException if the input can not be used
   */
  private static void require(boolean valid, String message) {
    if (!valid) {
      throw new IllegalArgumentException(message);
    }
  }

  /**
   * Rounds a value to the specified number of decimal places.
   *
   * @param value the value to round
   * @param decimals number of decimal places
   * @return rounded value
   */
  private static double round(double value, int decimals) {
    double factor = Math.pow(10, decimals);
    return Math.round(value * factor) / factor;
  }

  /**
   * Creates an error JSON response.
   *
   * @param message the error message
   * @return JSON string with status error
   */
  private static String errorJson(String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    error.addProperty("message", message);
    return error.toString();
  }
}
