package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.process.util.utilitydesign.Boiler;
import neqsim.process.util.utilitydesign.Deaerator;
import neqsim.process.util.utilitydesign.NitrogenSystem;
import neqsim.process.util.utilitydesign.RefrigerationCycle;
import neqsim.process.util.utilitydesign.SteamNetwork;

/**
 * Screening-level utility-system design runner for MCP integration.
 *
 * <p>
 * Dispatches a JSON request to one of the deterministic utility-sizing models in
 * {@link neqsim.process.util.utilitydesign}: a fired steam {@link Boiler}, a {@link Deaerator}, a vapour-compression
 * {@link RefrigerationCycle}, an on-site {@link NitrogenSystem} generator, or a multi-pressure {@link SteamNetwork}
 * header cascade. Each model returns a schema-versioned JSON result with the design basis, sized duties/flows/power,
 * and associated CO<sub>2</sub> emissions and operating cost. The models are intended for early-stage utility
 * screening, not detailed mechanical design.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class UtilityDesignRunner {

  /** Fields that each utility uses, besides utilityType and name. */
  private static final Map<String, List<String>> FIELDS = Map.of("boiler",
      Arrays.asList("dutyKW", "duties", "boilerEfficiency", "fuelLowHeatingValueMJperKg", "steamEnthalpyRiseKJperKg",
          "annualOperatingHours", "carbonTaxPerTonne"),
      "deaerator", Arrays.asList("feedwaterFlowKgh", "feedwaterInletTempC", "operatingPressureBara"), "refrigeration",
      Arrays.asList("dutyKW", "duties", "refrigerant", "evaporatorTempC", "condenserTempC", "compressorEfficiency",
          "cycleEfficiency", "electricityCostPerKWh", "annualOperatingHours", "co2GridFactorKgPerKWh",
          "carbonTaxPerTonne"),
      "nitrogen",
      Arrays.asList("nitrogenDemandNm3h", "purityPercent", "deliveryPressureBarg", "generationMethod",
          "specificEnergyOverride", "electricityCostPerKWh", "annualOperatingHours", "co2GridFactorKgPerKWh",
          "carbonTaxPerTonne"),
      "steamnetwork",
      Arrays.asList("steamEnthalpyRiseKJperKg", "condensateReturnFraction", "levels", "demands", "localGeneration"));

  /**
   * Private constructor — all methods are static.
   */
  private UtilityDesignRunner() {
  }

  /**
   * Runs a utility-system design calculation from a JSON definition.
   *
   * @param json JSON with a {@code utilityType} ({@code boiler|deaerator|refrigeration|nitrogen|steamNetwork}) and the
   * corresponding design-basis parameters
   * @return JSON string with the schema-versioned design result, or a JSON error object
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("JSON input is null or empty");
    }
    try {
      JsonObject input = JsonParser.parseString(json).getAsJsonObject();
      String utilityType = input.has("utilityType") ? input.get("utilityType").getAsString() : "";
      if (utilityType == null) {
        utilityType = "";
      }
      String type = utilityType.trim().toLowerCase(Locale.ROOT);
      List<String> warnings = unusedFields(input, type);
      if ("boiler".equals(type)) {
        return withWarnings(designBoiler(input), warnings);
      } else if ("deaerator".equals(type)) {
        return withWarnings(designDeaerator(input), warnings);
      } else if ("refrigeration".equals(type)) {
        return withWarnings(designRefrigeration(input), warnings);
      } else if ("nitrogen".equals(type)) {
        return withWarnings(designNitrogen(input, warnings), warnings);
      } else if ("steamnetwork".equals(type)) {
        return withWarnings(designSteamNetwork(input, warnings), warnings);
      } else {
        return errorJson("Unknown utilityType: '" + utilityType
            + "'. Supported: boiler, deaerator, refrigeration, nitrogen, steamNetwork");
      }
    } catch (Exception e) {
      return errorJson("Utility design failed: " + e.getMessage());
    }
  }

  /**
   * Finds fields that the selected utility does not use, for example a misspelled name.
   *
   * @param input request
   * @param type utility type in lower case
   * @return one warning when there are unused fields
   */
  private static List<String> unusedFields(JsonObject input, String type) {
    List<String> warnings = new ArrayList<>();
    List<String> used = FIELDS.get(type);
    if (used != null) {
      List<String> unused = new ArrayList<>(input.keySet());
      unused.removeAll(used);
      unused.removeAll(Arrays.asList("utilityType", "name"));
      if (!unused.isEmpty()) {
        warnings.add(
            "Not used by " + type + ": " + String.join(", ", unused) + ". The fields are " + String.join(", ", used));
      }
    }
    return warnings;
  }

  /**
   * Adds warnings and a quality gate to a result.
   *
   * @param result result as JSON
   * @param warnings warnings, may be empty
   * @return the result, unchanged without warnings
   */
  private static String withWarnings(String result, List<String> warnings) {
    if (warnings.isEmpty()) {
      return result;
    }
    JsonObject reply = JsonParser.parseString(result).getAsJsonObject();
    JsonArray list = new JsonArray();
    warnings.forEach(list::add);
    reply.add("warnings", list);
    reply.add("qualityGate", ApiEnvelope.qualityGate("warning", warnings.get(0), true));
    return reply.toString();
  }

  /**
   * Requires at least one cooling or steam duty above zero.
   *
   * @param total sum of the duties in kW
   */
  private static void requireDuty(double total) {
    if (!(total > 0.0)) {
      throw new IllegalArgumentException("Give 'dutyKW' or 'duties' [{name, dutyKW}] with a duty above zero");
    }
  }

  /**
   * Designs a fired steam boiler package.
   *
   * @param input JSON design basis with optional {@code duties} array of {name, dutyKW}
   * @return JSON string with boiler sizing results
   */
  private static String designBoiler(JsonObject input) {
    Boiler boiler = new Boiler(getString(input, "name", "Boiler"));
    if (input.has("boilerEfficiency")) {
      boiler.setBoilerEfficiency(input.get("boilerEfficiency").getAsDouble());
    }
    if (input.has("fuelLowHeatingValueMJperKg")) {
      boiler.setFuelLowHeatingValueMJperKg(input.get("fuelLowHeatingValueMJperKg").getAsDouble());
    }
    if (input.has("steamEnthalpyRiseKJperKg")) {
      boiler.setSteamEnthalpyRiseKJperKg(input.get("steamEnthalpyRiseKJperKg").getAsDouble());
    }
    if (input.has("annualOperatingHours")) {
      boiler.setAnnualOperatingHours(input.get("annualOperatingHours").getAsDouble());
    }
    boolean added = false;
    if (input.has("duties") && input.get("duties").isJsonArray()) {
      JsonArray duties = input.getAsJsonArray("duties");
      for (JsonElement el : duties) {
        JsonObject d = el.getAsJsonObject();
        boiler.addSteamDuty(getString(d, "name", "Duty"), d.get("dutyKW").getAsDouble());
        added = true;
      }
    }
    if (!added && input.has("dutyKW")) {
      boiler.addSteamDuty(getString(input, "name", "Duty"), input.get("dutyKW").getAsDouble());
    }
    if (input.has("carbonTaxPerTonne")) {
      boiler.setCarbonTaxPerTonne(input.get("carbonTaxPerTonne").getAsDouble());
    }
    requireDuty(boiler.getTotalSteamDutyKW());
    return boiler.toJson();
  }

  /**
   * Designs a deaerator.
   *
   * @param input JSON design basis
   * @return JSON string with deaerator sizing results
   */
  private static String designDeaerator(JsonObject input) {
    Deaerator deaerator = new Deaerator(getString(input, "name", "Deaerator"));
    if (input.has("feedwaterFlowKgh")) {
      deaerator.setFeedwaterFlowKgh(input.get("feedwaterFlowKgh").getAsDouble());
    }
    if (input.has("feedwaterInletTempC")) {
      deaerator.setFeedwaterInletTempC(input.get("feedwaterInletTempC").getAsDouble());
    }
    if (input.has("operatingPressureBara")) {
      deaerator.setOperatingPressureBara(input.get("operatingPressureBara").getAsDouble());
    }
    deaerator.calculate();
    return deaerator.toJson();
  }

  /**
   * Designs a vapour-compression refrigeration cycle.
   *
   * @param input JSON design basis with optional {@code duties} array of {name, dutyKW}
   * @return JSON string with refrigeration sizing results
   */
  private static String designRefrigeration(JsonObject input) {
    RefrigerationCycle cycle = new RefrigerationCycle(getString(input, "name", "Refrigeration"));
    if (input.has("refrigerant")) {
      cycle.setRefrigerant(input.get("refrigerant").getAsString());
    }
    if (input.has("evaporatorTempC")) {
      cycle.setEvaporatorTempC(input.get("evaporatorTempC").getAsDouble());
    }
    if (input.has("condenserTempC")) {
      cycle.setCondenserTempC(input.get("condenserTempC").getAsDouble());
    }
    if (input.has("cycleEfficiency")) {
      cycle.setCycleEfficiency(input.get("cycleEfficiency").getAsDouble());
    }
    if (input.has("electricityCostPerKWh")) {
      cycle.setElectricityCostPerKWh(input.get("electricityCostPerKWh").getAsDouble());
    }
    if (input.has("annualOperatingHours")) {
      cycle.setAnnualOperatingHours(input.get("annualOperatingHours").getAsDouble());
    }
    boolean added = false;
    if (input.has("duties") && input.get("duties").isJsonArray()) {
      JsonArray duties = input.getAsJsonArray("duties");
      for (JsonElement el : duties) {
        JsonObject d = el.getAsJsonObject();
        cycle.addRefrigerationDuty(getString(d, "name", "Duty"), d.get("dutyKW").getAsDouble());
        added = true;
      }
    }
    if (!added && input.has("dutyKW")) {
      cycle.addRefrigerationDuty(getString(input, "name", "Duty"), input.get("dutyKW").getAsDouble());
    }
    if (input.has("compressorEfficiency")) {
      cycle.setCompressorEfficiency(input.get("compressorEfficiency").getAsDouble());
    }
    if (input.has("co2GridFactorKgPerKWh")) {
      cycle.setCo2GridFactorKgPerKWh(input.get("co2GridFactorKgPerKWh").getAsDouble());
    }
    if (input.has("carbonTaxPerTonne")) {
      cycle.setCarbonTaxPerTonne(input.get("carbonTaxPerTonne").getAsDouble());
    }
    requireDuty(cycle.getTotalRefrigerationDutyKW());
    return cycle.toJson();
  }

  /**
   * Designs an on-site nitrogen generation system.
   *
   * @param input JSON design basis
   * @param warnings list that gets a warning when the method can not give the purity
   * @return JSON string with nitrogen system sizing results
   */
  private static String designNitrogen(JsonObject input, List<String> warnings) {
    if (!input.has("nitrogenDemandNm3h")) {
      throw new IllegalArgumentException("Give 'nitrogenDemandNm3h'");
    }
    NitrogenSystem nitrogen = new NitrogenSystem(getString(input, "name", "Nitrogen System"));
    if (input.has("nitrogenDemandNm3h")) {
      nitrogen.setNitrogenDemandNm3h(input.get("nitrogenDemandNm3h").getAsDouble());
    }
    if (input.has("purityPercent")) {
      nitrogen.setPurityPercent(input.get("purityPercent").getAsDouble());
    }
    if (input.has("deliveryPressureBarg")) {
      nitrogen.setDeliveryPressureBarg(input.get("deliveryPressureBarg").getAsDouble());
    }
    if (input.has("generationMethod")) {
      String method = input.get("generationMethod").getAsString().trim().toUpperCase();
      nitrogen.setGenerationMethod(NitrogenSystem.GenerationMethod.valueOf(method));
    }
    if (input.has("specificEnergyOverride")) {
      nitrogen.setSpecificEnergyOverride(input.get("specificEnergyOverride").getAsDouble());
    }
    if (input.has("electricityCostPerKWh")) {
      nitrogen.setElectricityCostPerKWh(input.get("electricityCostPerKWh").getAsDouble());
    }
    if (input.has("annualOperatingHours")) {
      nitrogen.setAnnualOperatingHours(input.get("annualOperatingHours").getAsDouble());
    }
    if (input.has("co2GridFactorKgPerKWh")) {
      nitrogen.setCo2GridFactorKgPerKWh(input.get("co2GridFactorKgPerKWh").getAsDouble());
    }
    if (input.has("carbonTaxPerTonne")) {
      nitrogen.setCarbonTaxPerTonne(input.get("carbonTaxPerTonne").getAsDouble());
    }
    nitrogen.calculate();
    if (!nitrogen.isPurityWithinMethod()) {
      warnings
          .add("The generation method does not normally give this purity. Power and air feed are too low. Use PSA or "
              + "CRYOGENIC, or vendor data with specificEnergyOverride.");
    }
    return nitrogen.toJson();
  }

  /**
   * Designs a multi-pressure steam header network with an integrated boiler and deaerator.
   *
   * @param input JSON design basis with {@code levels}, {@code demands}, and {@code localGeneration} arrays
   * @param warnings list that gets a warning for steam that is not used
   * @return JSON string with steam network sizing results
   */
  private static String designSteamNetwork(JsonObject input, List<String> warnings) {
    SteamNetwork network = new SteamNetwork(getString(input, "name", "Steam Network"));
    if (input.has("steamEnthalpyRiseKJperKg")) {
      network.setSteamEnthalpyRiseKJperKg(input.get("steamEnthalpyRiseKJperKg").getAsDouble());
    }
    if (input.has("condensateReturnFraction")) {
      network.setCondensateReturnFraction(input.get("condensateReturnFraction").getAsDouble());
    }
    if (input.has("levels") && input.get("levels").isJsonArray()) {
      for (JsonElement el : input.getAsJsonArray("levels")) {
        JsonObject lvl = el.getAsJsonObject();
        network.addLevel(getString(lvl, "name", "Level"), lvl.get("pressureBara").getAsDouble(),
            lvl.get("saturationTempC").getAsDouble());
      }
    }
    if (input.has("demands") && input.get("demands").isJsonArray()) {
      for (JsonElement el : input.getAsJsonArray("demands")) {
        JsonObject d = el.getAsJsonObject();
        network.addDemand(d.get("level").getAsString(), d.get("demandKgh").getAsDouble());
      }
    }
    if (input.has("localGeneration") && input.get("localGeneration").isJsonArray()) {
      for (JsonElement el : input.getAsJsonArray("localGeneration")) {
        JsonObject g = el.getAsJsonObject();
        network.setLocalGeneration(g.get("level").getAsString(), g.get("generationKgh").getAsDouble());
      }
    }
    network.calculate();
    String result = network.toJson();
    for (JsonElement level : JsonParser.parseString(result).getAsJsonObject().getAsJsonArray("headers")) {
      double surplus = level.getAsJsonObject().get("surplus_kg_per_h").getAsDouble();
      if (surplus > 0.0) {
        warnings.add(String.format(Locale.ROOT, "%s makes %.0f kg/h more steam than the network can use there or below",
            level.getAsJsonObject().get("name").getAsString(), surplus));
      }
    }
    return result;
  }

  /**
   * Reads an optional string property from a JSON object.
   *
   * @param obj the JSON object
   * @param key the property name
   * @param fallback the value returned when the property is absent
   * @return the string value, or {@code fallback} when absent
   */
  private static String getString(JsonObject obj, String key, String fallback) {
    return obj.has(key) ? obj.get(key).getAsString() : fallback;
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
