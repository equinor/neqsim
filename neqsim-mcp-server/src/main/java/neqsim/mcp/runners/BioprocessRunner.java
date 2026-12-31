package neqsim.mcp.runners;

import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.reactor.AnaerobicDigester;
import neqsim.process.equipment.reactor.BiomassGasifier;
import neqsim.process.equipment.reactor.FermentationReactor;
import neqsim.process.equipment.reactor.PyrolysisReactor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Stateless bioprocessing runner for MCP integration.
 *
 * <p>
 * Supports four reactor types: anaerobic digestion, fermentation, biomass gasification, and pyrolysis. Each takes
 * feedstock parameters and returns process outputs (biogas, syngas, bio-oil, char yields, energy recovery, etc.).
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class BioprocessRunner {

  /** Shared Gson instance used to parse bioprocess inputs and serialize results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private BioprocessRunner() {
  }

  /**
   * Runs a bioprocess simulation from a JSON input.
   *
   * <p>
   * The "reactorType" field determines which reactor is used:
   * </p>
   * <ul>
   * <li>"anaerobicDigester" — biogas production from organic waste</li>
   * <li>"fermentation" — microbial fermentation (ethanol, etc.)</li>
   * <li>"gasifier" — thermochemical biomass gasification to syngas</li>
   * <li>"pyrolysis" — thermal decomposition to char, bio-oil, gas</li>
   * </ul>
   *
   * @param json the JSON bioprocess specification
   * @return a JSON string with bioprocess results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty", "Provide a valid JSON bioprocess specification");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    String reactorType = input.has("reactorType") ? input.get("reactorType").getAsString().toLowerCase()
        : "anaerobicdigester";

    switch (reactorType) {
    case "fermentation":
    case "fermenter":
      return runFermentation(input);
    case "gasifier":
      return runGasification(input);
    case "pyrolysis":
      return runPyrolysis(input);
    case "anaerobicdigester":
      return runAnaerobicDigestion(input);
    default:
      return errorJson("UNKNOWN_REACTOR_TYPE", "Unknown reactorType: " + input.get("reactorType").getAsString(),
          "Use anaerobicDigester, fermentation, gasifier or pyrolysis");
    }
  }

  /**
   * Runs an anaerobic digestion simulation.
   *
   * @param input the JSON input
   * @return the results as JSON
   */
  private static String runAnaerobicDigestion(JsonObject input) {
    long startTime = System.currentTimeMillis();
    // The two values are set together, so one of them alone would be dropped and leave a digester without feed.
    if (!input.has("feedRate_kgPerHr") || !input.has("totalSolidsFraction")) {
      return errorJson("INPUT_ERROR", "The digester needs both 'feedRate_kgPerHr' and 'totalSolidsFraction'",
          "Provide the wet feed in kg/hr and the fraction of dry solids in it, for example 0.25 for food waste");
    }
    try {
      // Create a feed stream with biogas-relevant components
      SystemInterface fluid = new SystemSrkEos(273.15 + 37.0, 1.013);
      fluid.addComponent("methane", 0.6);
      fluid.addComponent("CO2", 0.35);
      fluid.addComponent("nitrogen", 0.03);
      fluid.addComponent("H2S", 0.02);
      fluid.setMixingRule("classic");

      Stream feed = new Stream("Feed", fluid);
      feed.setFlowRate(1000.0, "kg/hr");
      feed.run();

      AnaerobicDigester digester = new AnaerobicDigester("AD Reactor", feed);

      // Configure from input
      if (input.has("substrateType")) {
        String st = input.get("substrateType").getAsString().toUpperCase();
        digester.setSubstrateType(AnaerobicDigester.SubstrateType.valueOf(st));
      }
      if (input.has("feedRate_kgPerHr") && input.has("totalSolidsFraction")) {
        digester.setFeedRate(input.get("feedRate_kgPerHr").getAsDouble(),
            input.get("totalSolidsFraction").getAsDouble());
      }
      if (input.has("temperature_C")) {
        digester.setDigesterTemperature(input.get("temperature_C").getAsDouble(), "C");
      }
      if (input.has("specificMethaneYield_Nm3PerKgVS")) {
        digester.setSpecificMethaneYield(input.get("specificMethaneYield_Nm3PerKgVS").getAsDouble());
      }
      if (input.has("vsDestruction")) {
        digester.setVSDestruction(input.get("vsDestruction").getAsDouble());
      }
      if (input.has("methaneFraction")) {
        digester.setMethaneFraction(input.get("methaneFraction").getAsDouble());
      }
      if (input.has("volume_m3")) {
        digester.setVesselVolume(input.get("volume_m3").getAsDouble());
      }
      selectDigestionModel(digester, input);

      // Run
      ProcessSystem process = new ProcessSystem();
      process.add(feed);
      process.add(digester);
      process.run();

      // Build response
      JsonObject data = new JsonObject();
      data.addProperty("biogasFlowRate_Nm3PerDay", digester.getBiogasFlowRateNm3PerDay());
      data.addProperty("methaneProduction_Nm3PerDay", digester.getMethaneProductionNm3PerDay());
      data.addProperty("vsDestruction", digester.getActualVsDestruction());
      if (input.has("volume_m3")) {
        data.addProperty("hydraulicRetentionTime_days", digester.getHydraulicRetentionTimeDays());
      }
      data.addProperty("digestionModel", digester.getDigestionResult().getModelIdentifier());
      data.add("modelLimitations", GSON.toJsonTree(digester.getDigestionResult().getWarnings()));

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("anaerobic digestion simulation");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      publishWarnings(response, digester.getOperatingWarnings(), provenance);
      response.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(response);
    } catch (Exception e) {
      return errorJson("AD_ERROR", "Anaerobic digestion simulation failed: " + e.getMessage(),
          "Check substrate type and feed parameters");
    }
  }

  /**
   * Selects the conversion model of the digester. Without a selection, the digester keeps its prescribed yields.
   *
   * @param digester digester to configure
   * @param input the JSON input
   * @throws IllegalArgumentException if the model is unknown, or if a model that needs the retention time has no volume
   */
  private static void selectDigestionModel(AnaerobicDigester digester, JsonObject input) {
    if (!input.has("digestionModel")) {
      return;
    }
    String model = input.get("digestionModel").getAsString();
    if ("FIRST_ORDER_HYDROLYSIS".equalsIgnoreCase(model)) {
      if (!input.has("volume_m3")) {
        throw new IllegalArgumentException(
            "digestionModel FIRST_ORDER_HYDROLYSIS needs 'volume_m3', because the yield depends on the retention time");
      }
      digester.useFirstOrderHydrolysisModel();
    } else if (!"PRESCRIBED_YIELD".equalsIgnoreCase(model)) {
      throw new IllegalArgumentException(
          "Unknown digestionModel '" + model + "'. Use PRESCRIBED_YIELD or FIRST_ORDER_HYDROLYSIS");
    }
  }

  /**
   * Runs a fermentation reactor simulation.
   *
   * @param input the JSON input
   * @return the results as JSON
   */
  private static String runFermentation(JsonObject input) {
    long startTime = System.currentTimeMillis();
    try {
      SystemInterface fluid = new SystemSrkEos(273.15 + 32.0, 1.013);
      fluid.addComponent("ethanol", 0.05);
      fluid.addComponent("water", 0.90);
      fluid.addComponent("CO2", 0.05);
      fluid.setMixingRule("classic");

      Stream feed = new Stream("Feed", fluid);
      feed.setFlowRate(500.0, "kg/hr");
      feed.run();

      FermentationReactor reactor = new FermentationReactor("Fermenter", feed);

      // Configure from input
      if (input.has("kineticModel")) {
        String km = input.get("kineticModel").getAsString().toUpperCase();
        reactor.setKineticModel(FermentationReactor.KineticModel.valueOf(km));
      }
      if (input.has("operationMode")) {
        String om = input.get("operationMode").getAsString().toUpperCase();
        reactor.setOperationMode(FermentationReactor.OperationMode.valueOf(om));
      }
      if (input.has("maxSpecificGrowthRate")) {
        reactor.setMaxSpecificGrowthRate(input.get("maxSpecificGrowthRate").getAsDouble());
      }
      if (input.has("monodConstant")) {
        reactor.setMonodConstant(input.get("monodConstant").getAsDouble());
      }
      if (input.has("yieldBiomass")) {
        reactor.setYieldBiomass(input.get("yieldBiomass").getAsDouble());
      }
      if (input.has("yieldProduct")) {
        reactor.setYieldProduct(input.get("yieldProduct").getAsDouble());
      }
      if (input.has("substrateConcentration_gPerL")) {
        reactor.setSubstrateConcentration(input.get("substrateConcentration_gPerL").getAsDouble());
      }
      if (input.has("biomassConcentration_gPerL")) {
        reactor.setBiomassConcentration(input.get("biomassConcentration_gPerL").getAsDouble());
      }
      if (input.has("volume_m3")) {
        reactor.setVesselVolume(input.get("volume_m3").getAsDouble());
      }
      if (input.has("residenceTime_hr")) {
        reactor.setResidenceTime(input.get("residenceTime_hr").getAsDouble(), "hr");
      }
      if (input.has("temperature_C")) {
        reactor.setReactorTemperature(input.get("temperature_C").getAsDouble(), "C");
      }

      ProcessSystem process = new ProcessSystem();
      process.add(feed);
      process.add(reactor);
      process.run();

      JsonObject data = new JsonObject();
      data.addProperty("substrateConversion", reactor.getSubstrateConversion());
      data.addProperty("productivity", reactor.getProductivity());

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("fermentation reactor simulation");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      response.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(response);
    } catch (Exception e) {
      return errorJson("FERMENTATION_ERROR", "Fermentation simulation failed: " + e.getMessage(),
          "Check kinetic model parameters");
    }
  }

  /**
   * Runs a biomass gasification simulation.
   *
   * @param input the JSON input
   * @return the results as JSON
   */
  private static String runGasification(JsonObject input) {
    long startTime = System.currentTimeMillis();
    try {
      if (!input.has("biomass") || !input.get("biomass").isJsonObject()) {
        return errorJson("INPUT_ERROR", "The gasifier needs a biomass composition",
            "Provide 'biomass' with the elements and ash in wt%, and moisture as a mass fraction");
      }
      BiomassGasifier gasifier = new BiomassGasifier("Gasifier");
      BiomassCharacterization biomass = createBiomass(input.getAsJsonObject("biomass"));
      double feedRate = input.has("feedRate_kgPerHr") ? input.get("feedRate_kgPerHr").getAsDouble() : 1000.0;
      gasifier.setBiomass(biomass, feedRate);

      // Gasifier configuration
      if (input.has("gasifierType")) {
        gasifier.setGasifierType(
            BiomassGasifier.GasifierType.valueOf(input.get("gasifierType").getAsString().toUpperCase()));
      }
      if (input.has("agentType")) {
        gasifier.setAgentType(BiomassGasifier.AgentType.valueOf(input.get("agentType").getAsString().toUpperCase()));
      }
      if (input.has("equivalenceRatio")) {
        gasifier.setEquivalenceRatio(input.get("equivalenceRatio").getAsDouble());
      }
      if (input.has("steamToBiomassRatio")) {
        gasifier.setSteamToBiomassRatio(input.get("steamToBiomassRatio").getAsDouble());
      }
      if (input.has("temperature_C")) {
        gasifier.setGasificationTemperature(input.get("temperature_C").getAsDouble(), "C");
      }
      if (input.has("pressure_bara")) {
        gasifier.setGasificationPressure(input.get("pressure_bara").getAsDouble());
      }
      if (input.has("carbonConversionEfficiency")) {
        gasifier.setCarbonConversionEfficiency(input.get("carbonConversionEfficiency").getAsDouble());
      }

      gasifier.run();

      JsonObject data = new JsonObject();
      data.addProperty("coldGasEfficiency", gasifier.getColdGasEfficiency());
      data.addProperty("syngasYield_Nm3PerKg", gasifier.getSyngasYieldNm3PerKg());
      data.addProperty("syngasLHV_MjPerNm3", gasifier.getSyngasLHVMjPerNm3());
      data.addProperty("charYieldFraction", gasifier.getCharYieldFraction());
      data.addProperty("syngasTemperature_C", gasifier.getSyngasOutStream().getTemperature("C"));
      data.add("syngasComposition_molFrac", GSON.toJsonTree(gasifier.getResults().get("syngasComposition_molFrac")));

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("biomass gasification simulation");
      provenance.setConverged(true); // the gasifier throws when its equilibrium does not converge
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      publishWarnings(response, gasifier.getWarnings(), provenance);
      response.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(response);
    } catch (Exception e) {
      return errorJson("GASIFICATION_ERROR", "Gasification simulation failed: " + e.getMessage(),
          "Check biomass characterization and gasifier parameters");
    }
  }

  /**
   * Creates the feedstock of the gasifier or the pyrolysis reactor.
   *
   * <p>
   * The composition may be given on a dry basis (the elements and ash add up to 100) or on a dry-ash-free basis (the
   * elements add up to 100). Only the ratios between the elements are used: they are scaled to 100 % of the
   * dry-ash-free material, which gives the correct composition for both.
   * </p>
   *
   * @param input biomass object of the request
   * @return biomass characterization
   * @throws IllegalArgumentException if a value is missing or outside its physical range
   */
  private static BiomassCharacterization createBiomass(JsonObject input) {
    if (!input.has("carbon")) {
      throw new IllegalArgumentException("biomass.carbon is required");
    }
    double carbon = getNumber(input, "carbon", 0.0);
    double hydrogen = getNumber(input, "hydrogen", 6.0);
    double oxygen = getNumber(input, "oxygen", 42.0);
    double nitrogen = getNumber(input, "nitrogen", 0.5);
    double sulfur = getNumber(input, "sulfur", 0.1);
    double ash = getNumber(input, "ash", 1.0);
    double moisture = getNumber(input, "moisture", 0.15);

    double elementSum = carbon + hydrogen + oxygen + nitrogen + sulfur;
    if (!(Math.min(carbon, Math.min(Math.min(hydrogen, oxygen), Math.min(nitrogen, sulfur))) >= 0.0)
        || !(elementSum > 0.0 && elementSum <= 101.0)) {
      throw new IllegalArgumentException(
          "biomass elements are wt% and must be non-negative with a sum up to 100, but the sum is " + elementSum);
    }
    if (!(moisture >= 0.0 && moisture < 1.0)) {
      throw new IllegalArgumentException("biomass.moisture is a mass fraction from 0 to 1, but it is " + moisture);
    }

    BiomassCharacterization biomass = new BiomassCharacterization("Biomass");
    double toDryAshFree = 100.0 / elementSum;
    biomass.setUltimateAnalysis(carbon * toDryAshFree, hydrogen * toDryAshFree, oxygen * toDryAshFree,
        nitrogen * toDryAshFree, sulfur * toDryAshFree, 0.0);
    biomass.setProximateAnalysis(moisture * 100.0, 80.0, 20.0 - ash, ash);
    return biomass;
  }

  /**
   * Reads a number from a JSON object.
   *
   * @param input JSON object
   * @param name property name
   * @param defaultValue value used when the property is absent
   * @return the number
   */
  private static double getNumber(JsonObject input, String name, double defaultValue) {
    return input.has(name) ? input.get(name).getAsDouble() : defaultValue;
  }

  /**
   * Copies model warnings to the reply and lowers its quality gate, so that a client that reads only the envelope sees
   * them. A reply without warnings is left unchanged.
   *
   * @param response reply to extend
   * @param modelWarnings warnings of the model
   * @param provenance provenance block of the reply
   */
  private static void publishWarnings(JsonObject response, List<String> modelWarnings, ResultProvenance provenance) {
    if (modelWarnings.isEmpty()) {
      return;
    }
    for (String warning : modelWarnings) {
      provenance.addApplicabilityWarning(warning);
    }
    response.add("warnings", GSON.toJsonTree(modelWarnings));
    response.add("qualityGate",
        ApiEnvelope.qualityGate("warning", "Calculation completed with model applicability warnings", true));
  }

  /**
   * Runs a pyrolysis reactor simulation.
   *
   * @param input the JSON input
   * @return the results as JSON
   */
  private static String runPyrolysis(JsonObject input) {
    long startTime = System.currentTimeMillis();
    try {
      if (!input.has("biomass") || !input.get("biomass").isJsonObject()) {
        return errorJson("INPUT_ERROR", "The pyrolysis reactor needs a biomass composition",
            "Provide 'biomass' with the elements and ash in wt%, and moisture as a mass fraction");
      }
      PyrolysisReactor reactor = new PyrolysisReactor("Pyrolysis");
      BiomassCharacterization biomass = createBiomass(input.getAsJsonObject("biomass"));
      double feedRate = input.has("feedRate_kgPerHr") ? input.get("feedRate_kgPerHr").getAsDouble() : 1000.0;
      reactor.setBiomass(biomass, feedRate);

      // Pyrolysis configuration
      if (input.has("mode")) {
        reactor.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.valueOf(input.get("mode").getAsString().toUpperCase()));
      }
      if (input.has("temperature_C")) {
        reactor.setPyrolysisTemperature(input.get("temperature_C").getAsDouble(), "C");
      }
      if (input.has("pressure_bara")) {
        reactor.setReactorPressure(input.get("pressure_bara").getAsDouble());
      }
      if (input.has("heatingRate_KPerS")) {
        reactor.setHeatingRate(input.get("heatingRate_KPerS").getAsDouble());
      }
      if (input.has("vapourResidenceTime_s")) {
        reactor.setVapourResidenceTime(input.get("vapourResidenceTime_s").getAsDouble());
      }

      reactor.run();

      JsonObject data = new JsonObject();
      data.addProperty("charYield", reactor.getActualCharYield());
      data.addProperty("bioOilYield", reactor.getActualBioOilYield());
      data.addProperty("gasYield", reactor.getActualGasYield());
      data.addProperty("bioOilHHV_MjPerKg", reactor.getBioOilHHV());
      data.addProperty("biocharHHV_MjPerKg", reactor.getBiocharHHV());
      data.addProperty("gasLHV_MjPerNm3", reactor.getGasLHVMjPerNm3());
      data.addProperty("energyYield", reactor.getEnergyYield());
      Map<String, Object> results = reactor.getResults();
      for (String name : new String[] {"gasFlow_kgPerHr", "bioOilFlow_kgPerHr", "biocharFlow_kgPerHr",
          "gasComposition_molFrac"}) {
        data.add(name, GSON.toJsonTree(results.get(name)));
      }

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("pyrolysis simulation");
      provenance.setConverged(true); // the reactor throws when its equilibrium does not converge
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      publishWarnings(response, reactor.getWarnings(), provenance);
      response.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(response);
    } catch (Exception e) {
      return errorJson("PYROLYSIS_ERROR", "Pyrolysis simulation failed: " + e.getMessage(),
          "Check biomass characterization and pyrolysis mode");
    }
  }

  /**
   * Creates a standard error JSON string.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return the error JSON string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);
    error.add("errors", errors);
    return GSON.toJson(error);
  }
}
