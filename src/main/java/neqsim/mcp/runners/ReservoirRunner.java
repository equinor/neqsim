package neqsim.mcp.runners;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.reservoir.Well;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Stateless reservoir simulation runner for MCP integration.
 *
 * <p>
 * Supports simple reservoir material balance (tank model) with producer and injector wells. Provides production
 * forecasting by running transient steps to simulate depletion over time.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class ReservoirRunner {

  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private ReservoirRunner() {
  }

  /**
   * Runs a reservoir simulation from a JSON input string.
   *
   * @param json the JSON reservoir specification
   * @return a JSON string with status and production results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty", "Provide a valid JSON reservoir specification");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    long startTime = System.currentTimeMillis();

    try {
      if (input.has("action") && "vfp".equals(input.get("action").getAsString())) {
        return VfpTableRunner.run(json);
      }
      if (input.has("action")) {
        return errorJson("UNKNOWN_ACTION", "Unsupported reservoir action",
            "Use vfp or omit action for material balance");
      }
      // --- Create reservoir fluid ---
      if (!input.has("components")) {
        return errorJson("MISSING_COMPONENTS", "No 'components' specified",
            "Provide a components map for the reservoir fluid");
      }
      SystemInterface fluid = createFluidFromInput(input);

      // --- Reservoir volumes ---
      double gasVolume = input.has("gasVolume_Sm3") ? input.get("gasVolume_Sm3").getAsDouble() : 1e9;
      double oilVolume = input.has("oilVolume_Sm3") ? input.get("oilVolume_Sm3").getAsDouble() : 0;
      double waterVolume = input.has("waterVolume_Sm3") ? input.get("waterVolume_Sm3").getAsDouble() : 0;

      if (waterVolume > 0 && !fluid.hasComponent("water")) {
        return errorJson("MISSING_WATER", "Positive waterVolume_Sm3 requires water in components",
            "Include water in the fluid basis or set waterVolume_Sm3 to zero");
      }
      // --- Create reservoir ---
      SimpleReservoir reservoir = new SimpleReservoir("Reservoir");
      reservoir.setReservoirFluid(fluid, gasVolume, oilVolume, waterVolume);

      // --- Add producers ---
      JsonArray producers = input.has("producers") ? input.getAsJsonArray("producers") : null;
      int numProducers = 1;
      if (producers != null) {
        numProducers = producers.size();
      }

      ProcessSystem process = new ProcessSystem();
      process.add(reservoir);

      Well[] wells = new Well[numProducers];
      String[] types = new String[numProducers];
      Set<String> names = new HashSet<>();
      for (int i = 0; i < numProducers; i++) {
        JsonObject prod = producers == null ? new JsonObject() : producers.get(i).getAsJsonObject();
        String name = prod.has("name") ? prod.get("name").getAsString() : "Producer-" + (i + 1);
        if (!names.add(name) || name.trim().isEmpty()) {
          throw new IllegalArgumentException("Well names must be unique and nonempty: " + name);
        }
        String type = prod.has("type") ? prod.get("type").getAsString() : "gas";
        types[i] = type;
        String phase = type.startsWith("water") ? "aqueous" : type.startsWith("gas") ? "gas" : "oil";
        if (!fluid.hasPhaseType(phase)) {
          throw new IllegalArgumentException("Well " + name + " requires reservoir phase " + phase);
        }
        StreamInterface stream;
        switch (type) {
        case "oil":
          stream = reservoir.addOilProducer(name);
          break;
        case "gas":
          stream = reservoir.addGasProducer(name);
          break;
        case "water":
          stream = reservoir.addWaterProducer(name);
          break;
        case "waterInjector":
          stream = reservoir.addWaterInjector(name);
          break;
        case "gasInjector":
          stream = reservoir.addGasInjector(name);
          break;
        default:
          throw new IllegalArgumentException("Use gas, oil, water, gasInjector or waterInjector for " + name);
        }
        stream.setName(name);
        wells[i] = new Well(name);
        wells[i].setStream(stream);
        if (prod.has("flowRate")) {
          JsonObject fr = prod.getAsJsonObject("flowRate");
          double rate = fr.get("value").getAsDouble();
          if (!Double.isFinite(rate) || rate < 0) {
            throw new IllegalArgumentException("Invalid rate for " + name);
          }
          if (!"gas".equals(phase) && !fr.has("unit")) {
            throw new IllegalArgumentException("Specify flowRate.unit for " + name);
          }
          String unit = fr.has("unit") ? fr.get("unit").getAsString() : "MSm3/day";
          if (!"gas".equals(phase) && ("Sm3/day".equals(unit) || "MSm3/day".equals(unit))) {
            wells[i].setStandardPhaseRate(phase, rate * ("MSm3/day".equals(unit) ? 1.0e6 : 1.0));
          } else if ("gas".equals(phase) || "kg/hr".equals(unit) || "kg/sec".equals(unit)) {
            stream.setFlowRate(rate, unit);
          } else {
            throw new IllegalArgumentException("Use kg/hr, kg/sec, Sm3/day or MSm3/day for " + name);
          }
        } else if (!"gas".equals(type)) {
          throw new IllegalArgumentException("Specify flowRate for " + name);
        }
        process.add(stream);
      }

      // --- Run initial steady state ---
      process.run();

      // --- Run transient if timeSteps specified ---
      JsonObject data = new JsonObject();
      data.addProperty("volumeBasis", "Legacy *_Sm3 inputs are phase volumes in m3 at reservoir conditions");
      data.addProperty("rateBasis",
          "Initial settings, fixed mass basis. Reported phase rates at 15 C and 1.01325 bara");
      if (input.has("simulationYears") || input.has("timeSteps")) {
        int years = input.has("simulationYears") ? input.get("simulationYears").getAsInt() : 20;
        double dtDays = input.has("timeStepDays") ? input.get("timeStepDays").getAsDouble() : 30.0;
        if (!Double.isFinite(dtDays) || dtDays <= 0 || years < 0 || years * 365.0 / dtDays > 100000) {
          throw new IllegalArgumentException("Use positive timeStepDays and 0 to 100000 simulation steps");
        }
        int steps = (int) (years * 365.0 / dtDays);

        JsonArray timeArr = new JsonArray();
        JsonArray pressureArr = new JsonArray();
        JsonArray gasInPlaceArr = new JsonArray();
        JsonArray oilInPlaceArr = new JsonArray();
        JsonArray cumGasArr = new JsonArray();
        JsonArray cumOilArr = new JsonArray();

        for (int step = 0; step <= steps; step++) {
          double time_days = step * dtDays;
          timeArr.add(time_days / 365.0);
          pressureArr.add(reservoir.getReservoirFluid().getPressure());
          gasInPlaceArr.add(reservoir.getGasInPlace("GSm3"));
          oilInPlaceArr.add(reservoir.getOilInPlace("MSm3"));
          cumGasArr.add(reservoir.getGasProductionTotal("GSm3"));
          cumOilArr.add(reservoir.getOilProductionTotal("MSm3"));

          if (step < steps) {
            process.runTransient(dtDays * 24.0 * 3600.0);
          }
        }

        data.add("time_years", timeArr);
        data.add("reservoirPressure_bara", pressureArr);
        data.add("gasInPlace_GSm3", gasInPlaceArr);
        data.add("oilInPlace_MSm3", oilInPlaceArr);
        data.add("cumulativeGasProduction_GSm3", cumGasArr);
        data.add("cumulativeOilProduction_MSm3", cumOilArr);
      } else {
        // Single-step results
        data.addProperty("reservoirPressure_bara", reservoir.getReservoirFluid().getPressure());
        data.addProperty("gasInPlace_GSm3", reservoir.getGasInPlace("GSm3"));
        data.addProperty("oilInPlace_MSm3", reservoir.getOilInPlace("MSm3"));
      }

      // --- Producer stream results ---
      JsonArray prodResults = new JsonArray();
      for (int i = 0; i < numProducers; i++) {
        JsonObject pr = new JsonObject();
        Well well = wells[i];
        pr.addProperty("name", well.getName());
        pr.addProperty("type", types[i]);
        pr.addProperty("massRate_kg_hr", well.getStream().getFlowRate("kg/hr"));
        double gas = well.getStdGasProduction() * 86400.0;
        double oil = well.getStdOilProduction() * 86400.0;
        double water = well.getStdWaterProduction() * 86400.0;
        pr.addProperty("gas_Sm3_day", gas);
        pr.addProperty("oil_Sm3_day", oil);
        pr.addProperty("water_Sm3_day", water);
        if (oil > 0) {
          pr.addProperty("GOR_Sm3_Sm3", gas / oil);
        }
        if (water + oil > 0) {
          pr.addProperty("waterCut", water / (water + oil));
        }
        pr.addProperty("temperature_C", well.getStream().getTemperature() - 273.15);
        pr.addProperty("pressure_bara", well.getStream().getPressure());
        prodResults.add(pr);
      }
      data.add("producers", prodResults);

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("reservoir simulation (material balance)");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      result.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("RESERVOIR_ERROR", "Reservoir simulation failed: " + e.getMessage(),
          "Check fluid definition and reservoir parameters");
    }
  }

  /**
   * Creates a fluid system from the JSON input.
   *
   * @param input the JSON object
   * @return the configured fluid system
   */
  private static SystemInterface createFluidFromInput(JsonObject input) {
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase() : "SRK";
    double tempK = input.has("reservoirTemperature_C") ? input.get("reservoirTemperature_C").getAsDouble() + 273.15
        : 373.15;
    double pBara = input.has("reservoirPressure_bara") ? input.get("reservoirPressure_bara").getAsDouble() : 200.0;
    SystemInterface fluid;
    switch (model.toUpperCase()) {
    case "PR":
      fluid = new SystemPrEos(tempK, pBara);
      break;
    default:
      fluid = new SystemSrkEos(tempK, pBara);
      break;
    }
    JsonObject comps = input.getAsJsonObject("components");
    for (Map.Entry<String, JsonElement> entry : comps.entrySet()) {
      fluid.addComponent(entry.getKey(), entry.getValue().getAsDouble());
    }
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);
    fluid.setMixingRule(mixingRule);
    fluid.setMultiPhaseCheck(true);
    return fluid;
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
