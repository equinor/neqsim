package neqsim.mcp.runners;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.fire.OmegaMethodNozzle;
import neqsim.process.util.fire.ReliefValveSizing;
import neqsim.process.util.fire.ReliefValveSizing.LiquidPSVSizingResult;
import neqsim.process.util.fire.ReliefValveSizing.OrificeSelection;
import neqsim.process.util.fire.ReliefValveSizing.PSVSizingResult;

/**
 * MCP runner for bounded Pressure Safety Valve (PSV) sizing screening.
 *
 * <p>
 * Supports four cases:
 * <ul>
 * <li>{@code gas} — gas/vapour service (API 520 §5)</li>
 * <li>{@code liquid} — liquid relief (API 520 §5.8)</li>
 * <li>{@code twoPhase} — two-phase Leung omega method (API 520 Appendix D)</li>
 * <li>{@code fireHeatInput} — API 521 wetted-area fire heat absorption</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class ReliefRunner {

  /** Maximum serialized relief request size in bytes. */
  static final int MAX_INPUT_BYTES = 16_384;
  /** Advisory limits attached to screening results. */
  private static final String ADVISORY_BOUNDARY = "Screening only. A qualified pressure-relief/process-safety review must validate scenario "
      + "completeness, applicable standard edition, relieving rate and properties, allowable "
      + "accumulation, coefficients, inlet and outlet piping, disposal, reaction loads, and "
      + "installation suitability. This result is not certification or plant authorization.";
  /** JSON serializer configured for readable output and special floating-point values. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Creates a utility class with static operations only.
   */
  private ReliefRunner() {
  }

  /**
   * Runs a PSV sizing calculation from a JSON definition.
   *
   * @param json JSON with case and case-specific parameters
   * @return JSON string with sizing results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("JSON input is null or empty");
    }
    if (json.getBytes(StandardCharsets.UTF_8).length > MAX_INPUT_BYTES) {
      return errorJson("JSON input exceeds maximum size of " + MAX_INPUT_BYTES + " UTF-8 bytes");
    }
    try {
      JsonObject input = JsonParser.parseString(json).getAsJsonObject();
      String reliefCase = input.has("case") ? input.get("case").getAsString() : "gas";
      switch (reliefCase) {
      case "gas":
        return sizeGas(input);
      case "liquid":
        return sizeLiquid(input);
      case "twoPhase":
      case "two_phase":
        return sizeTwoPhase(input);
      case "fireHeatInput":
      case "fire":
        return fireHeatInput(input);
      default:
        return errorJson("Unknown case: " + reliefCase + ". Supported: gas, liquid, twoPhase, fireHeatInput");
      }
    } catch (Exception e) {
      return errorJson("Relief sizing failed: " + e.getMessage());
    }
  }

  /**
   * Evaluates a named fire exposure or blocked-gas-outlet screening using a solved process.
   *
   * @param process solved area containing the load stream or vessel
   * @param definition relief case specification
   * @return relief tool result including the input source and derived value
   */
  static JsonObject fromProcess(ProcessSystem process, JsonObject definition) {
    JsonObject input = definition.deepCopy();
    String kind = input.get("case").getAsString();
    String source;
    String field;
    double value;
    if ("fireHeatInput".equals(kind)) {
      source = input.get("vessel").getAsString();
      if (!(process.getUnit(source) instanceof Separator)) {
        throw new IllegalArgumentException("Unknown relief vessel: " + source);
      }
      field = "wettedArea_m2";
      value = ((Separator) process.getUnit(source)).getWettedArea();
    } else if ("gas".equals(kind)) {
      source = input.get("loadStream").getAsString();
      StreamInterface stream = JsonProcessExporter.indexStreams(process).get(source);
      if (stream == null || stream.getFluid() == null || stream.getFluid().getNumberOfPhases() != 1
          || !stream.getFluid().hasPhaseType("gas")) {
        throw new IllegalArgumentException("Relief loadStream must resolve to a single-phase gas stream: " + source);
      }
      if (input.has("psv")) {
        String valve = input.get("psv").getAsString();
        if (!(process.getUnit(valve) instanceof neqsim.process.equipment.valve.SafetyReliefValve)
            || input.has("setPressure_bara")) {
          throw new IllegalArgumentException("psv must name a SafetyReliefValve and supplies setPressure_bara");
        }
        input.addProperty("setPressure_bara",
            ((neqsim.process.equipment.valve.SafetyReliefValve) process.getUnit(valve)).getSetPressureBar());
      }
      field = "massFlowRate_kg_s";
      value = stream.getFlowRate("kg/sec");
      if (input.has("molecularWeight_kg_mol")) {
        throw new IllegalArgumentException("Gas molecular weight comes from loadStream");
      }
      input.addProperty("molecularWeight_kg_mol", stream.getFluid().getMolarMass());
    } else {
      throw new IllegalArgumentException("Process-linked relief case must be fireHeatInput or gas");
    }
    if (input.has(field)) {
      throw new IllegalArgumentException("Process-derived field also supplied: " + field);
    }
    input.addProperty(field, value);
    JsonObject result = JsonParser.parseString(run(input.toString())).getAsJsonObject();
    if (!"success".equals(result.get("status").getAsString())) {
      throw new IllegalArgumentException("Invalid process-linked relief case: " + result);
    }
    result.addProperty("source", source);
    result.add("sizingInput", input);
    return result;
  }

  /**
   * Screens a gas/vapour PSV sizing case.
   *
   * @param input JSON with sizing inputs
   * @return JSON string with results
   */
  private static String sizeGas(JsonObject input) {
    double massFlow = req(input, "massFlowRate_kg_s");
    double setPressureBara = req(input, "setPressure_bara");
    double overpressureFraction = input.has("overpressureFraction") ? input.get("overpressureFraction").getAsDouble()
        : 0.21;
    double backPressureBara = input.has("backPressure_bara") ? input.get("backPressure_bara").getAsDouble() : 1.0;
    double tempK = req(input, "temperature_K");
    double mwKgPerMol = req(input, "molecularWeight_kg_mol");
    if (mwKgPerMol > 1.0) {
      throw new IllegalArgumentException(
          "molecularWeight_kg_mol exceeds the gas screening limit of 1 kg/mol; check for input in g/mol");
    }
    double z = input.has("compressibility") ? input.get("compressibility").getAsDouble() : 1.0;
    double gamma = input.has("specificHeatRatio") ? input.get("specificHeatRatio").getAsDouble() : 1.3;
    requireFraction("overpressureFraction", overpressureFraction, false);
    requireNonNegativeFinite("backPressure_bara", backPressureBara);
    requirePositiveFinite("compressibility", z);
    requireGreaterThan("specificHeatRatio", gamma, 1.0);
    validateBackPressure(setPressureBara, overpressureFraction, backPressureBara);
    boolean balancedBellows = input.has("balancedBellows") && input.get("balancedBellows").getAsBoolean();
    boolean ruptureDisk = input.has("ruptureDisk") && input.get("ruptureDisk").getAsBoolean();
    double builtUpBar = optional(input, "builtUpBackPressure_bar");
    double suppliedKb = optional(input, "bellowsBackPressureFactor");

    PSVSizingResult res = ReliefValveSizing.calculateRequiredArea(massFlow, setPressureBara * 1.0e5,
        overpressureFraction, backPressureBara * 1.0e5, tempK, mwKgPerMol, z, gamma, balancedBellows, ruptureDisk,
        suppliedKb);
    List<String> backPressureWarnings = ReliefValveSizing.backPressureWarnings(setPressureBara * 1.0e5,
        overpressureFraction, backPressureBara * 1.0e5, builtUpBar * 1.0e5, balancedBellows, !Double.isNaN(suppliedKb));

    JsonObject out = new JsonObject();
    out.addProperty("status", "success");
    out.addProperty("case", "gas");
    out.addProperty("standard", "API 520 / API 521-oriented screening");

    JsonObject sizing = new JsonObject();
    sizing.addProperty("requiredArea_mm2", round(res.getRequiredArea() * 1.0e6, 2));
    sizing.addProperty("requiredArea_in2", round(res.getRequiredAreaIn2(), 4));
    addOrificeSelection(sizing, res.getOrificeSelection(), massFlow);
    out.add("sizing", sizing);

    JsonObject factors = new JsonObject();
    factors.addProperty("Kd_dischargeCoefficient", round(res.getDischargeCoefficient(), 3));
    factors.addProperty("Kb_backPressureCorrection", round(res.getBackPressureCorrectionFactor(), 3));
    factors.addProperty("Kc_combinationCorrection", round(res.getCombinationCorrectionFactor(), 3));
    factors.addProperty("overpressureFraction", res.getOverpressureFraction());
    factors.addProperty("backPressureFraction", round(res.getBackPressureFraction(), 3));
    out.add("correctionFactors", factors);
    out.add("backPressure", describeBackPressure(res, gamma, suppliedKb));

    String validation = ReliefValveSizing.validateSizing(res, false);
    out.addProperty("validation", validation);
    publishWarning(out,
        backPressureWarnings.isEmpty() ? validation : ReliefValveSizing.validateSizing(res, false, false));
    addBackPressureWarnings(out, backPressureWarnings);
    warnAboutRelievingTemperature(out, tempK);
    if (mwKgPerMol >= 0.5) {
      publishWarning(out,
          "molecularWeight_kg_mol is unusually high for gas sizing; verify kg/mol and fluid properties.");
    }
    // API 520 Part I, 5.6.1 uses approximately 0.8 and 1.1 as indicators of non-ideal behaviour.
    if (z < 0.8 || z > 1.1) {
      publishWarning(out,
          "compressibility suggests significant non-ideal behaviour; verify gas nozzle model suitability.");
    }
    if (gamma > 1.67) {
      publishWarning(out, "specificHeatRatio is above the ideal gas range; verify the relieving property basis.");
    }
    applyBoundary(out);
    return GSON.toJson(out);
  }

  /**
   * Tells whether the flow through the valve is critical, and where the back pressure factor comes from.
   *
   * @param result gas sizing result
   * @param specificHeatRatio Cp/Cv ratio used in the sizing
   * @param suppliedKb supplied factor for a bellows valve, or NaN when not given
   * @return back pressure block of the reply
   */
  private static JsonObject describeBackPressure(PSVSizingResult result, double specificHeatRatio, double suppliedKb) {
    double criticalRatio = ReliefValveSizing.criticalPressureRatio(specificHeatRatio);
    boolean supplied = result.getBackPressureCorrectionFactor() == suppliedKb;
    JsonObject block = new JsonObject();
    block.addProperty("flowRegime", result.getBackPressureFraction() <= criticalRatio ? "critical" : "subcritical");
    block.addProperty("criticalPressureRatio", round(criticalRatio, 3));
    block.addProperty("KbBasis", supplied ? "bellowsBackPressureFactor from the input"
        : "isentropic nozzle flow at the back pressure divided by critical flow, full valve lift assumed");
    return block;
  }

  /**
   * Adds back pressure warnings to the reply and lowers the quality gate, so that a client that reads only the envelope
   * sees them. A reply without warnings is left unchanged.
   *
   * @param out reply to extend
   * @param backPressureWarnings warnings in plain words
   */
  private static void addBackPressureWarnings(JsonObject out, List<String> backPressureWarnings) {
    if (backPressureWarnings.isEmpty()) {
      return;
    }
    JsonArray warnings = out.has("warnings") ? out.getAsJsonArray("warnings") : new JsonArray();
    for (String warning : backPressureWarnings) {
      warnings.add(warning);
    }
    out.add("warnings", warnings);
    out.add("qualityGate",
        ApiEnvelope.qualityGate("warning", "Relief sizing completed with back pressure warnings", true));
  }

  /**
   * Screens a liquid PSV sizing case.
   *
   * @param input JSON with sizing inputs
   * @return JSON string with results
   */
  private static String sizeLiquid(JsonObject input) {
    double volFlow = req(input, "volumeFlowRate_m3_s");
    double rho = req(input, "liquidDensity_kg_m3");
    double setPressureBara = req(input, "setPressure_bara");
    double overpressureFraction = input.has("overpressureFraction") ? input.get("overpressureFraction").getAsDouble()
        : 0.10;
    double backPressureBara = input.has("backPressure_bara") ? input.get("backPressure_bara").getAsDouble() : 1.0;
    double mu = input.has("viscosity_Pa_s") ? input.get("viscosity_Pa_s").getAsDouble() : 1.0e-3;
    requireFraction("overpressureFraction", overpressureFraction, false);
    requireNonNegativeFinite("backPressure_bara", backPressureBara);
    requirePositiveFinite("viscosity_Pa_s", mu);
    validateBackPressure(setPressureBara, overpressureFraction, backPressureBara);
    boolean balancedBellows = input.has("balancedBellows") && input.get("balancedBellows").getAsBoolean();

    LiquidPSVSizingResult res = ReliefValveSizing.calculateLiquidReliefArea(volFlow, rho, setPressureBara * 1.0e5,
        overpressureFraction, backPressureBara * 1.0e5, mu, balancedBellows);

    JsonObject out = new JsonObject();
    out.addProperty("status", "success");
    out.addProperty("case", "liquid");
    out.addProperty("standard", "API 520 §5.8-oriented screening");

    JsonObject sizing = new JsonObject();
    sizing.addProperty("requiredArea_mm2", round(res.getRequiredAreaM2() * 1.0e6, 2));
    sizing.addProperty("requiredArea_in2", round(res.getRequiredAreaIn2(), 4));
    addOrificeSelection(sizing, res.getOrificeSelection(), res.getMassFlowRate());
    sizing.addProperty("massFlowRate_kg_s", round(res.getMassFlowRate(), 4));
    sizing.addProperty("volumeFlowRate_m3_s", round(res.getVolumeFlowRate(), 6));
    out.add("sizing", sizing);

    JsonObject factors = new JsonObject();
    factors.addProperty("Kd_dischargeCoefficient", round(res.getDischargeCoefficient(), 3));
    factors.addProperty("Kw_backPressureCorrection", round(res.getBackPressureCorrectionFactor(), 3));
    factors.addProperty("Kv_viscosityCorrection", round(res.getViscosityCorrectionFactor(), 3));
    // The Reynolds number is infinite when the viscosity is so low that the division overflows. JSON has no infinity.
    if (Double.isFinite(res.getReynoldsNumber())) {
      factors.addProperty("Re_selectedOrifice", round(res.getReynoldsNumber(), 1));
    }
    factors.addProperty("KvBasis", "API 520 equation with the Reynolds number for the flow of one valve in the "
        + "selected standard orifice (selectedArea_in2)");
    out.add("correctionFactors", factors);
    publishWarning(out, ReliefValveSizing.validateSizing(res));

    applyBoundary(out);
    return GSON.toJson(out);
  }

  /**
   * Reads the gas mass fraction. Zero is allowed: it is liquid at its boiling point, which boils in the nozzle.
   *
   * @param input JSON with sizing inputs
   * @return gas mass fraction from 0 to 1
   */
  private static double readGasMassFraction(JsonObject input) {
    if (!input.has("gasMassFraction")) {
      throw new IllegalArgumentException("Missing required field: gasMassFraction");
    }
    double gasMassFraction = input.get("gasMassFraction").getAsDouble();
    requireFraction("gasMassFraction", gasMassFraction, true);
    return gasMassFraction;
  }

  /**
   * Lists the intermediate results of the omega method, so that a reader can check the area by hand.
   *
   * @param nozzle calculated nozzle flow
   * @return nozzle block of the reply
   */
  private static JsonObject describeNozzle(OmegaMethodNozzle nozzle) {
    JsonObject block = new JsonObject();
    block.addProperty("omega", round(nozzle.getOmega(), 4));
    block.addProperty("criticalPressureRatio", round(nozzle.getCriticalPressureRatio(), 4));
    block.addProperty("throatPressureRatio", round(nozzle.getThroatPressureRatio(), 4));
    block.addProperty("flowRegime", nozzle.isChoked() ? "critical" : "subcritical");
    block.addProperty("massFlux_kg_m2_s", round(nozzle.getMassFlux(), 2));
    block.addProperty("Kd_dischargeCoefficient", ReliefValveSizing.TWO_PHASE_DISCHARGE_COEFFICIENT);
    block.addProperty("validity", "Inlet at boiling conditions; not for liquid below its boiling point");
    return block;
  }

  /**
   * Screens a two-phase PSV sizing case using the Leung omega method.
   *
   * @param input JSON with sizing inputs
   * @return JSON string with results
   */
  private static String sizeTwoPhase(JsonObject input) {
    double massFlow = req(input, "massFlowRate_kg_s");
    double setPressureBara = req(input, "setPressure_bara");
    double overpressureFraction = input.has("overpressureFraction") ? input.get("overpressureFraction").getAsDouble()
        : 0.10;
    double backPressureBara = input.has("backPressure_bara") ? input.get("backPressure_bara").getAsDouble() : 1.0;
    double tempK = req(input, "temperature_K");
    double xGas = readGasMassFraction(input);
    double rhoGas = req(input, "gasDensity_kg_m3");
    double rhoLiq = req(input, "liquidDensity_kg_m3");
    double latentHeat = req(input, "latentHeat_J_kg");
    double cpLiq = req(input, "liquidCp_J_kgK");
    requireFraction("overpressureFraction", overpressureFraction, false);
    requireNonNegativeFinite("backPressure_bara", backPressureBara);
    validateBackPressure(setPressureBara, overpressureFraction, backPressureBara);

    OmegaMethodNozzle nozzle = ReliefValveSizing.calculateTwoPhaseNozzle(setPressureBara * 1.0e5, overpressureFraction,
        backPressureBara * 1.0e5, tempK, xGas, rhoGas, rhoLiq, latentHeat, cpLiq);
    double area = ReliefValveSizing.calculateTwoPhaseReliefArea(massFlow, setPressureBara * 1.0e5, overpressureFraction,
        backPressureBara * 1.0e5, tempK, xGas, rhoGas, rhoLiq, latentHeat, cpLiq);

    JsonObject out = new JsonObject();
    out.addProperty("status", "success");
    out.addProperty("case", "twoPhase");
    out.addProperty("standard", "API 520 Appendix D-oriented Leung omega screening");
    out.add("nozzleFlow", describeNozzle(nozzle));
    JsonObject sizing = new JsonObject();
    sizing.addProperty("requiredArea_m2", round(area, 8));
    sizing.addProperty("requiredArea_mm2", round(area * 1.0e6, 2));
    double areaIn2 = area / 6.4516e-4;
    sizing.addProperty("requiredArea_in2", round(areaIn2, 4));
    OrificeSelection selection = ReliefValveSizing.selectOrifices(areaIn2);
    addOrificeSelection(sizing, selection, massFlow);
    out.add("sizing", sizing);
    publishWarning(out, ReliefValveSizing.undersizedMessage(areaIn2, selection));
    warnAboutRelievingTemperature(out, tempK);
    applyBoundary(out);
    return GSON.toJson(out);
  }

  /**
   * Adds the orifice, the number of valves and their capacity to the sizing block. The fields
   * {@code recommendedOrifice}, {@code selectedArea} and {@code massFlowCapacity} describe one valve, and the fields
   * that start with {@code total} describe all valves together.
   *
   * @param sizing sizing block to extend
   * @param selection orifice and number of valves
   * @param requiredMassFlow mass flow that all valves together have to relieve [kg/s]
   */
  private static void addOrificeSelection(JsonObject sizing, OrificeSelection selection, double requiredMassFlow) {
    double capacityPerValve = selection.massFlowCapacityPerValve(requiredMassFlow);
    sizing.addProperty("recommendedOrifice", selection.getOrifice());
    sizing.addProperty("selectedArea_mm2", round(selection.getAreaIn2() * 645.16, 2));
    sizing.addProperty("selectedArea_in2", round(selection.getAreaIn2(), 4));
    sizing.addProperty("singleOrificeAdequate", selection.isSingleOrificeAdequate());
    sizing.addProperty("numberOfValves", selection.getNumberOfValves());
    sizing.addProperty("valveArrangement", selection.getArrangement());
    sizing.addProperty("totalSelectedArea_in2", round(selection.getTotalAreaIn2(), 4));
    sizing.addProperty("requiredMassFlow_kg_s", round(requiredMassFlow, 4));
    sizing.addProperty("massFlowCapacity_kg_s", round(capacityPerValve, 4));
    sizing.addProperty("totalMassFlowCapacity_kg_s", round(selection.getNumberOfValves() * capacityPerValve, 4));
  }

  /**
   * Flags temperatures that warrant checking the absolute-temperature input or the property model.
   *
   * @param out reply to extend
   * @param temperatureK relieving temperature in kelvin
   */
  private static void warnAboutRelievingTemperature(JsonObject out, double temperatureK) {
    if (temperatureK < 100.0 || temperatureK >= 1500.0) {
      publishWarning(out, "temperature_K is outside the usual screening range; verify kelvin and fluid properties.");
    }
  }

  /**
   * Copies a sizing finding to the reply level and lowers the quality gate, so that a client that reads only the
   * envelope sees it. A reply without a finding is left unchanged.
   *
   * @param out reply to extend
   * @param finding validation text, empty when there is nothing to report
   */
  private static void publishWarning(JsonObject out, String finding) {
    if (finding.isEmpty()) {
      return;
    }
    JsonArray warnings = out.has("warnings") ? out.getAsJsonArray("warnings") : new JsonArray();
    warnings.add(finding.trim());
    out.add("warnings", warnings);
    out.add("qualityGate",
        ApiEnvelope.qualityGate("warning", "Relief sizing completed with findings; see warnings", true));
  }

  /**
   * Screens fire heat input on a wetted vessel surface.
   *
   * @param input JSON with wetted area and protection flags
   * @return JSON string with results
   */
  private static String fireHeatInput(JsonObject input) {
    double area = req(input, "wettedArea_m2");
    boolean drainage = input.has("hasDrainage") && input.get("hasDrainage").getAsBoolean();
    boolean fireFighting = input.has("hasFireFighting") && input.get("hasFireFighting").getAsBoolean();

    double qW = ReliefValveSizing.calculateAPI521FireHeatInput(area, drainage, fireFighting);

    JsonObject out = new JsonObject();
    out.addProperty("status", "success");
    out.addProperty("case", "fireHeatInput");
    out.addProperty("standard", "API 521 Table 4-oriented screening");
    JsonObject result = new JsonObject();
    result.addProperty("heatInput_W", round(qW, 0));
    result.addProperty("heatInput_kW", round(qW / 1000.0, 2));
    result.addProperty("heatInput_BTU_hr", round(qW / 0.29307107, 0));
    result.addProperty("wettedArea_m2", area);
    result.addProperty("hasDrainage", drainage);
    result.addProperty("hasFireFighting", fireFighting);
    out.add("fireHeatInput", result);
    applyBoundary(out);
    return GSON.toJson(out);
  }

  /**
   * Reads a required positive double field from JSON.
   *
   * @param input JSON object
   * @param field field name
   * @return field value
   */
  private static double req(JsonObject input, String field) {
    if (!input.has(field)) {
      throw new IllegalArgumentException("Missing required field: " + field);
    }
    double value = input.get(field).getAsDouble();
    requirePositiveFinite(field, value);
    return value;
  }

  /**
   * Reads an optional number from JSON.
   *
   * @param input JSON object
   * @param field field name
   * @return field value, or NaN when the field is absent
   */
  private static double optional(JsonObject input, String field) {
    if (!input.has(field)) {
      return Double.NaN;
    }
    double value = input.get(field).getAsDouble();
    requireNonNegativeFinite(field, value);
    return value;
  }

  /**
   * Requires a finite value greater than zero.
   *
   * @param field field name used in the error
   * @param value value to validate
   */
  private static void requirePositiveFinite(String field, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(field + " must be finite and greater than zero");
    }
  }

  /**
   * Requires a finite value that is zero or greater.
   *
   * @param field field name used in the error
   * @param value value to validate
   */
  private static void requireNonNegativeFinite(String field, double value) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(field + " must be finite and non-negative");
    }
  }

  /**
   * Requires a finite value strictly greater than a lower bound.
   *
   * @param field field name used in the error
   * @param value value to validate
   * @param lowerBound exclusive lower bound
   */
  private static void requireGreaterThan(String field, double value, double lowerBound) {
    if (!Double.isFinite(value) || value <= lowerBound) {
      throw new IllegalArgumentException(field + " must be finite and greater than " + lowerBound);
    }
  }

  /**
   * Requires a finite value in the configured unit interval.
   *
   * @param field field name used in the error
   * @param value value to validate
   * @param allowEndpoints true to allow zero, false to require a positive value
   */
  private static void requireFraction(String field, double value, boolean allowEndpoints) {
    if (!Double.isFinite(value) || (allowEndpoints ? value < 0.0 || value > 1.0 : value <= 0.0 || value > 1.0)) {
      String interval = allowEndpoints ? "[0, 1]" : "(0, 1]";
      throw new IllegalArgumentException(field + " must be finite and within " + interval);
    }
  }

  /**
   * Verifies that back pressure is below the calculated relieving pressure.
   *
   * @param setPressureBara valve set pressure in bara
   * @param overpressureFraction allowed overpressure as a fraction
   * @param backPressureBara downstream back pressure in bara
   */
  private static void validateBackPressure(double setPressureBara, double overpressureFraction,
      double backPressureBara) {
    double relievingPressureBara = ReliefValveSizing.relievingPressurePa(setPressureBara * 1e5, overpressureFraction)
        / 1e5;
    if (backPressureBara >= relievingPressureBara) {
      throw new IllegalArgumentException("backPressure_bara must be below calculated relieving pressure");
    }
  }

  /**
   * Adds the screening-only advisory boundary to a response.
   *
   * @param response response object to annotate
   */
  private static void applyBoundary(JsonObject response) {
    response.addProperty("screeningOnly", true);
    response.addProperty("standardConformanceClaimed", false);
    response.addProperty("advisoryBoundary", ADVISORY_BOUNDARY);
  }

  /**
   * Rounds a value to the specified number of decimal places.
   *
   * @param value the value
   * @param decimals decimal places
   * @return rounded value
   */
  private static double round(double value, int decimals) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Relief sizing produced a non-finite result");
    }
    double factor = Math.pow(10, decimals);
    return Math.round(value * factor) / factor;
  }

  /**
   * Builds an error JSON response.
   *
   * @param message error message
   * @return JSON string
   */
  private static String errorJson(String message) {
    JsonObject err = new JsonObject();
    err.addProperty("status", "error");
    err.addProperty("message", message);
    applyBoundary(err);
    return err.toString();
  }
}
