package neqsim.mcp.runners;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.reservoir.Well;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.fielddevelopment.subsea.SubseaProductionSystem;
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

  /** Gas volume in m3 when the input has no volume at all. */
  private static final double DEFAULT_GAS_VOLUME_M3 = 1.0e9;

  /** Input field for each phase of the tank. */
  private static final Map<String, String> VOLUME_FIELDS = Map.of("gas", "gasVolume_Sm3", "oil", "oilVolume_Sm3",
      "aqueous", "waterVolume_Sm3");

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
      if (input.has("action") && "productionForecast".equals(input.get("action").getAsString())) {
        return GSON.toJson(VfpTableRunner.forecast(input));
      }
      if (input.has("action") && "subsea".equals(input.get("action").getAsString())) {
        return subsea(input);
      }
      if (input.has("action") && "vfp".equals(input.get("action").getAsString())) {
        return VfpTableRunner.run(json);
      }
      if (input.has("action") && "exportReservoirCoupling".equals(input.get("action").getAsString())) {
        return exportCoupling(input);
      }
      if (input.has("action")) {
        return errorJson("UNKNOWN_ACTION", "Unsupported reservoir action",
            "Use subsea, productionForecast, exportReservoirCoupling, vfp or omit action for material balance");
      }
      // --- Create reservoir fluid ---
      if (!input.has("components")) {
        return errorJson("MISSING_COMPONENTS", "No 'components' specified",
            "Provide a components map for the reservoir fluid");
      }
      for (String list : new String[] {"injectors", "waterInjectors", "gasInjectors", "wells"}) {
        if (input.has(list)) {
          throw new IllegalArgumentException("'" + list + "' is not an input. Put all wells in 'producers', with type "
              + "waterInjector or gasInjector for the injection wells");
        }
      }
      SystemInterface fluid = createFluidFromInput(input);

      // --- Reservoir volumes ---
      // The default is only for an input without any volume. A user who gives oil or water has no gas cap.
      boolean useDefaultVolume = VOLUME_FIELDS.values().stream().noneMatch(input::has);
      double gasVolume = useDefaultVolume ? DEFAULT_GAS_VOLUME_M3 : readVolume(input, "gas");
      double oilVolume = readVolume(input, "oil");
      double waterVolume = readVolume(input, "aqueous");

      if (waterVolume > 0 && !fluid.hasComponent("water")) {
        return errorJson("MISSING_WATER", "Positive waterVolume_Sm3 requires water in components",
            "Include water in the fluid basis or set waterVolume_Sm3 to zero");
      }
      // --- Create reservoir ---
      SimpleReservoir reservoir = new SimpleReservoir("Reservoir");
      String volumeBasis = input.has("volumeBasis") ? input.get("volumeBasis").getAsString() : "corrected";
      if (!"corrected".equals(volumeBasis) && !"eos".equals(volumeBasis)) {
        throw new IllegalArgumentException("Use corrected or eos for volumeBasis, not " + volumeBasis);
      }
      reservoir.setUseCorrectedVolume("corrected".equals(volumeBasis));
      reservoir.setReservoirFluid(fluid, gasVolume, oilVolume, waterVolume);
      JsonArray warnings = createVolumeWarnings(reservoir, useDefaultVolume);
      if (input.has("lowPressureLimit_bara")) {
        double limit = input.get("lowPressureLimit_bara").getAsDouble();
        if (!(limit > 0.0) || Double.isInfinite(limit)) {
          throw new IllegalArgumentException("lowPressureLimit_bara must be above zero");
        }
        reservoir.setLowPressureLimit(limit, "bara");
      }
      if (isBelowLimit(reservoir)) {
        throw new IllegalArgumentException("The reservoir pressure " + reservoir.getReservoirFluid().getPressure()
            + " bara is below lowPressureLimit_bara " + reservoir.getLowPressureLimit("bara")
            + ", where all wells are stopped. Give a lower lowPressureLimit_bara");
      }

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
        boolean ownComposition = prod.has("composition");
        if (ownComposition && !"gasInjector".equals(type)) {
          throw new IllegalArgumentException("composition is only for gasInjector, not for " + name);
        }
        if (!ownComposition && !fluid.hasPhaseType(phase)) {
          throw new IllegalArgumentException("Well " + name + " requires reservoir phase " + phase
              + ("gasInjector".equals(type) ? ". Give the injection gas in composition" : ""));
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
          stream = ownComposition
              ? reservoir.addGasInjector(name, createInjectionGas(input, prod.getAsJsonObject("composition")))
              : reservoir.addGasInjector(name);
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
      data.addProperty("volumeBasis",
          "Legacy *_Sm3 inputs are phase volumes in m3 at reservoir conditions. Basis " + volumeBasis + ": "
              + (reservoir.isUseCorrectedVolume() ? "mass divided by density, with volume correction"
                  : "volume of the equation of state without volume correction, about 30 % too high for water"));
      data.add("initialPhaseVolumes_m3", GSON.toJsonTree(reservoir.getInitialPhaseVolumes()));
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
        JsonArray gasRateArr = new JsonArray();
        JsonArray oilRateArr = new JsonArray();
        JsonArray waterRateArr = new JsonArray();

        for (int step = 0; step <= steps; step++) {
          double time_days = step * dtDays;
          timeArr.add(time_days / 365.0);
          pressureArr.add(reservoir.getReservoirFluid().getPressure());
          gasInPlaceArr.add(reservoir.getGasInPlace("GSm3"));
          oilInPlaceArr.add(reservoir.getOilInPlace("MSm3"));
          cumGasArr.add(reservoir.getGasProductionTotal("GSm3"));
          cumOilArr.add(reservoir.getOilProductionTotal("MSm3"));
          boolean stopped = isBelowLimit(reservoir);
          if (stopped && !data.has("productionStopped_years")) {
            data.addProperty("productionStopped_years", time_days / 365.0);
          }
          gasRateArr.add(stopped ? 0.0 : reservoir.getGasProdution("Sm3/day"));
          oilRateArr.add(stopped ? 0.0 : reservoir.getOilProdution("Sm3/day"));
          waterRateArr.add(stopped ? 0.0 : reservoir.getWaterProdution("Sm3/day"));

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
        data.add("gasRate_Sm3_day", gasRateArr);
        data.add("oilRate_Sm3_day", oilRateArr);
        data.add("waterRate_Sm3_day", waterRateArr);
        data.addProperty("timeSeriesRateBasis", "Rate from this time to the next, at 15 C and 1.01325 bara");
      } else {
        // Single-step results
        data.addProperty("reservoirPressure_bara", reservoir.getReservoirFluid().getPressure());
        data.addProperty("gasInPlace_GSm3", reservoir.getGasInPlace("GSm3"));
        data.addProperty("oilInPlace_MSm3", reservoir.getOilInPlace("MSm3"));
      }

      // --- Producer stream results ---
      boolean stopped = data.has("productionStopped_years");
      data.addProperty("lowPressureLimit_bara", reservoir.getLowPressureLimit("bara"));
      JsonArray prodResults = new JsonArray();
      for (int i = 0; i < numProducers; i++) {
        JsonObject pr = new JsonObject();
        Well well = wells[i];
        pr.addProperty("name", well.getName());
        pr.addProperty("type", types[i]);
        pr.addProperty("status", stopped ? "stopped" : "open");
        pr.addProperty("massRate_kg_hr", stopped ? 0.0 : well.getStream().getFlowRate("kg/hr"));
        double gas = stopped ? 0.0 : well.getStdGasProduction() * 86400.0;
        double oil = stopped ? 0.0 : well.getStdOilProduction() * 86400.0;
        double water = stopped ? 0.0 : well.getStdWaterProduction() * 86400.0;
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
      if (stopped) {
        String warning = String.format(java.util.Locale.ROOT,
            "All wells, also injectors, are stopped from year %.2f, because the reservoir pressure is below "
                + "lowPressureLimit_bara %.1f. Give a lower limit if the wells can produce at a lower pressure",
            data.get("productionStopped_years").getAsDouble(), reservoir.getLowPressureLimit("bara"));
        warnings.add(warning);
        result.add("warnings", warnings);
        result.add("qualityGate", ApiEnvelope.qualityGate("warning", warning, true));
        provenance.addApplicabilityWarning(warning);
      }
      result.add("provenance", GSON.toJsonTree(provenance));
      if (!stopped && warnings.size() > 0) {
        result.add("warnings", warnings);
        result.add("qualityGate", ApiEnvelope.qualityGate("warning",
            "The reservoir volume is not as given, or is a default value. See warnings.", true));
      }

      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("RESERVOIR_ERROR", "Reservoir simulation failed: " + e.getMessage(),
          "Check fluid definition and reservoir parameters");
    }
  }

  /**
   * Reads the volume of one phase.
   *
   * @param input the reservoir input
   * @param phase gas, oil or aqueous
   * @return volume in m3 at reservoir conditions, zero if it is not given
   */
  private static double readVolume(JsonObject input, String phase) {
    String field = VOLUME_FIELDS.get(phase);
    return input.has(field) ? input.get(field).getAsDouble() : 0.0;
  }

  /**
   * Tells the user where the tank differs from the input.
   *
   * @param reservoir reservoir with its initial fluid
   * @param defaultVolume true if the gas volume is the default value
   * @return warnings, empty if every volume is given and used
   */
  private static JsonArray createVolumeWarnings(SimpleReservoir reservoir, boolean defaultVolume) {
    JsonArray warnings = new JsonArray();
    if (defaultVolume) {
      warnings.add("No volume is given, so the default of " + DEFAULT_GAS_VOLUME_M3
          + " m3 gas is used. Give gasVolume_Sm3, oilVolume_Sm3 or waterVolume_Sm3.");
    }
    SystemInterface fluid = reservoir.getReservoirFluid();
    for (Map.Entry<String, Double> unused : reservoir.getUnusedInitialVolumes().entrySet()) {
      warnings.add(String.format(Locale.ROOT,
          "%s of %.4g m3 is not used, because the fluid has no %s phase at %.1f bara and %.1f C",
          VOLUME_FIELDS.get(unused.getKey()), unused.getValue(), unused.getKey(), fluid.getPressure("bara"),
          fluid.getTemperature("C")));
    }
    return warnings;
  }

  /**
   * Tells whether the reservoir model stops its wells.
   *
   * @param reservoir reservoir model
   * @return true when the pressure is below the limit
   */
  private static boolean isBelowLimit(SimpleReservoir reservoir) {
    return reservoir.getReservoirFluid().getPressure("bara") < reservoir.getLowPressureLimit("bara");
  }

  /**
   * Creates the injection gas of a gas injector with the model and conditions of the reservoir.
   *
   * @param input the reservoir input
   * @param composition component names and mole amounts of the injection gas
   * @return the injection gas
   */
  private static SystemInterface createInjectionGas(JsonObject input, JsonObject composition) {
    JsonObject gas = input.deepCopy();
    gas.add("components", composition);
    return createFluidFromInput(gas);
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

  /**
   * Export one live-oil PVT region and optional independent tubing and water injection definitions.
   *
   * @param input METRIC coupling request
   * @return validated regional include files and basis
   * @throws java.io.IOException if the generated include cannot be read
   */
  private static String exportCoupling(JsonObject input) throws java.io.IOException {
    String model = input.has("model") ? input.get("model").getAsString() : "SRK";
    if (!("SRK".equalsIgnoreCase(model) || "PR".equalsIgnoreCase(model))
        || input.has("unitSystem") && !"METRIC".equals(input.get("unitSystem").getAsString())) {
      throw new IllegalArgumentException("Use a METRIC SRK or PR oil");
    }
    JsonArray grid = input.getAsJsonArray("pressures_bara");
    if (grid == null || grid.size() < 3 || grid.size() > 128 || !input.has("waterPvt")
        || !input.has("reservoirTemperature_C") || !input.has("components")) {
      throw new IllegalArgumentException(
          "Supply components, reservoirTemperature_C, 3-128 pressures_bara and waterPvt");
    }
    double[] pressures = new double[grid.size()];
    for (int i = 0; i < grid.size(); i++) {
      pressures[i] = grid.get(i).getAsDouble();
    }
    SystemInterface fluid = createFluidFromInput(input);
    neqsim.blackoil.BlackOilConverter.Result oil = neqsim.blackoil.BlackOilConverter.convertLiveOil(fluid,
        fluid.getTemperature(), pressures);
    JsonObject water = input.getAsJsonObject("waterPvt");
    for (String key : new String[] {"density_kg_m3", "reference_bara", "Bw", "cw_per_bar", "viscosity_cP",
        "cv_per_bar"}) {
      if (!water.has(key)) {
        throw new IllegalArgumentException("Missing waterPvt." + key);
      }
    }
    String deck = oil.pvt.toEclipseDeck(oil.rho_o_sc, oil.rho_g_sc, water.get("density_kg_m3").getAsDouble(),
        water.get("reference_bara").getAsDouble(), water.get("Bw").getAsDouble(), water.get("cw_per_bar").getAsDouble(),
        water.get("viscosity_cP").getAsDouble() / 1000.0, water.get("cv_per_bar").getAsDouble());
    neqsim.blackoil.io.EclipseBlackOilImporter.Result parsed = neqsim.blackoil.io.EclipseBlackOilImporter
        .fromReader(new java.io.StringReader(deck));
    if (Math.abs(parsed.bubblePoint - oil.bubblePoint) > 1e-7) {
      throw new IllegalArgumentException("PVTO saturation pressure changed on readback");
    }
    for (double p : pressures) {
      if (!(Math.abs(parsed.pvt.Rs(p) - oil.pvt.Rs(p)) < 1e-7 && Math.abs(parsed.pvt.Bo(p) - oil.pvt.Bo(p)) < 1e-7
          && Math.abs(parsed.pvt.Bg(p) - oil.pvt.Bg(p)) < 1e-7 && Math.abs(parsed.pvt.mu_o(p) - oil.pvt.mu_o(p)) < 1e-10
          && Math.abs(parsed.pvt.mu_g(p) - oil.pvt.mu_g(p)) < 1e-10)) {
        throw new IllegalArgumentException("PVT mismatch on readback at " + p + " bara");
      }
    }
    JsonObject data = new JsonObject();
    data.addProperty("pvtInclude", deck);
    data.addProperty("bubblePoint_bara", oil.bubblePoint);
    data.addProperty("validation", oil.liveOilValidation.getReport());
    data.addProperty("units", "METRIC, 1.01325 bara and 15 C standard conditions");
    data.addProperty("warning",
        "Dry gas approximation omits Rv. PVDG ends at bubble point. Check in the target simulator.");
    data.add("basis", input.deepCopy());
    for (String key : new String[] {"producer", "injector"}) {
      if (input.has(key)) {
        data.add(key, exportWell(input.getAsJsonObject(key), "injector".equals(key)));
      }
    }
    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.add("data", data);
    return GSON.toJson(response);
  }

  /**
   * Combine a lift table with a named rate control and an explicit tubing or host pressure limit.
   *
   * @param spec well name, target, pressure limits and VFP definition
   * @param injection true for a water injector
   * @return schedule and VFP keyword text for one well
   */
  private static JsonObject exportWell(JsonObject spec, boolean injection) {
    String name = spec.get("name").getAsString();
    double rate = spec.get("rate_Sm3d").getAsDouble();
    double bhp = spec.get("bhpLimit_bara").getAsDouble();
    double thp = spec.get("outletLimit_bara").getAsDouble();
    JsonObject vfp = spec.getAsJsonObject("vfp").deepCopy();
    if (!name.matches("[a-zA-Z0-9_-]{1,8}") || !(rate > 0 && bhp > 0 && thp > 0) || !Double.isFinite(rate + bhp + thp)
        || vfp.has("unitSystem") && !"METRIC".equals(vfp.get("unitSystem").getAsString())) {
      throw new IllegalArgumentException("Use a short Eclipse well name, positive METRIC rate and pressure limits");
    }
    vfp.addProperty("wellType", injection ? "waterInjector" : "oil");
    JsonObject result = JsonParser.parseString(VfpTableRunner.run(vfp.toString())).getAsJsonObject();
    if (!"success".equals(result.get("status").getAsString())) {
      throw new IllegalArgumentException("Failed lift table for " + name + ": " + result.get("errors"));
    }
    JsonObject data = result.getAsJsonObject("data");
    JsonObject checks = injection ? data : data.getAsJsonObject("validation");
    if (!(checks.get("deckRoundTripMaxAbsError_bara").getAsDouble() < 1e-6)
        || !injection && checks.get("providerFailures").getAsInt() > 0) {
      throw new IllegalArgumentException("Invalid lift table for " + name);
    }
    String keyword = injection ? "WCONINJE" : "WCONPROD";
    String fields = injection ? " WATER OPEN RATE " + rate + " 1* " : " OPEN ORAT " + rate + " 4* ";
    data.addProperty("control", keyword + "\n '" + name + "'" + fields + bhp + " " + thp + " "
        + data.get("tableNumber").getAsInt() + " /\n/\n");
    return data;
  }

  /**
   * Run the generated SURF object model with named flowlines and screening cost.
   *
   * @param input layout and flow specification
   * @return line conditions and model-level estimates
   */
  private static String subsea(JsonObject input) {
    int count = input.get("wellCount").getAsInt();
    double rate = input.get("gasEquivalentSm3dPerWell").getAsDouble();
    double pressure = input.get("wellhead_bara").getAsDouble();
    double length = input.get("tieback_km").getAsDouble();
    if (count < 1 || count > 32 || !(rate > 0 && pressure > 5 && length > 0)
        || !Double.isFinite(rate + pressure + length)) {
      throw new IllegalArgumentException(
          "Use 1-32 wells and positive rates, length and wellhead pressure above 5 bara");
    }
    SubseaProductionSystem surf = new SubseaProductionSystem("SURF")
        .setArchitecture(SubseaProductionSystem.SubseaArchitecture.valueOf(input.get("architecture").getAsString()))
        .setWellCount(count).setRatePerWell(rate).setWaterDepthM(input.get("waterDepth_m").getAsDouble())
        .setWellheadConditions(pressure, input.get("wellhead_C").getAsDouble()).setTiebackDistanceKm(length)
        .setSeabedTemperatureC(input.get("seabed_C").getAsDouble())
        .setFlowlineHeatTransferCoefficient(input.get("u_W_m2K").getAsDouble())
        .setFlowlineDiameterInches(input.get("diameter_in").getAsDouble())
        .setReservoirFluid(createFluidFromInput(input));
    surf.build();
    surf.run();
    JsonObject data = new JsonObject();
    JsonArray lines = new JsonArray();
    for (neqsim.process.equipment.subsea.SimpleFlowLine line : surf.getFlowlines()) {
      JsonObject row = new JsonObject();
      StreamInterface out = line.getOutletStream();
      row.addProperty("name", line.getName());
      row.addProperty("inlet_C", line.getInletStream().getTemperature("C"));
      row.addProperty("outlet_C", out.getTemperature("C"));
      row.addProperty("flow_kg_hr", out.getFlowRate("kg/hr"));
      row.addProperty("pressure_bara", out.getPressure("bara"));
      lines.add(row);
    }
    data.add("lines", lines);
    double wellFlow = 0.0;
    for (neqsim.process.equipment.subsea.SubseaWell well : surf.getWells()) {
      wellFlow += well.getInletStream().getFlowRate("kg/hr");
    }
    double hostFlow = 0.0;
    for (JsonElement line : lines) {
      hostFlow += line.getAsJsonObject().get("flow_kg_hr").getAsDouble();
    }
    data.addProperty("wellFlow_kg_hr", wellFlow);
    data.addProperty("hostFlow_kg_hr", hostFlow);
    boolean converged = surf.getProcessSystem().solved() && lines.size() > 0
        && Math.abs(hostFlow - wellFlow) <= 1.0e-3 * wellFlow;
    data.addProperty("converged", converged);
    data.addProperty("subseaCapex_MUSD", surf.getResult().getTotalSubseaCapexMusd());
    data.addProperty("basis", "Screening, gas-equivalent rates, constant inlet Cp. No DNV load cases evaluated.");
    JsonObject response = new JsonObject();
    response.addProperty("status", converged ? "success" : "not_converged");
    response.add("data", data);
    return GSON.toJson(response);
  }
}
